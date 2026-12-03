package app.versecards.beat

import app.versecards.data.ProjectRepository
import app.versecards.data.ProjectSession
import app.versecards.data.ProjectSessions
import app.versecards.model.BeatGrid
import app.versecards.model.Project
import app.versecards.model.VideoSettings
import java.io.File
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BeatAnalysisManagerTest {
    private val video = VideoSettings(audioFileName = "click.wav", cardTimings = mapOf("card" to 1234L))

    @Test fun analyze_storesGrid_withoutUndoEntry() = runTest {
        val (manager, source, session, repository) = fixture()

        manager.analyze(PROJECT)
        runCurrent()

        val grid = checkNotNull(session.project.value.video.beatGrid)
        assertEquals(BeatAnalysisState.Ready(grid), manager.status.value[PROJECT])
        assertEquals("click.wav", source.fileName)
        assertEquals(video.audioFileName, grid.audioFileName)
        assertEquals(120.0, grid.bpm, 1.0)
        assertEquals(1, grid.analyzerVersion)
        assertTrue(grid.beatsMs.isNotEmpty())
        assertTrue(grid.downbeatsMs.isNotEmpty())
        assertTrue(grid.confidence > 0f)
        assertEquals(video.cardTimings, session.project.value.video.cardTimings)
        assertEquals(ProjectSession.UndoResult.NothingToUndo, session.undo())
        advanceTimeBy(ProjectSession.SAVE_DELAY_MS)
        runCurrent()
        assertEquals(grid, repository.load(PROJECT)?.video?.beatGrid)
    }

    @Test fun existingMatchingGrid_noWork() = runTest {
        val grid = BeatGrid("click.wav", 120.0, listOf(500L))
        val (manager, source, session) = fixture(video.copy(beatGrid = grid))

        manager.analyze(PROJECT)
        runCurrent()

        assertEquals(0, source.calls)
        assertEquals(BeatAnalysisState.Ready(grid), manager.status.value[PROJECT])
        assertEquals(grid, session.project.value.video.beatGrid)
    }

    @Test fun audioChangedDuringAnalysis_dropsResult() = runTest {
        val finishDecode = CompletableDeferred<Unit>()
        val (manager, _, session) = fixture(source = ClickSource { finishDecode.await() })

        manager.analyze(PROJECT)
        runCurrent()
        session.update { it.copy(video = it.video.copy(audioFileName = "new.wav")) }
        finishDecode.complete(Unit)
        runCurrent()

        assertEquals("new.wav", session.project.value.video.audioFileName)
        assertNull(session.project.value.video.beatGrid)
        assertEquals(BeatAnalysisState.Idle, manager.status.value[PROJECT])
    }

    @Test fun noAudio_failed() = runTest {
        val (manager, source) = fixture(video.copy(audioFileName = null))

        manager.analyze(PROJECT)
        runCurrent()

        assertEquals(BeatAnalysisState.Failed("Choose a song first"), manager.status.value[PROJECT])
        assertEquals(0, source.calls)
    }

    @Test fun secondCall_whileRunning_isNoOp() = runTest {
        val (manager, source) = fixture(source = ClickSource { awaitCancellation() })

        manager.analyze(PROJECT)
        runCurrent()
        assertEquals(BeatAnalysisState.Analyzing(0.25f), manager.status.value[PROJECT])
        manager.analyze(PROJECT)
        runCurrent()

        assertEquals(1, source.calls)
        assertEquals(BeatAnalysisState.Analyzing(0.25f), manager.status.value[PROJECT])
    }

    @Test fun cancel_stopsAndReturnsIdle() = runTest {
        val (manager, source, session) = fixture(source = ClickSource { awaitCancellation() })
        manager.analyze(PROJECT)
        runCurrent()

        manager.cancel(PROJECT)
        runCurrent()

        assertEquals(BeatAnalysisState.Idle, manager.status.value[PROJECT])
        assertEquals(1, source.exits)
        assertNull(session.project.value.video.beatGrid)

        source.beforeSamples = {}
        manager.analyze(PROJECT)
        runCurrent()
        assertEquals(2, source.calls)
        assertTrue(manager.status.value[PROJECT] is BeatAnalysisState.Ready)
    }

    private suspend fun TestScope.fixture(initial: VideoSettings = video, source: ClickSource = ClickSource()): Fixture {
        val repository = MemoryRepository(Project(id = PROJECT, video = initial))
        val sessions = ProjectSessions(repository, backgroundScope)
        val session = checkNotNull(sessions.open(PROJECT))
        val manager = BeatAnalysisManager(source, sessions, ::File, backgroundScope, StandardTestDispatcher(testScheduler))
        return Fixture(manager, source, session, repository)
    }

    private data class Fixture(
        val manager: BeatAnalysisManager,
        val source: ClickSource,
        val session: ProjectSession,
        val repository: MemoryRepository,
    )

    private class ClickSource(var beforeSamples: suspend () -> Unit = {}) : PcmSource {
        var calls = 0
        var exits = 0
        var fileName: String? = null

        override suspend fun decodeMono(file: File, sampleRate: Int, sink: (FloatArray, Int) -> Unit, onProgress: (Float) -> Unit) {
            fileName = file.name
            calls++
            try {
                onProgress(0.25f)
                beforeSamples()
                val click = FloatArray(sampleRate / 40) { index ->
                    (0.7 * sin(2 * PI * 440 * index / sampleRate) * (1.0 - index.toDouble() / (sampleRate / 40))).toFloat()
                }
                repeat(40) { beat ->
                    val period = FloatArray((beat + 1) * sampleRate / 2 - beat * sampleRate / 2)
                    click.copyInto(period, sampleRate / 4)
                    sink(period, period.size)
                }
                onProgress(1f)
            } finally {
                exits++
            }
        }
    }

    private class MemoryRepository(initial: Project) : ProjectRepository {
        override val projects = MutableStateFlow(listOf(initial))
        override suspend fun refresh() = Unit
        override suspend fun load(id: String): Project? = projects.value.find { it.id == id }
        override suspend fun save(project: Project) { projects.value = listOf(project) }
        override suspend fun delete(id: String) { projects.value = projects.value.filterNot { it.id == id } }
    }

    private companion object {
        const val PROJECT = "p"
    }
}
