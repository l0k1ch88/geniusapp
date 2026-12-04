package app.versecards.ui.playback

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.versecards.MainActivity
import app.versecards.appContainer
import app.versecards.model.Card
import app.versecards.model.Project
import app.versecards.model.VideoSettings
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class EditorPlaybackBarTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val projectId = UUID.randomUUID().toString()
    private val title = "Playback test ${projectId.take(8)}"
    private val play = "Play song"
    private val pause = "Pause song"
    private val slider get() = rule.onNodeWithContentDescription("Song position")

    @After
    fun removeProject() {
        val repository = rule.activity.appContainer.repository
        runBlocking { repository.delete(projectId) }
    }

    @Test fun bar_visibleOnSongVideoExport_hiddenOnCardsDesign() {
        openProject()
        for (tab in listOf("Song", "Video", "Export")) {
            selectTab(tab)
            rule.onNodeWithContentDescription(play).assertIsDisplayed()
            slider.assertIsDisplayed()
        }
        for (tab in listOf("Cards", "Design")) {
            selectTab(tab)
            rule.onNodeWithContentDescription(play).assertDoesNotExist()
            slider.assertDoesNotExist()
        }
    }

    @Test fun play_advancesPosition_andCardLabel() {
        openProject()
        rule.onNodeWithText("Intro").assertIsDisplayed()
        assertEquals(0f, position(), 0f)
        playWithManualFrames()
        advanceUntil { rule.onAllNodesWithText("Card 1 of 3").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(position() >= 400f)
        rule.onNodeWithContentDescription(pause).performClick()
        advanceUntil { rule.onAllNodesWithContentDescription(play).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun switchingTabs_keepsPlaying() {
        openProject()
        playWithManualFrames()
        val initialPosition = position()
        selectTab("Cards")
        slider.assertDoesNotExist()
        selectTab("Design")
        slider.assertDoesNotExist()
        selectTab("Video")
        rule.onNodeWithContentDescription(pause).assertIsDisplayed()
        selectTab("Export")
        rule.onNodeWithContentDescription(pause).assertIsDisplayed()
        advanceUntil { position() > initialPosition }
        rule.onNodeWithContentDescription(pause).performClick()
    }

    @Test fun seekSlider_updatesActiveCard() {
        openProject()
        seek(4_000f)
        rule.onNodeWithText("Card 2 of 3").assertIsDisplayed()
        rule.onNodeWithText("0:06.00 / 0:12.00").assertIsDisplayed()
        selectTab("Export")
        rule.onNodeWithText("Card 2 of 3").assertIsDisplayed()
        assertEquals(4_000f, position(), 0f)
    }

    @Test fun missingSong_usesSilentClock_andRestartsAtEnd() {
        openProject(audioFileName = "missing-$projectId.wav")
        rule.onNodeWithText("Song file missing").assertIsDisplayed()
        seek(9_500f)
        playWithManualFrames()
        advanceUntil { rule.onAllNodesWithContentDescription(play).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(10_000f, position(), 0f)
        rule.onNodeWithText("Card 3 of 3").assertIsDisplayed()
        rule.onNodeWithContentDescription(play).performClick()
        advanceUntil { rule.onAllNodesWithContentDescription(pause).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(position() < 9_500f)
        rule.onNodeWithContentDescription(pause).performClick()
    }

    private fun openProject(audioFileName: String? = null) {
        val cards = listOf("Перший рядок 🎸", "Second line", "Third line")
            .mapIndexed { index, line -> Card("card-$index", listOf(line)) }
        val now = System.currentTimeMillis()
        val project = Project(
            id = projectId,
            title = title,
            lyrics = cards.joinToString("\n") { it.text },
            cards = cards,
            createdAt = now,
            updatedAt = now,
            video = VideoSettings(
                audioFileName = audioFileName,
                startMs = 2_000,
                endMs = 12_000,
                cardTimings = cards.map { it.id }.zip(listOf(2_400L, 6_000L, 9_000L)).toMap(),
            ),
        )
        val repository = rule.activity.appContainer.repository
        runBlocking { repository.save(project) }
        rule.waitUntil(5_000) { rule.onAllNodes(hasScrollAction()).fetchSemanticsNodes().isNotEmpty() }
        // The keyed project list can keep its viewport below a newly inserted row.
        rule.onNode(hasScrollAction()).performScrollToNode(hasText(title))
        rule.onNodeWithText(title).assertIsDisplayed().performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription(play).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun selectTab(tab: String) {
        rule.onNode(hasText(tab) and hasClickAction()).performClick()
        if (!rule.mainClock.autoAdvance) rule.mainClock.advanceTimeBy(500)
    }

    private fun position(): Float =
        slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current

    private fun seek(offsetMs: Float) {
        slider.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(offsetMs)) }
    }

    private fun playWithManualFrames() {
        // Playback follows real time. Advance Compose frames explicitly so idling never waits for the song to end.
        rule.mainClock.autoAdvance = false
        rule.onNodeWithContentDescription(play).performClick()
        advanceUntil { rule.onAllNodesWithContentDescription(pause).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun advanceUntil(condition: () -> Boolean) {
        rule.waitUntil(5_000) {
            rule.mainClock.advanceTimeByFrame()
            condition()
        }
    }
}
