package app.versecards.sync

import app.versecards.lyrics.LyricsParser
import app.versecards.model.Project
import app.versecards.model.SyncedLyrics
import app.versecards.model.TimingSource
import app.versecards.sync.SyncStep.CHECKING_CACHE
import app.versecards.sync.SyncStep.SEARCHING_LRCLIB
import app.versecards.sync.SyncStep.UPLOADING
import app.versecards.sync.SyncWarning.DURATION_MISMATCH
import app.versecards.sync.SyncWarning.LOW_COVERAGE
import app.versecards.sync.SyncWarning.LRC_PAST_AUDIO_END
import app.versecards.sync.SyncWarning.OUT_OF_ORDER
import app.versecards.sync.UnavailableReason.*
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow

class SyncRepository(
    private val lrclib: LrclibClient,
    private val alignment: AlignmentClient,
    private val audioFileFor: (String) -> File?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun sync(project: Project, mode: SyncMode): Flow<SyncProgress> = channelFlow {
        val stanzas = LyricsParser.parse(project.lyrics).map { it.lines }.filter { it.isNotEmpty() }
        val lines = stanzas.flatten()
        if (lines.isEmpty() || project.cards.isEmpty()) {
            send(SyncProgress.State(SyncState.Unavailable(if (lines.isEmpty()) NO_LYRICS else NO_CARDS)))
            return@channelFlow
        }

        val signature = LyricsSignature.of(project.lyrics)
        if (mode == SyncMode.ALIGN_NOW) {
            val stanzaBreaks = stanzas.dropLast(1).runningFold(0) { count, stanza -> count + stanza.size }
                .drop(1).map { it - 1 }
            alignNow(project, signature, lines, stanzaBreaks)
            return@channelFlow
        }

        send(SyncProgress.State(SyncState.Fetching(CHECKING_CACHE)))
        cachedOutcome(project, signature)?.let {
            send(SyncProgress.Result(it))
            return@channelFlow
        }

        val remembered = if (project.title.isBlank() || project.artist.isBlank()) {
            SyncState.Unavailable(NO_TITLE_ARTIST)
        } else {
            send(SyncProgress.State(SyncState.Fetching(SEARCHING_LRCLIB)))
            tryLrclib(project, signature) ?: return@channelFlow
        }
        if (remembered.reason == INSTRUMENTAL) {
            send(SyncProgress.State(remembered))
            return@channelFlow
        }

        val file = project.video.audioFileName?.let(audioFileFor)?.takeIf { it.isFile }
        val state = when {
            file == null -> remembered
            !alignment.enabled -> if (remembered.reason == FAILED) SyncState.Unavailable(ALIGNMENT_DISABLED) else remembered
            alignment.host.isBlank() -> SyncState.Unavailable(FAILED, "Invalid alignment server URL")
            else -> SyncState.AwaitingConsent(alignment.host, file.length(), project.video.audioDisplayName ?: file.name)
        }
        send(SyncProgress.State(state))
    // AlignmentClient's progress callback cannot suspend. Keep its events in order until collected.
    }.buffer(Channel.UNLIMITED)

    private fun cachedOutcome(project: Project, signature: String): SyncOutcome? {
        val cached = project.syncedLyrics ?: return null
        if (cached.source == TimingSource.ALIGNMENT && cached.audioFileName != project.video.audioFileName) return null

        val document = LrcDocument.parse(cached.lrc)
        val match = CardTimingMapper.alignLines(project.lyrics, document.lyricLines)
        val stale = cached.lyricsSignature != signature
        if (stale && match.coverage < MIN_COVERAGE) return null

        val warnings = buildSet {
            if (stale || match.coverage < HIGH_COVERAGE) add(LOW_COVERAGE)
            if (document.pastAudioEnd(project)) add(LRC_PAST_AUDIO_END)
        }
        return outcome(project, signature, cached, match.lineTimes, warnings)
    }

    private data class LrclibMatch(val record: LrclibRecord, val lrc: String, val document: LrcDocument, val match: LineAlignment)

    private suspend fun ProducerScope<SyncProgress>.tryLrclib(project: Project, signature: String): SyncState.Unavailable? {
        val durationSec = project.audioDurationMs()?.div(1000.0)
        val result = lrclib.get(project.title, project.artist, project.lyricsOrigin?.albumName, durationSec?.roundToInt())
        val record = result.getOrNull()
        val candidate = when {
            record != null && record.instrumental -> return SyncState.Unavailable(INSTRUMENTAL)
            record != null -> match(project, record)
            result.exceptionOrNull() == LrclibError.NotFound -> {
                val search = lrclib.search(project.title, project.artist)
                val records = search.getOrElse { return lrclibFailure(it) }
                records.asSequence().mapNotNull { match(project, it) }.minWithOrNull(
                    compareByDescending<LrclibMatch> { it.match.coverage }
                        .thenBy { if (durationSec == null) 0.0 else abs(it.record.durationSec - durationSec) },
                ) ?: return SyncState.Unavailable(NOT_FOUND)
            }
            else -> return lrclibFailure(result.exceptionOrNull())
        } ?: return SyncState.Unavailable(LYRICS_MISMATCH)
        if (candidate.record.instrumental) return SyncState.Unavailable(INSTRUMENTAL)
        if (candidate.match.coverage < MIN_COVERAGE) return SyncState.Unavailable(LYRICS_MISMATCH)

        val warnings = buildSet {
            if (durationSec != null && abs(candidate.record.durationSec - durationSec) > 2.0) add(DURATION_MISMATCH)
            if (candidate.document.pastAudioEnd(project)) add(LRC_PAST_AUDIO_END)
            if (candidate.match.coverage < HIGH_COVERAGE) add(LOW_COVERAGE)
        }
        val cached = SyncedLyrics(candidate.lrc, TimingSource.LRCLIB, signature, createdAt = clock())
        send(SyncProgress.Result(outcome(project, signature, cached, candidate.match.lineTimes, warnings)))
        return null
    }

    private fun match(project: Project, record: LrclibRecord): LrclibMatch? {
        val lrc = record.syncedLyrics?.let(::capLrc) ?: return null
        val document = LrcDocument.parse(lrc)
        return LrclibMatch(record, lrc, document, CardTimingMapper.alignLines(project.lyrics, document.lyricLines))
    }

    private fun lrclibFailure(error: Throwable?): SyncState.Unavailable = when (error) {
        LrclibError.Offline -> SyncState.Unavailable(OFFLINE)
        is LrclibError.Busy -> SyncState.Unavailable(SERVER_BUSY)
        LrclibError.NotFound -> SyncState.Unavailable(NOT_FOUND)
        is LrclibError.BadResponse -> SyncState.Unavailable(FAILED, error.detail)
        is LrclibError.Http -> SyncState.Unavailable(FAILED, "HTTP ${error.code}")
        else -> SyncState.Unavailable(FAILED, error?.message)
    }

    private suspend fun ProducerScope<SyncProgress>.alignNow(
        project: Project,
        signature: String,
        lines: List<String>,
        stanzaBreaks: List<Int>,
    ) {
        val audioFileName = project.video.audioFileName
        val audio = audioFileName?.let(audioFileFor)?.takeIf { it.isFile }
        if (audio == null) {
            send(unavailable(NO_AUDIO))
            return
        }
        if (!alignment.enabled) {
            send(unavailable(ALIGNMENT_DISABLED))
            return
        }

        send(SyncProgress.State(SyncState.Fetching(UPLOADING)))
        val result = alignment.align(audio, lines, stanzaBreaks) { elapsedMs, progress ->
            trySend(SyncProgress.State(SyncState.Aligning(elapsedMs, progress)))
        }.getOrElse { error ->
            send(when (error) {
                AlignmentError.Offline -> unavailable(OFFLINE)
                is AlignmentError.Busy -> unavailable(SERVER_BUSY)
                is AlignmentError.Rejected -> when (error.code) {
                    "lyrics_mismatch", "no_vocals" -> unavailable(LYRICS_MISMATCH, error.message)
                    else -> unavailable(FAILED, error.message)
                }
                else -> unavailable(FAILED, error.message ?: error.javaClass.simpleName)
            })
            return
        }

        val lrc = capLrc(result.lrc)
        val cached = SyncedLyrics(lrc, TimingSource.ALIGNMENT, signature, audioFileName, clock())
        val warnings = if (LrcDocument.parse(lrc).pastAudioEnd(project)) setOf(LRC_PAST_AUDIO_END) else emptySet()
        send(SyncProgress.Result(outcome(project, signature, cached, result.lines.map { it.startMs }, warnings)))
    }

    private fun outcome(
        project: Project,
        signature: String,
        cached: SyncedLyrics,
        lineTimes: List<Long?>,
        warnings: Set<SyncWarning>,
    ): SyncOutcome {
        val mapping = CardTimingMapper.map(project, lineTimes, project.video.syncLeadMs)
        val cardIds = project.cards.map { it.id }
        val timesInCardOrder = cardIds.mapNotNull { mapping.timings[it] }
        val allWarnings = if (timesInCardOrder.zipWithNext().any { (a, b) -> a > b }) warnings + OUT_OF_ORDER else warnings
        val state = SyncState.Synced(cached.source, mapping.timedCards, cardIds.size, allWarnings)
        return SyncOutcome(mapping.timings, cached.source, cached, signature, cardIds, state)
    }

    private fun Project.audioDurationMs(): Long? = video.audioDurationMs.takeIf { video.audioFileName != null && it > 0 }

    private fun LrcDocument.pastAudioEnd(project: Project): Boolean =
        project.audioDurationMs()?.let { duration -> lines.lastOrNull()?.timeMs?.let { it > duration } } == true

    private fun unavailable(reason: UnavailableReason, detail: String? = null) =
        SyncProgress.State(SyncState.Unavailable(reason, detail))

    private fun capLrc(lrc: String): String {
        val bytes = lrc.encodeToByteArray()
        if (bytes.size <= MAX_LRC_BYTES) return lrc
        // Keep only complete lines so a truncated lyric cannot be matched to a card.
        val end = (MAX_LRC_BYTES - 1 downTo 0).firstOrNull { bytes[it] == 10.toByte() || bytes[it] == 13.toByte() }
        return if (end == null) "" else bytes.decodeToString(endIndex = end)
    }

    private companion object {
        const val MIN_COVERAGE = 0.7f
        const val HIGH_COVERAGE = 0.9f
        const val MAX_LRC_BYTES = 256 * 1024
    }
}
