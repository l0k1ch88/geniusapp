package app.versecards.data

import app.versecards.model.Project
import app.versecards.render.CardAnalyzer
import app.versecards.render.CardIssues
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * In-memory working copy of one project shared by all screens that edit it. Every change is
 * saved automatically shortly afterwards (and immediately on [flush], e.g. when the app goes to
 * the background), so edits survive rotation, navigation and process death.
 */
class ProjectSession(
    initial: Project,
    private val repository: ProjectRepository,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _project = MutableStateFlow(initial)
    val project: StateFlow<Project> = _project.asStateFlow()

    /** An undoable change: the project just before and just after it. */
    private data class UndoEntry(val label: String, val before: Project, val after: Project)
    private val undoStack = ArrayDeque<UndoEntry>()
    private val _undoLabel = MutableStateFlow<String?>(null)
    /** Description of the last undoable change, or null when there is nothing to undo. */
    val undoLabel: StateFlow<String?> = _undoLabel.asStateFlow()

    private var saveJob: Job? = null
    private val saveMutex = Mutex()
    private var lastSaved: Project? = initial

    /** Per-card layout problems (overflow etc.), recomputed off the main thread after edits. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val issues: StateFlow<Map<String, CardIssues>> = _project
        .map { RenderInputs(it) }
        .distinctUntilChanged()
        .mapLatest { delay(60); CardAnalyzer.analyzeAll(it.project) }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /** Only fields that influence layout; avoids re-measuring while the user types in the lyrics box. */
    private class RenderInputs(val project: Project) {
        private val key = listOf(project.cards, project.globalStyle, project.aspectRatio, project.labelText, project.guides)
        override fun equals(other: Any?) = other is RenderInputs && other.key == key
        override fun hashCode() = key.hashCode()
    }

    /** Applies [transform]; when [undoLabel] is given the previous state can be restored with [undo]. */
    fun update(undoLabel: String? = null, transform: (Project) -> Project) =
        update(undoLabel, keepSyncedLyricsOnUndo = false, transform = transform)

    /** [keepSyncedLyricsOnUndo] lets an edit save a timing cache that survives undo. */
    internal fun update(
        undoLabel: String?,
        keepSyncedLyricsOnUndo: Boolean,
        transform: (Project) -> Project,
    ) {
        val before = _project.value
        val after = transform(before)
        if (after == before) return
        if (undoLabel != null) {
            val undoBefore = if (keepSyncedLyricsOnUndo) before.copy(syncedLyrics = after.syncedLyrics) else before
            undoStack.addLast(UndoEntry(undoLabel, undoBefore, after))
            while (undoStack.size > MAX_UNDO) undoStack.removeFirst()
            _undoLabel.value = undoLabel
        }
        _project.update { after.copy(updatedAt = clock()) }
        scheduleSave()
    }

    sealed interface UndoResult {
        data class Undone(val label: String) : UndoResult
        /** The parts this change touched were edited afterwards; undoing would discard that work. */
        data class Blocked(val label: String) : UndoResult
        data object NothingToUndo : UndoResult
    }

    /**
     * Reverts only the fields the last undoable change modified, and only if they have not been
     * edited since. Unrelated later edits (lyrics, card text, style...) are never rolled back.
     */
    fun undo(): UndoResult {
        val entry = undoStack.lastOrNull() ?: return UndoResult.NothingToUndo
        val restored = UndoMerge.revert(current = _project.value, before = entry.before, after = entry.after)
        undoStack.removeLast()
        _undoLabel.value = undoStack.lastOrNull()?.label
        if (restored == null) return UndoResult.Blocked(entry.label)
        _project.value = restored.copy(updatedAt = clock())
        scheduleSave()
        return UndoResult.Undone(entry.label)
    }

    private val _saveErrors = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** Messages for saves that failed (e.g. storage full); edits stay in memory and are retried. */
    val saveErrors: kotlinx.coroutines.flow.SharedFlow<String> = _saveErrors
    private var pendingSince = 0L

    private fun scheduleSave() {
        saveJob?.cancel()
        val now = clock()
        if (pendingSince == 0L) pendingSince = now
        // Debounce, but never postpone a save by more than MAX_SAVE_DELAY_MS during continuous typing.
        val wait = if (now - pendingSince >= MAX_SAVE_DELAY_MS) 0L else SAVE_DELAY_MS
        saveJob = scope.launch {
            delay(wait)
            saveNow()
        }
    }

    suspend fun saveNow() {
        saveMutex.withLock {
            val current = _project.value
            if (current != lastSaved) {
                try {
                    repository.save(current)
                    lastSaved = current
                    pendingSince = 0L
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _saveErrors.tryEmit("Couldn't save your changes (${e.message ?: e.javaClass.simpleName}). Free some storage space; the app will keep trying.")
                }
            }
        }
    }

    fun flush() {
        saveJob?.cancel()
        scope.launch { saveNow() }
    }

    companion object {
        const val SAVE_DELAY_MS = 400L
        const val MAX_SAVE_DELAY_MS = 3000L
        const val MAX_UNDO = 30
    }
}

