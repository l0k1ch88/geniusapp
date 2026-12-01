package app.versecards

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.versecards.model.Project
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Drives the real app: create project -> enter song + lyrics -> generate -> cards saved to disk. */
@RunWith(AndroidJUnit4::class)
class CoreWorkflowUiTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test
    fun createProjectEnterLyricsAndGenerateCards() {
        try {
            workflow()
        } catch (t: Throwable) {
            android.util.Log.e("CoreWorkflowUiTest", "workflow failed", t)
            throw t
        }
    }

    private fun workflow() {
        val title = "UI test ${System.currentTimeMillis()}"
        rule.onNodeWithContentDescription("New project").performClick()
        // Creating the project saves it on an IO thread before navigating; Compose idling doesn't track that.
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("title").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("title").performTextInput(title)
        rule.onNodeWithTag("artist").performTextInput("Гурт 🎸")
        rule.onNodeWithTag("lyrics").performTextInput("First line\nSecond line\nThird line\n\nFourth line\nFifth line\nSixth line")
        rule.onNodeWithTag("generate").performScrollTo().assertIsDisplayed().performClick()

        rule.waitUntil(5_000) { rule.onAllNodesWithText("4 cards").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("First line / Second line").assertIsDisplayed()
        rule.onNodeWithText("Sixth line").assertIsDisplayed()

        // The project (with its cards) must be persisted, i.e. survive an app restart.
        val repo = rule.activity.appContainer.repository
        var saved: Project? = null
        rule.waitUntil(5_000) {
            saved = runBlocking { repo.refresh(); repo.projects.value.firstOrNull { it.title == title } }
            saved?.cards?.size == 4
        }
        val p = saved!!
        assertEquals("Гурт 🎸", p.artist)
        assertEquals(listOf(listOf("First line", "Second line"), listOf("Third line"), listOf("Fourth line", "Fifth line"), listOf("Sixth line")), p.cards.map { it.lines })
        assertTrue(rule.onAllNodesWithText("Export").fetchSemanticsNodes().isNotEmpty())
        rule.onNode(hasText("Export")).performClick()
        rule.onNodeWithText("Named in playback order: 001.png … 004.png").assertIsDisplayed()

        // Leave the editor before the rule tears the activity down.
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription("New project").fetchSemanticsNodes().isNotEmpty() }
    }
}
