package app.versecards.sync

import app.versecards.model.Card
import app.versecards.model.LyricsOrigin
import app.versecards.model.Project
import app.versecards.model.SyncedLyrics
import app.versecards.model.TimingSource
import app.versecards.model.VideoSettings
import app.versecards.sync.SyncMode.ALIGN_NOW
import app.versecards.sync.SyncMode.AUTO
import app.versecards.sync.SyncWarning.DURATION_MISMATCH
import app.versecards.sync.SyncWarning.LOW_COVERAGE
import app.versecards.sync.SyncWarning.LRC_PAST_AUDIO_END
import app.versecards.sync.SyncWarning.OUT_OF_ORDER
import app.versecards.sync.UnavailableReason.*
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class SyncRepositoryTest {
    @get:Rule val temp = TemporaryFolder()

    private val lrclib = FakeHttpTransport()
    private val alignment = FakeHttpTransport()
    private val audio by lazy { temp.newFile("song.wav").apply { writeText("audio") } }
    private val project = syncProject().copy(
        video = VideoSettings(audioFileName = "song.wav", audioDisplayName = "Demo.wav", audioDurationMs = 12_499),
    )
    private val checking = SyncState.Fetching(SyncStep.CHECKING_CACHE)
    private val searching = SyncState.Fetching(SyncStep.SEARCHING_LRCLIB)
    private val uploading = SyncState.Fetching(SyncStep.UPLOADING)
    private val consent = SyncState.AwaitingConsent("align.example", 5, "Demo.wav")

    @Test fun noLyrics() = runTest {
        val events = repository().sync(project.copy(lyrics = "[Chorus]\n\n"), AUTO).toList()
        assertStates(events, SyncState.Unavailable(NO_LYRICS))
        assertNoNetwork()
    }

    @Test fun noCards() = runTest {
        val events = repository().sync(project.copy(cards = emptyList()), ALIGN_NOW).toList()
        assertStates(events, SyncState.Unavailable(NO_CARDS))
        assertNoNetwork()
    }

    @Test fun validCache_noNetwork() = runTest {
        val cached = cache()
        val events = repository().sync(project.copy(syncedLyrics = cached), AUTO).toList()
        val outcome = assertSynced(events, synced(), checking)
        assertEquals(cached, outcome.syncedLyrics)
        assertEquals(expectedTimings, outcome.timings)
        assertNoNetwork()
    }

    @Test fun alignmentCache_textMatchesSparseLrcAndRequiresSameAudio() = runTest {
        val cached = cache(lrc(0, 2, 3)).copy(source = TimingSource.ALIGNMENT, audioFileName = "song.wav")
        val events = repository().sync(project.copy(syncedLyrics = cached), AUTO).toList()
        val outcome = assertSynced(events, synced(TimingSource.ALIGNMENT, 3, setOf(LOW_COVERAGE)), checking)
        assertEquals(expectedTimings - "c1", outcome.timings)
        assertNoNetwork()

        val otherAudio = project.copy(syncedLyrics = cached.copy(audioFileName = "different.wav"))
        lrclib.respond(200, Json.encodeToString(syncRecord()))
        assertSynced(repository().sync(otherAudio, AUTO).toList(), synced(), checking, searching)
        assertTrue(alignment.requests.isEmpty())
    }

    @Test fun staleCache_highCoverage_usedWithWarning() = runTest {
        val cached = cache(lrc(0, 1, 2)).copy(lyricsSignature = "old signature")
        val events = repository().sync(project.copy(syncedLyrics = cached), AUTO).toList()
        val outcome = assertSynced(events, synced(timed = 3, warnings = setOf(LOW_COVERAGE)), checking)
        assertEquals(expectedTimings - "c3", outcome.timings)
        assertEquals(LyricsSignature.of(project.lyrics), outcome.lyricsSignature)
        assertNoNetwork()
    }

    @Test fun staleCache_lowCoverage_refetches() = runTest {
        val cached = cache(lrc(0, 1)).copy(lyricsSignature = "old signature")
        lrclib.respond(200, Json.encodeToString(syncRecord()))
        val events = repository().sync(project.copy(syncedLyrics = cached), AUTO).toList()
        assertEquals(expectedTimings, assertSynced(events, synced(), checking, searching).timings)
        assertEquals(1, lrclib.requests.size)
    }

    @Test fun lrclibGet_hit() = runTest {
        lrclib.respond(200, Json.encodeToString(syncRecord()))
        val withOrigin = project.copy(lyricsOrigin = LyricsOrigin("lrclib", 1, "Demo", "Artist", "An Album"))
        val events = repository().sync(withOrigin, AUTO).toList()
        val outcome = assertSynced(events, synced(), checking, searching)
        assertEquals(expectedTimings, outcome.timings)
        assertEquals(cache().copy(createdAt = 123), outcome.syncedLyrics)
        assertEquals(listOf("https://lrclib.net/api/get?track_name=Demo&artist_name=Artist&album_name=An%20Album&duration=12"),
            lrclib.requests.map { it.url })
        assertTrue(alignment.requests.isEmpty())
    }

    @Test fun lrclibGet404_searchHit_bestCoverageChosen() = runTest {
        lrclib.respond(404)
        val lessCoverage = syncRecord(lrc(0, 2, 3), duration = 12.499)
        val worseDuration = syncRecord(duration = 9.0).copy(id = 2)
        val winner = syncRecord(FULL_SYNC_LRC.replace("00:03.00", "00:04.00"), duration = 12.0).copy(id = 3)
        lrclib.respond(200, Json.encodeToString(listOf(lessCoverage, worseDuration, winner)))
        val events = repository().sync(project, AUTO).toList()
        val outcome = assertSynced(events, synced(), checking, searching)
        assertEquals(expectedTimings + ("c1" to 4_000L), outcome.timings)
        assertEquals("https://lrclib.net/api/search?track_name=Demo&artist_name=Artist", lrclib.requests[1].url)
    }

    @Test fun lrclibSyncedNull_offersAlignmentConsent() = runTest {
        lrclib.respond(200, Json.encodeToString(syncRecord(null)))
        val client = alignmentClient("  https://align.example:8443/prefix/  ")
        assertEquals("", alignmentClient("  ").host)
        val events = repository(client).sync(project, AUTO).toList()
        assertStates(events, checking, searching, consent)
        assertTrue(alignment.requests.isEmpty())
    }

    @Test fun lrclibLowCoverage_offersAlignmentConsent() = runTest {
        lrclib.respond(200, Json.encodeToString(syncRecord(lrc(0, 1))))
        val events = repository().sync(project, AUTO).toList()
        assertStates(events, checking, searching, consent)
        assertTrue(alignment.requests.isEmpty())
    }

    @Test fun instrumental_final() = runTest {
        lrclib.respond(200, Json.encodeToString(syncRecord(null).copy(instrumental = true)))
        val events = repository().sync(project, AUTO).toList()
        assertStates(events, checking, searching, SyncState.Unavailable(INSTRUMENTAL))
    }

    @Test fun offline_withoutCache_reportsOffline() = runTest {
        lrclib.enqueue { throw IOException("offline") }
        val events = repository().sync(project.copy(video = VideoSettings()), AUTO).toList()
        assertStates(events, checking, searching, SyncState.Unavailable(OFFLINE))
    }

    @Test fun offline_withValidCache_succeeds() = runTest {
        lrclib.enqueue { throw IOException("offline") }
        val events = repository().sync(project.copy(video = VideoSettings(), syncedLyrics = cache()), AUTO).toList()
        assertEquals(expectedTimings, assertSynced(events, synced(), checking).timings)
        assertNoNetwork()
    }

    @Test fun alignmentDisabled_reportsBestReason() = runTest {
        val repository = repository(alignmentClient(""))
        lrclib.enqueue { throw IOException("offline") }
        assertStates(repository.sync(project, AUTO).toList(), checking, searching, SyncState.Unavailable(OFFLINE))

        repeat(2) { lrclib.respond(503, headers = mapOf("Retry-After" to listOf("1"))) }
        assertStates(repository.sync(project, AUTO).toList(), checking, searching, SyncState.Unavailable(SERVER_BUSY))

        lrclib.respond(404)
        lrclib.respond(200, "[]")
        assertStates(repository.sync(project, AUTO).toList(), checking, searching, SyncState.Unavailable(NOT_FOUND))

        lrclib.respond(200, Json.encodeToString(syncRecord(lrc(0))))
        assertStates(repository.sync(project, AUTO).toList(), checking, searching, SyncState.Unavailable(LYRICS_MISMATCH))

        lrclib.respond(500)
        assertStates(repository.sync(project, AUTO).toList(), checking, searching, SyncState.Unavailable(ALIGNMENT_DISABLED))
        assertTrue(alignment.requests.isEmpty())
    }

    @Test fun alignNow_success_mapsByIndex() = runTest {
        val lines = listOf(
            AlignedLine(3, 5_000, null, 0.9f), AlignedLine(1, null, null, 0f),
            AlignedLine(2, 8_000, null, 0.9f), AlignedLine(0, 50, null, 0.9f),
        )
        val rawLrc = "[00:05]different text"
        alignment.respond(202, """{"jobId":"job","pollAfterMs":100}""")
        alignment.respond(200, """{"status":"running","progress":0.4,"pollAfterMs":200}""")
        alignment.respond(200, """{"status":"done","result":${Json.encodeToString(AlignmentResult(lines, rawLrc))}}""")
        val input = project.copy(syncedLyrics = cache(), video = project.video.copy(syncLeadMs = 150))
        val events = repository().sync(input, ALIGN_NOW).toList()
        val outcome = assertSynced(events, synced(TimingSource.ALIGNMENT, 3, setOf(OUT_OF_ORDER)), uploading,
            SyncState.Aligning(100, 0.4f), SyncState.Aligning(300, null))
        assertEquals(mapOf("c0" to 0L, "c2" to 7_850L, "c3" to 4_850L), outcome.timings)
        assertEquals(listOf("c0", "c1", "c2", "c3"), outcome.cardIds)
        assertEquals(SyncedLyrics(rawLrc, TimingSource.ALIGNMENT, LyricsSignature.of(project.lyrics), "song.wav", 123),
            outcome.syncedLyrics)
        assertEquals(listOf("POST", "GET", "GET"), alignment.requests.map { it.method })
        val body = ByteArrayOutputStream().apply { checkNotNull(alignment.requests.first().body).writeTo(this) }
            .toString(Charsets.UTF_8.name())
        assertTrue(Json.encodeToString(mapOf("lines" to SYNC_LYRIC_LINES)) in body)
        assertTrue("name=\"stanzaBreaks\"\r\nContent-Type: application/json\r\n\r\n[1]" in body)
        assertTrue(lrclib.requests.isEmpty())
    }

    @Test fun alignNow_errorsMapped() = runTest {
        val repository = repository()
        assertStates(repository.sync(project.copy(video = VideoSettings()), ALIGN_NOW).toList(), SyncState.Unavailable(NO_AUDIO))
        assertNoNetwork()
        alignment.enqueue { throw IOException("offline") }
        assertStates(repository.sync(project, ALIGN_NOW).toList(), uploading, SyncState.Unavailable(OFFLINE))

        alignment.respond(503)
        assertStates(repository.sync(project, ALIGN_NOW).toList(), uploading, SyncState.Unavailable(SERVER_BUSY))

        for (code in listOf("lyrics_mismatch", "no_vocals", "other")) {
            alignment.respond(422, """{"error":{"code":"$code","message":"reason"}}""")
            val reason = if (code == "other") FAILED else LYRICS_MISMATCH
            assertStates(repository.sync(project, ALIGN_NOW).toList(), uploading, SyncState.Unavailable(reason, "reason"))
        }

        alignment.respond(500)
        assertStates(repository.sync(project, ALIGN_NOW).toList(), uploading, SyncState.Unavailable(FAILED, "HTTP 500"))
    }

    @Test fun durationMismatch_warning() = runTest {
        val pastAudioEnd = lrc(0, 1, 3).replace("00:09.00", "00:13.00")
        lrclib.respond(200, Json.encodeToString(syncRecord(pastAudioEnd, duration = 15.0)))
        val events = repository().sync(project, AUTO).toList()
        val state = synced(timed = 3, warnings = setOf(DURATION_MISMATCH, LRC_PAST_AUDIO_END, LOW_COVERAGE))
        assertEquals((expectedTimings - "c2") + ("c3" to 13_000L), assertSynced(events, state, checking, searching).timings)
    }

    @Test fun noTitleArtist_skipsLrclib() = runTest {
        val repository = repository()
        assertStates(repository.sync(project.copy(title = "  "), AUTO).toList(), checking, consent)
        val silent = project.copy(artist = "", video = VideoSettings())
        assertStates(repository.sync(silent, AUTO).toList(), checking, SyncState.Unavailable(NO_TITLE_ARTIST))
        assertNoNetwork()
    }

    private fun TestScope.alignmentClient(baseUrl: String = "https://align.example") =
        AlignmentClient(alignment, baseUrl, "sync-test", clock = { testScheduler.currentTime })

    private fun TestScope.repository(client: AlignmentClient = alignmentClient()) = SyncRepository(
        LrclibClient(lrclib, "sync-test", random = { 0.0 }), client, { audio.takeIf { file -> file.name == it } }, { 123 },
    )

    private fun cache(lrc: String = FULL_SYNC_LRC) = SyncedLyrics(lrc, TimingSource.LRCLIB, LyricsSignature.of(project.lyrics))

    private fun assertNoNetwork() {
        assertTrue(lrclib.requests.isEmpty())
        assertTrue(alignment.requests.isEmpty())
    }

    private fun assertStates(events: List<SyncProgress>, vararg expected: SyncState) {
        assertEquals(expected.map { SyncProgress.State(it) }, events)
    }

    private fun assertSynced(events: List<SyncProgress>, state: SyncState.Synced, vararg prefix: SyncState): SyncOutcome {
        assertEquals(prefix.map { SyncProgress.State(it) }, events.dropLast(1))
        val outcome = (events.last() as SyncProgress.Result).outcome
        assertEquals(state, outcome.state)
        return outcome
    }

    private fun synced(source: TimingSource = TimingSource.LRCLIB, timed: Int = 4, warnings: Set<SyncWarning> = emptySet()) =
        SyncState.Synced(source, timed, 4, warnings)

    private val expectedTimings = mapOf("c0" to 1_000L, "c1" to 3_000L, "c2" to 5_000L, "c3" to 9_000L)
}

private val SYNC_LYRIC_LINES = listOf("Привіт світе 👩‍🚀", "Running through rain", "A silver moon", "Across the ocean 🇺🇦")
internal val FULL_SYNC_LRC = lrc(0, 1, 2, 3)

private fun lrc(vararg indices: Int): String {
    val stamps = listOf("00:01.00", "00:03.00", "00:05.00", "00:09.00")
    return indices.joinToString("\n") { "[${stamps[it]}]${SYNC_LYRIC_LINES[it]}" }
}

internal fun syncProject() = Project(
    id = "sync", title = "Demo", artist = "Artist",
    lyrics = "[Verse]\n${SYNC_LYRIC_LINES.take(2).joinToString("\n")}\n\n[Chorus]\n${SYNC_LYRIC_LINES.drop(2).joinToString("\n")}",
    cards = SYNC_LYRIC_LINES.mapIndexed { index, line -> Card("c$index", listOf(line)) },
)

internal fun syncRecord(lrc: String? = FULL_SYNC_LRC, duration: Double = 12.0) =
    LrclibRecord(1, "Demo", "Artist", "", duration, instrumental = false, syncedLyrics = lrc)
