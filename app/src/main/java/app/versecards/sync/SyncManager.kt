package app.versecards.sync

import app.versecards.data.ProjectSession
import app.versecards.data.ProjectSessions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

class SyncManager(
    private val repository: SyncRepository,
    private val sessions: ProjectSessions,
    private val scope: CoroutineScope,
) {
    private val lock = Any()
    private val jobs = mutableMapOf<String, Job>()
    private val _status = MutableStateFlow<Map<String, SyncState>>(emptyMap())
    val status: StateFlow<Map<String, SyncState>> = _status.asStateFlow()

    fun sync(projectId: String, mode: SyncMode = SyncMode.AUTO) {
        val job = scope.launch(start = CoroutineStart.LAZY) { syncProject(projectId, mode) }
        val previous = synchronized(lock) { jobs.put(projectId, job) }
        job.invokeOnCompletion { cause ->
            synchronized(lock) {
                if (jobs[projectId] === job) {
                    jobs.remove(projectId)
                    if (cause is CancellationException) setStatus(projectId, SyncState.Idle)
                }
            }
        }
        previous?.cancel()
        job.start()
    }

    fun cancel(projectId: String) {
        val job = synchronized(lock) {
            jobs.remove(projectId).also { setStatus(projectId, SyncState.Idle) }
        }
        job?.cancel()
    }

    fun reset(projectId: String) = cancel(projectId)

    private suspend fun syncProject(projectId: String, mode: SyncMode) {
        val job = currentCoroutineContext().job
        try {
            val session = sessions.open(projectId) ?: error("Project not found")
            repository.sync(session.project.value, mode).collect { progress ->
                whileActive(projectId, job) {
                    val state = when (progress) {
                        is SyncProgress.State -> progress.state
                        is SyncProgress.Result -> applyOutcome(session, progress.outcome)
                    }
                    setStatus(projectId, state)
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            whileActive(projectId, job) {
                setStatus(projectId, SyncState.Unavailable(UnavailableReason.FAILED, error.message))
            }
        }
    }

    private fun applyOutcome(session: ProjectSession, outcome: SyncOutcome): SyncState {
        var state: SyncState = outcome.state
        session.update("sync timings", keepSyncedLyricsOnUndo = true) { current ->
            if (LyricsSignature.of(current.lyrics) != outcome.lyricsSignature ||
                current.cards.map { it.id } != outcome.cardIds
            ) {
                state = SyncState.Unavailable(UnavailableReason.LYRICS_CHANGED_DURING_SYNC)
                current
            } else {
                current.copy(
                    video = current.video.copy(
                        cardTimings = outcome.timings,
                        timingSource = outcome.source,
                        unsnappedCardIds = emptySet(),
                    ),
                    syncedLyrics = outcome.syncedLyrics,
                )
            }
        }
        return state
    }

    private inline fun whileActive(projectId: String, job: Job, action: () -> Unit) {
        synchronized(lock) {
            if (jobs[projectId] === job && job.isActive) action()
        }
    }

    private fun setStatus(projectId: String, state: SyncState) {
        _status.value += (projectId to state)
    }
}
