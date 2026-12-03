package app.versecards.video

import app.versecards.beat.BeatSnap
import app.versecards.model.BeatSnapMode
import app.versecards.model.Card
import app.versecards.model.VideoSettings
import kotlin.math.max

/**
 * One stretch of the video. [cardIndex] is -1 for the intro before the first lyric appears
 * (background, band and watermark only). Times are relative to the video start (0 = first frame).
 */
data class TimelineSegment(val cardIndex: Int, val startMs: Long, val endMs: Long) {
    val durationMs: Long get() = endMs - startMs

    fun containsVideoFrame(fps: Int): Boolean {
        val firstFrame = (startMs * fps + 999) / 1000
        return firstFrame * 1000 / fps < endMs
    }
}

data class Timeline(
    val segments: List<TimelineSegment>,
    val durationMs: Long,
    /** Song position (ms) of the first video frame, for clipping the audio. */
    val songStartMs: Long,
    /** Card indices whose stored time is earlier than the previous card's (shown in the UI). */
    val outOfOrder: List<Int>,
) {
    fun segmentAt(timeMs: Long): TimelineSegment? =
        segments.lastOrNull { timeMs >= it.startMs } ?: segments.firstOrNull()
}

/**
 * Builds the playback timeline from card order and the user's timings. Pure and unit tested.
 *
 * Rules:
 *  - Cards play in list order; each card stays until the next card starts.
 *  - A card without a timing is placed evenly between its timed neighbours; after the last timed
 *    card, untimed cards get [VideoSettings.defaultCardMs] each.
 *  - Stored times earlier than the previous card are clamped forward (and reported) so the video
 *    never reorders lyrics.
 *  - The video covers [startMs, endMs] of the song; without audio it ends after the last card.
 */
object VideoTimeline {
    const val MIN_CARD_MS = 300L

    /** Resolved song time (ms) for every card, in card order. */
    fun resolveCardTimes(cards: List<Card>, settings: VideoSettings): Pair<List<Long>, List<Int>> {
        val n = cards.size
        if (n == 0) return emptyList<Long>() to emptyList()
        val raw: List<Long?> = cards.map { settings.cardTimings[it.id] }
        val outOfOrder = mutableListOf<Int>()
        // Clamp stored times so they never go backwards.
        val stored = raw.toMutableList()
        var last = Long.MIN_VALUE
        for (i in 0 until n) {
            val t = stored[i] ?: continue
            if (t < last + MIN_CARD_MS && last != Long.MIN_VALUE) {
                outOfOrder += i
                stored[i] = last + MIN_CARD_MS
            }
            last = stored[i]!!
        }
        val times = LongArray(n)
        val timedIdx = (0 until n).filter { stored[it] != null }
        if (timedIdx.isEmpty()) {
            for (i in 0 until n) times[i] = settings.startMs + i * settings.defaultCardMs
            return times.toList() to outOfOrder
        }
        // Before the first timed card: spread between startMs and that card.
        val first = timedIdx.first()
        val firstTime = stored[first]!!
        val leadStart = minOf(settings.startMs, firstTime)
        for (i in 0 until first) {
            times[i] = leadStart + (firstTime - leadStart) * i / first.coerceAtLeast(1)
        }
        // Between timed cards: interpolate.
        for (k in timedIdx.indices) {
            val a = timedIdx[k]
            times[a] = stored[a]!!
            if (k + 1 < timedIdx.size) {
                val b = timedIdx[k + 1]
                val ta = stored[a]!!
                val tb = stored[b]!!
                for (i in a + 1 until b) times[i] = ta + (tb - ta) * (i - a) / (b - a)
            }
        }
        // After the last timed card: default spacing.
        val lastTimed = timedIdx.last()
        for (i in lastTimed + 1 until n) times[i] = stored[lastTimed]!! + (i - lastTimed) * settings.defaultCardMs
        return times.toList() to outOfOrder
    }

    /** Song times used by preview and export, including any beat snapping. */
    fun effectiveCardTimes(cards: List<Card>, settings: VideoSettings): List<Long> =
        snapTimes(resolveCardTimes(cards, settings).first, cards, settings)

    fun isSnapped(cards: List<Card>, settings: VideoSettings): List<Boolean> {
        val resolved = resolveCardTimes(cards, settings).first
        val effective = snapTimes(resolved, cards, settings)
        return resolved.indices.map { resolved[it] != effective[it] }
    }

    private fun snapTimes(times: List<Long>, cards: List<Card>, settings: VideoSettings): List<Long> {
        val grid = settings.beatGrid?.takeIf { it.audioFileName == settings.audioFileName } ?: return times
        val points = when (settings.beatSnap) {
            BeatSnapMode.OFF -> return times
            BeatSnapMode.BEAT -> grid.beatsMs
            BeatSnapMode.BAR -> grid.downbeatsMs.ifEmpty { grid.beatsMs }
        }
        if (points.isEmpty()) return times
        val locked = cards.indices.filterTo(mutableSetOf()) { cards[it].id in settings.unsnappedCardIds }
        return BeatSnap.apply(times, points, settings.beatSnapWindowMs.toLong(), MIN_CARD_MS, locked)
    }

    fun build(cards: List<Card>, settings: VideoSettings): Timeline {
        val (resolved, outOfOrder) = resolveCardTimes(cards, settings)
        val times = snapTimes(resolved, cards, settings)
        if (times.isEmpty()) return Timeline(emptyList(), 0L, settings.startMs, emptyList())
        val songStart = settings.startMs
        val songEnd = settings.endMs
            ?: if (settings.audioFileName != null && settings.audioDurationMs > 0) settings.audioDurationMs
            else times.last() + settings.defaultCardMs
        val end = max(songEnd, songStart)
        val segments = mutableListOf<TimelineSegment>()
        if (times.first() > songStart) segments += TimelineSegment(-1, 0L, minOf(times.first(), end) - songStart)
        for (i in times.indices) {
            val s = (times[i] - songStart).coerceAtLeast(0)
            val e = (if (i + 1 < times.size) times[i + 1] else end) - songStart
            if (s >= end - songStart) break // card starts after the excerpt ends
            segments += TimelineSegment(i, s, minOf(e, end - songStart))
        }
        return Timeline(segments.filter { it.durationMs > 0 }, end - songStart, songStart, outOfOrder)
    }

    /** Evenly spaced timings for all cards across [fromMs, toMs]. */
    fun spaceEvenly(cards: List<Card>, fromMs: Long, toMs: Long): Map<String, Long> {
        if (cards.isEmpty() || toMs <= fromMs) return emptyMap()
        val step = (toMs - fromMs) / cards.size
        return cards.mapIndexed { i, c -> c.id to fromMs + step * i }.toMap()
    }

    fun formatTime(ms: Long): String {
        val total = ms.coerceAtLeast(0)
        val m = total / 60_000
        val s = (total % 60_000) / 1000
        val cs = (total % 1000) / 10
        return "%d:%02d.%02d".format(m, s, cs)
    }
}
