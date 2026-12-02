package app.versecards.data

import app.versecards.data.ProjectSession.UndoResult
import app.versecards.model.Project
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProjectSessionTest {
    private val initial = Project(id = "p", title = "Original", updatedAt = 1_700_000_000_000L)

    @Test fun update_ignoresAnUnchangedProject() = runTest {
        val repository = RecordingRepository(initial)
        val session = newSession(repository)
        advanceTimeBy(100)

        session.update("No change") { it.copy() }
        advanceTimeBy(ProjectSession.MAX_SAVE_DELAY_MS)
        runCurrent()

        assertEquals(initial, session.project.value)
        assertTrue(repository.saves.isEmpty())
        assertNull(session.undoLabel.value)
        assertEquals(UndoResult.NothingToUndo, session.undo())
    }

    @Test fun update_savesOnce400msAfterAnEdit() = runTest {
        val repository = RecordingRepository(initial)
        val session = newSession(repository)

        session.update { it.copy(title = "Edited") }
        val edited = session.project.value
        advanceTimeBy(399)
        runCurrent()
        assertTrue(repository.saves.isEmpty())

        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(edited), repository.saves)
        advanceTimeBy(ProjectSession.MAX_SAVE_DELAY_MS)
        runCurrent()
        assertEquals(listOf(edited), repository.saves)
    }

    @Test fun update_savesWithinThreeSecondsDuringContinuousEdits() = runTest {
        val repository = RecordingRepository(initial)
        val session = newSession(repository)

        for (elapsed in 0L..5_000L step 100L) {
            if (elapsed > 0) advanceTimeBy(100)
            session.update { it.copy(lyrics = "Lyrics at ${elapsed}ms") }
            runCurrent()
            when (elapsed) {
                400L -> assertTrue("Recent edits should restart the debounce", repository.saves.isEmpty())
                3_000L -> assertTrue("Expected a save by 3 seconds while edits continue", repository.saves.isNotEmpty())
            }
        }

        advanceTimeBy(ProjectSession.SAVE_DELAY_MS)
        runCurrent()
        assertEquals(session.project.value, repository.saves.last())
        assertEquals("Lyrics at 5000ms", repository.saves.last().lyrics)
    }

    @Test fun undo_restoresChangedFieldsAndSchedulesASave() = runTest {
        val repository = RecordingRepository(initial)
        val session = newSession(repository)
        session.update("Edit song details") { it.copy(title = "Edited", artist = "New artist") }
        session.update { it.copy(lyrics = "Lyrics added later") }
        advanceTimeBy(ProjectSession.SAVE_DELAY_MS)
        runCurrent()
        val beforeUndo = session.project.value
        assertEquals(listOf(beforeUndo), repository.saves)

        assertEquals(UndoResult.Undone("Edit song details"), session.undo())
        val restored = session.project.value
        assertEquals(initial.title, restored.title)
        assertEquals(initial.artist, restored.artist)
        assertEquals("Lyrics added later", restored.lyrics)
        assertEquals(listOf(beforeUndo), repository.saves)

        advanceTimeBy(ProjectSession.SAVE_DELAY_MS)
        runCurrent()
        assertEquals(listOf(beforeUndo, restored), repository.saves)
    }

    @Test fun undo_blocksWhenALaterEditChangesTheSameField() = runTest {
        val repository = RecordingRepository(initial)
        val session = newSession(repository)
        session.update("Edit song details") { it.copy(title = "Edited", artist = "New artist") }
        session.update { it.copy(artist = "Later artist") }
        val later = session.project.value

        assertEquals(UndoResult.Blocked("Edit song details"), session.undo())
        assertEquals(later, session.project.value)
    }

    @Test fun undoLabel_followsTheTopOfTheStackAndClearsWhenEmpty() = runTest {
        val repository = RecordingRepository(initial)
        val session = newSession(repository)
        assertNull(session.undoLabel.value)
        assertEquals(UndoResult.NothingToUndo, session.undo())

        session.update("Rename") { it.copy(title = "Edited") }
        assertEquals("Rename", session.undoLabel.value)
        session.update("Change artist") { it.copy(artist = "New artist") }
        assertEquals("Change artist", session.undoLabel.value)

        assertEquals(UndoResult.Undone("Change artist"), session.undo())
        assertEquals("Rename", session.undoLabel.value)
        assertEquals(UndoResult.Undone("Rename"), session.undo())
        assertNull(session.undoLabel.value)
        assertEquals(UndoResult.NothingToUndo, session.undo())
    }

    @Test fun undo_keepsOnlyTheThirtyMostRecentEntries() = runTest {
        val repository = RecordingRepository(initial)
        val session = newSession(repository)
        for (edit in 1..31) {
            session.update("Edit $edit") { it.copy(title = "Title $edit") }
        }

        for (edit in 31 downTo 2) {
            assertEquals(UndoResult.Undone("Edit $edit"), session.undo())
            assertEquals("Title ${edit - 1}", session.project.value.title)
        }
        assertEquals(UndoResult.NothingToUndo, session.undo())
        assertEquals("Title 1", session.project.value.title)
    }

    @Test fun autosave_reportsOneErrorKeepsTheEditAndRetriesOnTheNextEdit() = runTest {
        val repository = RecordingRepository(initial).apply { saveFailure = IOException("Disk full") }
        val session = newSession(repository)
        val errors = mutableListOf<String>()
        backgroundScope.launch { session.saveErrors.collect { errors.add(it) } }
        runCurrent()

        session.update { it.copy(title = "Unsaved edit") }
        val edited = session.project.value
        advanceTimeBy(ProjectSession.SAVE_DELAY_MS)
        runCurrent()

        assertEquals(1, errors.size)
        assertTrue(errors.single().contains("Disk full"))
        assertEquals("Unsaved edit", edited.title)
        assertEquals(edited, session.project.value)
        assertTrue(repository.saves.isEmpty())
        assertEquals(initial, repository.load(initial.id))

        repository.saveFailure = null
        session.update { it.copy(artist = "New artist") }
        val recovered = session.project.value
        assertEquals("Unsaved edit", recovered.title)
        assertEquals("New artist", recovered.artist)
        advanceTimeBy(ProjectSession.SAVE_DELAY_MS)
        runCurrent()
        assertEquals(listOf(recovered), repository.saves)
        assertEquals(1, errors.size)
    }

    @Test fun flush_savesAPendingEditImmediately() = runTest {
        val repository = RecordingRepository(initial)
        val session = newSession(repository)
        session.update { it.copy(title = "Edited") }
        advanceTimeBy(100)
        runCurrent()
        assertTrue(repository.saves.isEmpty())

        val edited = session.project.value
        session.flush()
        runCurrent()
        assertEquals(listOf(edited), repository.saves)

        advanceTimeBy(ProjectSession.SAVE_DELAY_MS)
        runCurrent()
        assertEquals(listOf(edited), repository.saves)
    }

    @Test fun open_reusesTheSessionAndCloseSavesItsPendingEdits() = runTest {
        val repository = RecordingRepository(initial)
        val sessions = ProjectSessions(repository, backgroundScope)
        val session = checkNotNull(sessions.open(initial.id))
        session.update { it.copy(title = "Edited") }
        val edited = session.project.value
        assertSame(session, sessions.open(initial.id))
        assertTrue(repository.saves.isEmpty())

        sessions.close(initial.id)
        assertEquals(listOf(edited), repository.saves)
        val reopened = checkNotNull(sessions.open(initial.id))
        assertNotSame(session, reopened)
        assertEquals(edited, reopened.project.value)

        advanceTimeBy(ProjectSession.SAVE_DELAY_MS)
        runCurrent()
        assertEquals(listOf(edited), repository.saves)
    }

    @Test fun autosave_preservesCyrillicAndEmojiInTheTitle() = runTest {
        val repository = RecordingRepository(initial)
        val session = newSession(repository)
        val title = "Мрія 👩‍🎤 🇺🇦"

        session.update { it.copy(title = title) }
        assertEquals(title, session.project.value.title)
        advanceTimeBy(ProjectSession.SAVE_DELAY_MS)
        runCurrent()
        assertEquals(title, repository.saves.single().title)
    }

    private fun TestScope.newSession(repository: ProjectRepository): ProjectSession =
        ProjectSession(initial, repository, backgroundScope) { initial.updatedAt + testScheduler.currentTime }

    private class RecordingRepository(initial: Project) : ProjectRepository {
        private val stored = MutableStateFlow(listOf(initial))
        override val projects = stored.asStateFlow()
        val saves = mutableListOf<Project>()
        var saveFailure: IOException? = null

        override suspend fun refresh() = Unit

        override suspend fun load(id: String): Project? = stored.value.find { it.id == id }

        override suspend fun save(project: Project) {
            saveFailure?.let { throw it }
            saves.add(project)
            stored.value = stored.value.filterNot { it.id == project.id } + project
        }

        override suspend fun delete(id: String) {
            stored.value = stored.value.filterNot { it.id == id }
        }
    }
}
