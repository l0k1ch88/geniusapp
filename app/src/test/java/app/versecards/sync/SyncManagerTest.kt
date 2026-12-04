package app.versecards.sync

import app.versecards.data.ProjectRepository
import app.versecards.data.ProjectSession
import app.versecards.data.ProjectSessions
import app.versecards.model.Project
import app.versecards.model.TimingSource
import app.versecards.model.VideoSettings
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class SyncManagerTest {
    @get:Rule val temp = TemporaryFolder()

    private val lrclib = FakeHttpTransport()
    private val alignment = FakeHttpTransport()
    private val project = syncProject().copy(video = VideoSettings(
        cardTimings = mapOf("c0" to 100L, "c3" to 7_000L),
        timingSource = TimingSource.MANUAL,
        unsnappedCardIds = setOf("c3"),
    ))
    private val synced = SyncState.Synced(TimingSource.LRCLIB, 4, 4, emptySet())

    @Test fun appliesAsOneUndoableEdit_andUndoRestores() = runTest {
        val (manager, session, projects) = fixture()
        val partialLrc = FULL_SYNC_LRC.substringBeforeLast('\n')
        lrclib.respond(200, Json.encodeToString(syncRecord(partialLrc)))
        manager.sync(project.id)
        runCurrent()
        val applied = session.project.value
        assertEquals(mapOf("c0" to 1_000L, "c1" to 3_000L, "c2" to 5_000L), applied.video.cardTimings)
        assertEquals(TimingSource.LRCLIB, applied.video.timingSource)
        assertEquals(emptySet<String>(), applied.video.unsnappedCardIds)
        assertEquals(partialLrc, applied.syncedLyrics?.lrc)
        assertEquals(synced.copy(timedCards = 3, warnings = setOf(SyncWarning.LOW_COVERAGE)), manager.status.value[project.id])
        assertEquals("sync timings", session.undoLabel.value)
        assertEquals(ProjectSession.UndoResult.Undone("sync timings"), session.undo())
        assertEquals(project.video, session.project.value.video)
        assertEquals(applied.syncedLyrics, session.project.value.syncedLyrics)
        assertEquals(ProjectSession.UndoResult.NothingToUndo, session.undo())

        advanceTimeBy(ProjectSession.SAVE_DELAY_MS)
        runCurrent()
        assertEquals(session.project.value, projects.load(project.id))

        manager.sync(project.id)
        runCurrent()
        assertEquals(applied.video, session.project.value.video)
        assertEquals(1, lrclib.requests.size)
        manager.reset(project.id)
        assertEquals(SyncState.Idle, manager.status.value[project.id])
    }

    @Test fun restart_cancelsPrevious() = runTest {
        val (manager, session) = fixture()
        val cancelled = CompletableDeferred<Unit>()
        lrclib.enqueue {
            try {
                awaitCancellation()
            } finally {
                cancelled.complete(Unit)
            }
        }
        lrclib.respond(200, Json.encodeToString(syncRecord()))
        manager.sync(project.id)
        runCurrent()
        assertEquals(SyncState.Fetching(SyncStep.SEARCHING_LRCLIB), manager.status.value[project.id])
        manager.sync(project.id)
        runCurrent()
        assertTrue(cancelled.isCompleted)
        assertEquals(2, lrclib.requests.size)
        assertEquals(synced, manager.status.value[project.id])
        assertEquals(ProjectSession.UndoResult.Undone("sync timings"), session.undo())
        assertEquals(ProjectSession.UndoResult.NothingToUndo, session.undo())
    }

    @Test fun lyricsChangedMidSync_notApplied() = runTest {
        verifyEditPreventsApply { it.copy(lyrics = it.lyrics + "\nA brand new line") }
    }

    @Test fun cardsChangedMidSync_notApplied() = runTest {
        verifyEditPreventsApply { it.copy(cards = it.cards.reversed()) }
    }

    @Test fun cancel_returnsIdle() = runTest {
        val audio = temp.newFile("song.wav").apply { writeText("audio") }
        val withAudio = project.copy(video = project.video.copy(audioFileName = audio.name))
        val (manager, session) = fixture(withAudio, audio)
        val polling = CompletableDeferred<Unit>()
        alignment.respond(202, """{"jobId":"job","pollAfterMs":1}""")
        alignment.enqueue {
            polling.complete(Unit)
            awaitCancellation()
        }
        alignment.respond(204)
        manager.sync(project.id, SyncMode.ALIGN_NOW)
        polling.await()
        manager.cancel(project.id)
        assertEquals(SyncState.Idle, manager.status.value[project.id])
        runCurrent()
        assertEquals(listOf("POST", "GET", "DELETE"), alignment.requests.map { it.method })
        assertEquals("https://align.example/v1/alignments/job", alignment.requests.last().url)
        assertEquals(withAudio, session.project.value)
        assertTrue(lrclib.requests.isEmpty())
    }

    private suspend fun TestScope.verifyEditPreventsApply(transform: (Project) -> Project) {
        val (manager, session) = fixture()
        val response = CompletableDeferred<HttpResponse>()
        lrclib.enqueue { response.await() }
        manager.sync(project.id)
        runCurrent()
        session.update(transform = transform)
        val edited = session.project.value
        response.complete(HttpResponse(200, emptyMap(), Json.encodeToString(syncRecord()).encodeToByteArray()))
        runCurrent()
        assertEquals(SyncState.Unavailable(UnavailableReason.LYRICS_CHANGED_DURING_SYNC), manager.status.value[project.id])
        assertEquals(edited, session.project.value)
        assertNull(session.undoLabel.value)
    }

    private suspend fun TestScope.fixture(initial: Project = project, audio: File? = null): Fixture {
        val projects = MemoryProjects(initial)
        val sessions = ProjectSessions(projects, backgroundScope)
        val session = checkNotNull(sessions.open(initial.id))
        val repository = SyncRepository(
            LrclibClient(lrclib, "sync-test"),
            AlignmentClient(alignment, "https://align.example", "sync-test", clock = { testScheduler.currentTime }),
            { name -> audio?.takeIf { it.name == name } },
        )
        return Fixture(SyncManager(repository, sessions, backgroundScope), session, projects)
    }

    private data class Fixture(val manager: SyncManager, val session: ProjectSession, val projects: MemoryProjects)

    private class MemoryProjects(initial: Project) : ProjectRepository {
        override val projects = MutableStateFlow(listOf(initial))
        override suspend fun refresh() = Unit
        override suspend fun load(id: String): Project? = projects.value.find { it.id == id }
        override suspend fun save(project: Project) { projects.value = listOf(project) }
        override suspend fun delete(id: String) { projects.value = projects.value.filterNot { it.id == id } }
    }
}
