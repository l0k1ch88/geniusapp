package app.versecards.beat

import app.versecards.data.ProjectSessions
import app.versecards.model.BeatGrid
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface BeatAnalysisState {
    data object Idle : BeatAnalysisState
    data class Analyzing(val progress: Float) : BeatAnalysisState
    data class Ready(val grid: BeatGrid) : BeatAnalysisState
    data class Failed(val message: String) : BeatAnalysisState
}

class BeatAnalysisManager(
    private val source: PcmSource,
    private val sessions: ProjectSessions,
    private val audioFileFor: (String) -> File?,
    private val scope: CoroutineScope,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
) {
    private val lock = Any()
    private val jobs = mutableMapOf<String, Job>()
    private val _status = MutableStateFlow<Map<String, BeatAnalysisState>>(emptyMap())
    val status: StateFlow<Map<String, BeatAnalysisState>> = _status.asStateFlow()

    fun analyze(projectId: String) {
        val job = synchronized(lock) {
            if (projectId in jobs) return
            scope.launch(start = CoroutineStart.LAZY) { analyzeProject(projectId) }.also { run ->
                jobs[projectId] = run
                setStatus(projectId, BeatAnalysisState.Analyzing(0f))
                run.invokeOnCompletion {
                    synchronized(lock) {
                        jobs.remove(projectId)
                        if (_status.value[projectId] is BeatAnalysisState.Analyzing) {
                            setStatus(projectId, BeatAnalysisState.Idle)
                        }
                    }
                }
            }
        }
        job.start()
    }

    fun cancel(projectId: String) {
        synchronized(lock) {
            if (_status.value[projectId] is BeatAnalysisState.Analyzing) {
                setStatus(projectId, BeatAnalysisState.Idle)
                jobs[projectId]?.cancel()
            }
        }
    }

    private suspend fun analyzeProject(projectId: String) {
        val job = currentCoroutineContext().job
        try {
            val session = sessions.open(projectId) ?: error("Project not found")
            val video = session.project.value.video
            val audioName = video.audioFileName ?: error("Choose a song first")
            val cached = video.beatGrid?.takeIf { it.audioFileName == audioName }
            if (cached != null) {
                whileActive(projectId, job) { setStatus(projectId, BeatAnalysisState.Ready(cached)) }
                return
            }

            val grid = withContext(worker) {
                val file = audioFileFor(audioName) ?: error("The song file is missing")
                val envelope = OnsetEnvelope(SAMPLE_RATE)
                source.decodeMono(file, SAMPLE_RATE, { samples, count ->
                    ensureActive()
                    envelope.accept(samples, count)
                }, { progress ->
                    whileActive(projectId, job) {
                        setStatus(projectId, BeatAnalysisState.Analyzing(progress))
                    }
                })
                ensureActive()
                val beats = BeatTracker.track(envelope.finish(), envelope.framesPerSecond)
                BeatGrid(audioName, beats.bpm, beats.beatsMs, beats.downbeatsMs, beats.confidence, analyzerVersion = 1)
            }
            whileActive(projectId, job) {
                // Resume on the app scope before editing the shared working copy.
                session.update(undoLabel = null) { project ->
                    if (project.video.audioFileName == audioName) project.copy(video = project.video.copy(beatGrid = grid))
                    else project
                }
                val state = if (session.project.value.video.audioFileName == audioName) BeatAnalysisState.Ready(grid)
                else BeatAnalysisState.Idle
                setStatus(projectId, state)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            whileActive(projectId, job) {
                setStatus(projectId, BeatAnalysisState.Failed(e.message ?: "Couldn't analyse the song"))
            }
        }
    }

    private inline fun whileActive(projectId: String, job: Job, action: () -> Unit) {
        synchronized(lock) {
            if (jobs[projectId] === job && job.isActive && _status.value[projectId] is BeatAnalysisState.Analyzing) {
                action()
            }
        }
    }

    private fun setStatus(projectId: String, state: BeatAnalysisState) {
        _status.value += (projectId to state)
    }

    private companion object {
        const val SAMPLE_RATE = 11_025
    }
}
