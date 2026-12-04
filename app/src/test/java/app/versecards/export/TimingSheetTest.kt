package app.versecards.export

import app.versecards.model.Card
import app.versecards.model.Project
import app.versecards.model.VideoSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class TimingSheetTest {
    @Test fun untimedProject_noRows() {
        assertTrue(TimingSheet.rows(Project(id = "test", cards = listOf(Card("one", listOf("One"))))).isEmpty())
    }

    @Test fun onlyDeletedCardsHaveTimings_noRows() {
        val video = VideoSettings(cardTimings = mapOf("deleted" to 0))
        val project = Project(id = "test", cards = listOf(Card("one", listOf("One"))), video = video)
        assertTrue(TimingSheet.rows(project).isEmpty())
    }

    @Test fun excerpt_excludesHiddenCards_andIsVideoRelative() {
        val cards = (1..5).map { Card("card-$it", listOf("Line $it", "continued")) }
        val timings = cards.map { it.id }.zip(listOf(1_000L, 2_000L, 2_500L, 3_101L, 4_000L)).toMap()
        val project = Project(
            id = "test",
            cards = cards,
            video = VideoSettings(startMs = 2_100, endMs = 3_110, fps = 30, cardTimings = timings),
        )

        // 001 and 005 are outside the excerpt. 004's segment is inside but contains no frame.
        assertEquals(
            listOf(
                TimingSheet.Row("002.png", 0, 400, 2_100, "Line 2 / continued"),
                TimingSheet.Row("003.png", 400, 1_001, 2_500, "Line 3 / continued"),
            ),
            TimingSheet.rows(project),
        )
    }

    @Test fun csv_quotingAndLocaleIndependentDecimals() {
        val row = TimingSheet.Row("001.png", 2, 1_235, 61_015, "\"One\",\ntwo\r\nthree")
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            assertEquals(
                "file,start,end,song_start,text\n001.png,0.002,1.235,61.015,\"\"\"One\"\",\ntwo\r\nthree\"\n",
                TimingSheet.csv(listOf(row)),
            )
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test fun lrc_hasMetadataAndStamps() {
        val project = Project(id = "test", title = "Title", artist = "Artist")
        val rows = listOf(
            TimingSheet.Row("001.png", 0, 61_239, 2_000, "One"),
            TimingSheet.Row("002.png", 61_239, 62_000, 63_239, "Two"),
        )
        assertEquals("[ti:Title]\n[ar:Artist]\n[00:00.00]One\n[01:01.23]Two\n", TimingSheet.lrc(rows, project))
    }

    @Test fun cyrillicAndEmoji_unchanged() {
        val text = "Привіт 👩‍👩‍👧 🇺🇦"
        val card = Card("one", listOf(text))
        val project = Project(
            id = "test",
            title = text,
            artist = "🎸",
            cards = listOf(card),
            video = VideoSettings(cardTimings = mapOf(card.id to 500), defaultCardMs = 3_000),
        )
        val rows = TimingSheet.rows(project)

        assertEquals(text, rows.single().text)
        assertEquals("file,start,end,song_start,text\n001.png,0.500,3.500,0.500,$text\n", TimingSheet.csv(rows))
        assertEquals("[ti:$text]\n[ar:🎸]\n[00:00.50]$text\n", TimingSheet.lrc(rows, project))
    }

    @Test fun fileNames_matchExportNaming_over999() {
        val cards = List(1_001) { Card("card-$it", listOf("Line $it")) }
        val project = Project(id = "test", cards = cards, video = VideoSettings(cardTimings = mapOf(cards.first().id to 0)))
        val rows = TimingSheet.rows(project)

        assertEquals(ExportNaming.allFileNames(cards.size), rows.map { it.fileName })
        assertEquals("1001.png", rows.last().fileName)
    }
}
