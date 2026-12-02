package app.versecards.model

import app.versecards.data.ProjectJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectCompatTest {

    /** A project as 1.1.0 saved it: none of the 1.2.0 sync or beat keys exist. */
    private val v110Json = """
        {"schemaVersion":1,"id":"p1","title":"Песня","artist":"Artist","lyrics":"line one\nline two",
         "splitSettings":{"mode":"LINES","linesPerCard":2,"includeSectionLabels":false,"manualBreaks":[]},
         "cards":[{"id":"c1","lines":["line one","line two"],"styleOverride":null}],
         "generatedSignature":null,"cardsEditedSinceGeneration":false,"aspectRatio":"SQUARE_1_1",
         "bandTag":"@loki","watermark":"",
         "video":{"audioFileName":"song.m4a","audioDisplayName":"Song","audioDurationMs":180000,
                  "startMs":1000,"endMs":31000,"cardTimings":{"c1":1500},"layout":"SQUARE_IN_VERTICAL",
                  "transition":"CUT","transitionMs":250,"slowZoom":false,"fps":30,"defaultCardMs":3500},
         "createdAt":10,"updatedAt":20}
    """.trimIndent()

    @Test
    fun v110Json_loadsWithDefaults() {
        val project = ProjectJson.decode(v110Json)

        assertEquals(Project.CURRENT_SCHEMA_VERSION, project.schemaVersion)
        assertEquals(1, Project.CURRENT_SCHEMA_VERSION)
        assertEquals("Песня", project.title)
        assertNull(project.lyricsOrigin)
        assertNull(project.syncedLyrics)

        val video = project.video
        assertEquals(mapOf("c1" to 1500L), video.cardTimings)
        assertEquals(TimingSource.NONE, video.timingSource)
        assertEquals(0L, video.syncLeadMs)
        assertNull(video.beatGrid)
        assertEquals(BeatSnapMode.OFF, video.beatSnap)
        assertEquals(200, video.beatSnapWindowMs)
        assertTrue(video.unsnappedCardIds.isEmpty())
        assertEquals(false, video.beatPulse)
        // The old fields are untouched by the new defaults.
        assertEquals(VideoSettings(
            audioFileName = "song.m4a",
            audioDisplayName = "Song",
            audioDurationMs = 180_000L,
            startMs = 1000L,
            endMs = 31_000L,
            cardTimings = mapOf("c1" to 1500L),
        ), video)
    }

    @Test
    fun allNewFields_roundTrip() {
        val project = Project(
            id = "p2",
            title = "Кино 🎸",
            lyrics = "Группа крови\nна рукаве",
            cards = listOf(Card("c1", listOf("Группа крови")), Card("c2", listOf("на рукаве 👨‍👩‍👧"))),
            lyricsOrigin = LyricsOrigin(
                provider = "lrclib",
                recordId = 123_456L,
                trackName = "Группа крови",
                artistName = "Кино",
                albumName = "Группа крови",
                durationSec = 285.5,
                instrumental = false,
            ),
            syncedLyrics = SyncedLyrics(
                lrc = "[00:12.34]Группа крови\n[00:15.00]на рукаве 🇺🇦",
                source = TimingSource.ALIGNMENT,
                lyricsSignature = "abc123",
                audioFileName = "кино-трек.m4a",
                createdAt = 1_700_000_000_000L,
            ),
            video = VideoSettings(
                audioFileName = "кино-трек.m4a",
                cardTimings = mapOf("c1" to 12_340L, "c2" to 15_000L),
                timingSource = TimingSource.LRCLIB,
                syncLeadMs = 150L,
                beatGrid = BeatGrid(
                    audioFileName = "кино-трек.m4a",
                    bpm = 126.5,
                    beatsMs = listOf(0L, 474L, 948L, 1422L, 1896L),
                    downbeatsMs = listOf(0L, 1896L),
                    confidence = 0.82f,
                    analyzerVersion = 2,
                ),
                beatSnap = BeatSnapMode.BAR,
                beatSnapWindowMs = 120,
                unsnappedCardIds = setOf("c2", "c1"),
                beatPulse = true,
            ),
        )

        val decoded = ProjectJson.decode(ProjectJson.encode(project))

        assertEquals(project, decoded)
        assertEquals("кино-трек.m4a", decoded.video.beatGrid?.audioFileName)
        assertEquals(setOf("c1", "c2"), decoded.video.unsnappedCardIds)
        assertEquals(Project.CURRENT_SCHEMA_VERSION, decoded.schemaVersion)
    }
}
