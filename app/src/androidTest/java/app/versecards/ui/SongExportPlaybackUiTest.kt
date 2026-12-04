package app.versecards.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.versecards.MainActivity
import app.versecards.appContainer
import app.versecards.export.ExportStatus
import app.versecards.export.ExportTarget
import app.versecards.model.AspectRatio
import app.versecards.model.Card
import app.versecards.model.Project
import app.versecards.model.SyncedLyrics
import app.versecards.model.TimingSource
import app.versecards.model.VideoSettings
import app.versecards.sync.LyricsSignature
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.zip.ZipInputStream

@RunWith(AndroidJUnit4::class)
class SongExportPlaybackUiTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val project = fixture()
    private val lyricsField get() = rule.onNodeWithTag("lyrics")

    @After fun removeProject() {
        val container = rule.activity.appContainer
        runBlocking { container.repository.delete(project.id) }
        container.exportManager.dismiss()
    }

    @Test fun songTab_highlightsActiveCardLines_whilePlaying() {
        openProject()
        assertTrue(highlightedLines().isEmpty())

        // Drive Compose frames explicitly while the shared clock is playing.
        rule.mainClock.autoAdvance = false
        rule.onNodeWithContentDescription("Play song").performClick()
        rule.waitUntil(5_000) {
            rule.mainClock.advanceTimeByFrame()
            rule.onAllNodesWithText("Card 1 of 3").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithContentDescription("Pause song").assertIsDisplayed()
        assertEquals(project.cards.first().lines, highlightedLines())
    }

    @Test fun songTab_noHighlight_whileFieldFocused() {
        openProject()
        seek(4_000f)
        assertEquals(project.cards[1].lines, highlightedLines())

        lyricsField.performClick().assertIsFocused()
        assertTrue(highlightedLines().isEmpty())
        assertEquals(project.lyrics, renderedLyrics().text)
        val start = project.lyrics.indexOf(project.cards[1].text)
        lyricsField.performSemanticsAction(SemanticsActions.SetSelection) { select ->
            assertTrue(select(start, start + project.cards[1].text.length, false))
        }
        rule.onNodeWithText("Make card from selection").assertIsEnabled()
    }

    @Test fun songTab_showsTimingSourceAndStaleLyrics() {
        val synced = SyncedLyrics("[00:02.40]First", TimingSource.LRCLIB, LyricsSignature.of("Old lyrics"), createdAt = 0)
        openProject(project.copy(syncedLyrics = synced, video = project.video.copy(timingSource = TimingSource.LRCLIB)))

        rule.onNodeWithText("Timings: synced from LRCLIB").assertExists()
        rule.onNodeWithText("Lyrics changed since the last sync. Sync again on the Video tab.").assertExists()
    }

    @Test fun exportTab_highlightsActiveFile() {
        openProject()
        rule.onNode(hasText("Export") and hasClickAction()).performClick()
        rule.onNodeWithText("002.png").assertDoesNotExist()
        rule.onNodeWithText("Includes timings.csv and timings.lrc for your video editor.").assertExists()

        seek(4_000f)
        rule.onNode(hasText("002.png") and hasText("plays 0:06.00–0:09.00")).assertIsDisplayed().assertIsSelected()
        seek(7_000f)
        rule.onNode(hasText("003.png") and hasText("plays 0:09.00–0:12.00")).assertIsDisplayed().assertIsSelected()
        rule.onNodeWithText("002.png").assertDoesNotExist()
    }

    @Test fun zipExport_containsTimingSheet() = runBlocking {
        val container = rule.activity.appContainer
        val manager = container.exportManager
        manager.exportForShare(project, asZip = true)
        val status = withTimeout(60_000) {
            manager.status.first { it !is ExportStatus.Idle && it !is ExportStatus.Running }
        }
        assertTrue(status.toString(), status is ExportStatus.Succeeded)
        status as ExportStatus.Succeeded
        assertEquals(ExportTarget.SHARE_ZIP, status.target)
        assertEquals(project.cards.size, status.count)
        val resolver = rule.activity.contentResolver
        val stream = checkNotNull(resolver.openInputStream(status.shareUris.single()))
        ZipInputStream(stream).use { zip ->
            assertEquals("001.png", zip.nextEntry.name)
            assertEquals("002.png", zip.nextEntry.name)
            assertEquals("003.png", zip.nextEntry.name)
            assertEquals("timings.csv", zip.nextEntry.name)
            val firstLine = project.cards.first().lines.joinToString(" / ")
            assertEquals(
                "file,start,end,song_start,text\n001.png,0.400,4.000,2.400,$firstLine\n" +
                    "002.png,4.000,7.000,6.000,Second line\n003.png,7.000,10.000,9.000,Third line\n",
                zip.readBytes().decodeToString(),
            )
            assertEquals("timings.lrc", zip.nextEntry.name)
            assertEquals(
                "[ti:${project.title}]\n[ar:${project.artist}]\n[00:00.40]$firstLine\n" +
                    "[00:04.00]Second line\n[00:07.00]Third line\n",
                zip.readBytes().decodeToString(),
            )
            assertEquals(null, zip.nextEntry)
        }
    }

    private fun openProject(model: Project = project) {
        val repository = rule.activity.appContainer.repository
        runBlocking { repository.save(model) }
        rule.waitUntil(5_000) { rule.onAllNodes(hasScrollAction()).fetchSemanticsNodes().isNotEmpty() }
        // The keyed project list can keep its viewport below a newly inserted row.
        rule.onNode(hasScrollAction()).performScrollToNode(hasText(model.title))
        rule.onNodeWithText(model.title).assertIsDisplayed().performClick()
        rule.waitUntil(5_000) {
            rule.onAllNodesWithContentDescription("Play song").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun seek(offsetMs: Float) {
        rule.onNodeWithContentDescription("Song position")
            .performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(offsetMs)) }
    }

    private fun renderedLyrics(): AnnotatedString {
        val layouts = mutableListOf<TextLayoutResult>()
        lyricsField.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        return layouts.single().layoutInput.text
    }

    private fun highlightedLines(): List<String> {
        val text = renderedLyrics()
        return text.spanStyles.filter { it.item.background != Color.Unspecified }
            .map { text.text.substring(it.start, it.end) }
    }

    private fun fixture(): Project {
        val id = UUID.randomUUID().toString()
        val cards = listOf(
            Card("first", listOf("Перший рядок 🎸", "Keep singing")),
            Card("second", listOf("Second line")),
            Card("third", listOf("Third line")),
        )
        val now = System.currentTimeMillis()
        return Project(
            id = id,
            title = "Playback export ${id.take(8)}",
            artist = "Артист",
            lyrics = "[Verse]\n  ${cards.first().text}\n\n[Chorus]\nSecond line\nThird line",
            cards = cards,
            aspectRatio = AspectRatio.SQUARE_1_1,
            video = VideoSettings(startMs = 2_000, endMs = 12_000, cardTimings = mapOf("first" to 2_400, "second" to 6_000, "third" to 9_000)),
            createdAt = now,
            updatedAt = now,
        )
    }
}