/** Opens at most one [ProjectSession] per project id. */
class ProjectSessions(private val repository: ProjectRepository, private val scope: CoroutineScope) {
    private val sessions = HashMap<String, ProjectSession>()
    private val mutex = Mutex()

    suspend fun open(id: String): ProjectSession? = mutex.withLock {
        sessions[id] ?: repository.load(id)?.let { ProjectSession(it, repository, scope).also { s -> sessions[id] = s } }
    }

    suspend fun create(project: Project): ProjectSession = mutex.withLock {
        repository.save(project)
        ProjectSession(project, repository, scope).also { sessions[project.id] = it }
    }

    suspend fun close(id: String) = mutex.withLock {
        sessions.remove(id)?.saveNow()
    }

    suspend fun forget(id: String) = mutex.withLock { sessions.remove(id) }

    fun flushAll() {
        scope.launch { mutex.withLock { sessions.values.toList() }.forEach { it.saveNow() } }
    }
}

/** Field-level three-way revert used by undo. */
internal object UndoMerge {
    private class Field(val get: (Project) -> Any?, val set: (Project, Any?) -> Project, val conflicts: Boolean = true)

    @Suppress("UNCHECKED_CAST")
    private val fields = listOf(
        Field({ it.title }, { p, v -> p.copy(title = v as String) }),
        Field({ it.artist }, { p, v -> p.copy(artist = v as String) }),
        Field({ it.lyrics }, { p, v -> p.copy(lyrics = v as String) }),
        Field({ it.lyricsOrigin }, { p, v -> p.copy(lyricsOrigin = v as app.versecards.model.LyricsOrigin?) }),
        Field({ it.syncedLyrics }, { p, v -> p.copy(syncedLyrics = v as app.versecards.model.SyncedLyrics?) }),
        Field({ it.splitSettings }, { p, v -> p.copy(splitSettings = v as app.versecards.model.SplitSettings) }),
        Field({ it.cards }, { p, v -> p.copy(cards = v as List<app.versecards.model.Card>) }),
        Field({ it.generatedSignature }, { p, v -> p.copy(generatedSignature = v as String?) }),
        Field({ it.cardsEditedSinceGeneration }, { p, v -> p.copy(cardsEditedSinceGeneration = v as Boolean) }, conflicts = false),
        Field({ it.aspectRatio }, { p, v -> p.copy(aspectRatio = v as app.versecards.model.AspectRatio) }),
        Field({ it.globalStyle }, { p, v -> p.copy(globalStyle = v as app.versecards.model.CardStyle) }),
        Field({ it.background }, { p, v -> p.copy(background = v as app.versecards.model.Background) }),
        Field({ it.guides }, { p, v -> p.copy(guides = v as app.versecards.model.GuideSettings) }),
        Field({ it.bandTag }, { p, v -> p.copy(bandTag = v as String) }),
        Field({ it.watermark }, { p, v -> p.copy(watermark = v as String) }),
        Field({ it.video }, { p, v -> p.copy(video = v as app.versecards.model.VideoSettings) }),
    )

    /** Returns [current] with the change before->after reverted, or null if a changed field was edited since. */
    fun revert(current: Project, before: Project, after: Project): Project? {
        var result = current
        for (f in fields) {
            val b = f.get(before)
            val a = f.get(after)
            if (b == a) continue
            val c = f.get(current)
            if (c == a) result = f.set(result, b) else if (f.conflicts) return null
        }
        return result
    }
}
