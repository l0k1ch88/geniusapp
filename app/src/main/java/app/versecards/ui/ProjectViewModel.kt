package app.versecards.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.versecards.AppContainer
import app.versecards.beat.BeatAnalysisState
import app.versecards.data.ProjectSession
import app.versecards.lyrics.CardGenerator
import app.versecards.lyrics.ImportedLyrics
import app.versecards.lyrics.SelectionPlacement
import app.versecards.lyrics.SongMatch
import app.versecards.model.AspectRatio
import app.versecards.model.Background
import app.versecards.model.BeatSnapMode
import app.versecards.model.Card
import app.versecards.model.CardStyle
import app.versecards.model.GuideSettings
import app.versecards.model.Project
import app.versecards.model.SplitMode
import app.versecards.model.SplitSettings
import app.versecards.model.SyncedLyrics
import app.versecards.model.TimingSource
import app.versecards.model.VideoLayout
import app.versecards.model.VideoSettings
import app.versecards.render.CardIssues
import app.versecards.sync.CardTimingMapper
import app.versecards.sync.LrcDocument
import app.versecards.sync.LrclibError
import app.versecards.sync.LyricsSignature
import app.versecards.sync.SyncManager
import app.versecards.sync.SyncMode
import app.versecards.sync.SyncState
import app.versecards.sync.UnavailableReason
import app.versecards.video.VideoTimeline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

/** A transient message for a snackbar; [undoable] adds an Undo action. */
data class UiMessage(val text: String, val undoable: Boolean = false)

sealed interface LoadState {
    data object Loading : LoadState
    data object NotFound : LoadState
    data object Ready : LoadState
}

sealed interface ImportSearchState {
    data object Idle : ImportSearchState
    data object Searching : ImportSearchState
    data class Results(val matches: List<SongMatch>) : ImportSearchState
    data object Empty : ImportSearchState
    data class Error(val message: String) : ImportSearchState
}

internal sealed interface LyricsPickState {
    data object Idle : LyricsPickState
    data object Loading : LyricsPickState
    data class Preview(val match: SongMatch, val imported: ImportedLyrics) : LyricsPickState
    data class Error(val match: SongMatch, val message: String) : LyricsPickState
    data class Imported(val regenerate: Boolean) : LyricsPickState
}

private const val MAX_CACHED_LRC_BYTES = 256 * 1024

private fun capImportedLrc(lrc: String): String {
    val bytes = lrc.encodeToByteArray()
    if (bytes.size <= MAX_CACHED_LRC_BYTES) return lrc
    // A complete line boundary preserves both UTF-8 and the text used by the timing mapper.
    val end = (MAX_CACHED_LRC_BYTES - 1 downTo 0).firstOrNull { bytes[it] == 10.toByte() || bytes[it] == 13.toByte() }
    return if (end == null) "" else bytes.decodeToString(endIndex = end)
}

/**
 * Editing actions for one project. Several screens create their own instance for the same
 * project; they all operate on the shared [ProjectSession], so they always agree.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProjectViewModel(
    private val projectId: String,
    private val container: AppContainer,
    private val syncManager: SyncManager = container.syncManager,
) : ViewModel() {
    private val ops = container.cardOperations
    private val session = MutableStateFlow<ProjectSession?>(null)
    val loadState = MutableStateFlow<LoadState>(LoadState.Loading)

    val project: StateFlow<Project?> = session.filterNotNull()
        .flatMapLatest { it.project }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val issues: StateFlow<Map<String, CardIssues>> = session
        .flatMapLatest { it?.issues ?: flowOf(emptyMap()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    val undoLabel: StateFlow<String?> = session
        .flatMapLatest { it?.undoLabel ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val alignmentDeclined = MutableStateFlow(false)
    val syncState: StateFlow<SyncState> = combine(syncManager.status, alignmentDeclined) { states, declined ->
        when (val state = states[projectId] ?: SyncState.Idle) {
            SyncState.Idle -> if (declined) SyncState.Unavailable(UnavailableReason.ALIGNMENT_DECLINED) else state
            else -> state
        }
    }
        .stateIn(viewModelScope, SharingStarted.Eagerly, SyncState.Idle)

    val beatState: StateFlow<BeatAnalysisState> = container.beatAnalysisManager.status
        .map { it[projectId] ?: BeatAnalysisState.Idle }
        .stateIn(viewModelScope, SharingStarted.Eagerly, BeatAnalysisState.Idle)

    val lyricsProviders get() = container.lyricsProviders

    private val _importSearch = MutableStateFlow<ImportSearchState>(ImportSearchState.Idle)
    val importSearch: StateFlow<ImportSearchState> = _importSearch.asStateFlow()
    private val _lyricsPick = MutableStateFlow<LyricsPickState>(LyricsPickState.Idle)
    internal val lyricsPick: StateFlow<LyricsPickState> = _lyricsPick.asStateFlow()
    private var lyricsRequest: Job? = null

    private val _lyricsFieldRevision = MutableStateFlow(0)
    val lyricsFieldRevision: StateFlow<Int> = _lyricsFieldRevision.asStateFlow()

    private val _messages = Channel<UiMessage>(Channel.BUFFERED)
    val messages: Flow<UiMessage> = _messages.receiveAsFlow()

    val exportStatus = container.exportManager.status

    init {
        viewModelScope.launch {
            val s = container.sessions.open(projectId)
            session.value = s
            loadState.value = if (s == null) LoadState.NotFound else LoadState.Ready
            s?.saveErrors?.collect { message(it) }
        }
    }

    private fun current(): Project? = session.value?.project?.value
    private fun indexOf(cardId: String): Int = current()?.cards?.indexOfFirst { it.id == cardId } ?: -1
    private fun message(text: String, undoable: Boolean = false) { _messages.trySend(UiMessage(text, undoable)) }

    private fun edit(undoLabel: String? = null, transform: (Project) -> Project) {
        session.value?.update(undoLabel, transform)
    }

    private fun editCards(undoLabel: String?, transform: (List<Card>) -> List<Card>) {
        edit(undoLabel) { p ->
            val newCards = transform(p.cards)
            if (newCards == p.cards) p else p.copy(cards = newCards, cardsEditedSinceGeneration = true)
        }
    }

    fun flush() { session.value?.flush() }

    fun undo() {
        val before = current()
        when (val r = session.value?.undo()) {
            is ProjectSession.UndoResult.Undone -> {
                val after = current()
                if (after?.lyrics != before?.lyrics || after?.title != before?.title || after?.artist != before?.artist) {
                    _lyricsFieldRevision.value++
                }
                message("Undid: ${r.label}")
            }
            is ProjectSession.UndoResult.Blocked -> message("Can't undo \"${r.label}\": that part was edited afterwards, and undoing would discard those edits.")
            else -> Unit
        }
    }

    // ---- Song & lyrics ----

    fun setTitle(value: String) = edit { it.copy(title = value) }
    fun setArtist(value: String) = edit { it.copy(artist = value) }
    fun setLyrics(value: String) = edit { it.copy(lyrics = value) }

    fun searchLyrics(title: String, artist: String) {
        val provider = lyricsProviders.firstOrNull() ?: return
        if (title.isBlank() && artist.isBlank()) return
        closeLyricsPreview()
        _importSearch.value = ImportSearchState.Searching
        lyricsRequest = viewModelScope.launch {
            val result = provider.search(title, artist)
            ensureActive()
            _importSearch.value = result.fold(
                onSuccess = { if (it.isEmpty()) ImportSearchState.Empty else ImportSearchState.Results(it) },
                onFailure = { ImportSearchState.Error(lyricsServiceMessage(it)) },
            )
        }
    }

    fun cancelLyricsSearch() {
        closeLyricsPreview()
        _importSearch.value = ImportSearchState.Idle
    }

    internal fun closeLyricsPreview() {
        lyricsRequest?.cancel()
        lyricsRequest = null
        _lyricsPick.value = LyricsPickState.Idle
    }

    internal fun previewLyrics(match: SongMatch) = fetchLyrics(match, usePreview = false) {
        _lyricsPick.value = LyricsPickState.Preview(match, it)
    }

    fun importLyrics(match: SongMatch) = fetchLyrics(match, usePreview = true) { imported ->
        val p = current() ?: return@fetchLyrics
        val lyrics = imported.lyrics
        val synced = imported.syncedLrc?.let(::capImportedLrc)?.takeIf { it.isNotEmpty() }?.let {
            SyncedLyrics(it, TimingSource.LRCLIB, LyricsSignature.of(lyrics), createdAt = System.currentTimeMillis())
        }
        edit("import lyrics") {
            it.copy(
                title = it.title.ifBlank { imported.title },
                artist = it.artist.ifBlank { imported.artist },
                lyrics = lyrics,
                lyricsOrigin = imported.origin,
                syncedLyrics = synced,
            )
        }
        _lyricsFieldRevision.value++
        val regenerate = p.cards.isNotEmpty()
        if (regenerate) message("Lyrics imported. Regenerate cards to use them.", undoable = true)
        else generateCards()
        _lyricsPick.value = LyricsPickState.Imported(regenerate)
    }

    private fun fetchLyrics(match: SongMatch, usePreview: Boolean, onFetched: (ImportedLyrics) -> Unit) {
        if (match.instrumental || _lyricsPick.value == LyricsPickState.Loading) return
        val provider = lyricsProviders.firstOrNull() ?: return
        val preview = (_lyricsPick.value as? LyricsPickState.Preview)?.takeIf { usePreview && it.match == match }
        _lyricsPick.value = LyricsPickState.Loading
        lyricsRequest = viewModelScope.launch {
            val result = preview?.let { Result.success(it.imported) } ?: provider.fetchLyrics(match)
            ensureActive()
            val imported = result.getOrElse {
                _lyricsPick.value = LyricsPickState.Error(match, lyricsServiceMessage(it))
                return@launch
            }
            val lyrics = imported.lyrics.ifBlank { imported.syncedLrc?.let { LrcDocument.parse(it).toPlainLyrics() }.orEmpty() }
            if (lyrics.isBlank()) {
                _lyricsPick.value = LyricsPickState.Error(match, "This result has no lyrics.")
            } else {
                onFetched(imported.copy(lyrics = lyrics))
            }
        }
    }

    private fun lyricsServiceMessage(error: Throwable): String = when (error) {
        is CancellationException -> throw error
        LrclibError.Offline -> "You're offline. Lyrics search needs a connection."
        is LrclibError.Busy -> "LRCLIB is busy. Try again shortly."
        LrclibError.NotFound -> "This result is no longer available."
        else -> "Couldn't load lyrics from LRCLIB. Try again."
    }

    fun setSplitMode(mode: SplitMode) = edit { p ->
        val settings = p.splitSettings
        val seeded = if (mode == SplitMode.MANUAL && settings.manualBreaks.isEmpty()) {
            settings.copy(mode = mode, manualBreaks = CardGenerator.suggestedBreaks(p.lyrics, settings.linesPerCard, settings.includeSectionLabels))
        } else settings.copy(mode = mode)
        p.copy(splitSettings = seeded)
    }

    fun setLinesPerCard(n: Int) = edit {
        it.copy(splitSettings = it.splitSettings.copy(linesPerCard = n.coerceIn(SplitSettings.MIN_LINES_PER_CARD, SplitSettings.MAX_LINES_PER_CARD)))
    }

    fun setIncludeSectionLabels(include: Boolean) {
        val manual = current()?.splitSettings?.mode == SplitMode.MANUAL
        edit(if (manual) "show section labels" else null) { p -> withSectionLabels(p, include) }
        if (manual) message("Card breaks were reset to match the new line list", undoable = true)
    }

    private fun withSectionLabels(p: Project, include: Boolean): Project = run {
        // Manual breaks index into a line list whose length depends on this flag, so reseed them.
        val s = p.splitSettings
        val breaks = if (s.mode == SplitMode.MANUAL) CardGenerator.suggestedBreaks(p.lyrics, s.linesPerCard, include) else s.manualBreaks
        p.copy(splitSettings = s.copy(includeSectionLabels = include, manualBreaks = breaks))
    }

    fun toggleManualBreak(afterLineIndex: Int) = edit { p ->
        val breaks = p.splitSettings.manualBreaks.toMutableSet()
        if (!breaks.add(afterLineIndex)) breaks.remove(afterLineIndex)
        p.copy(splitSettings = p.splitSettings.copy(manualBreaks = breaks.sorted()))
    }

    fun resetManualBreaks() = edit { p ->
        val s = p.splitSettings
        p.copy(splitSettings = s.copy(manualBreaks = CardGenerator.suggestedBreaks(p.lyrics, s.linesPerCard, s.includeSectionLabels)))
    }

    /** Generates cards from the current lyrics. The UI must confirm first when cards already exist. */
    fun generateCards(): Boolean {
        val p = current() ?: return false
        if (!CardGenerator.hasLyricLines(p.lyrics)) {
            message("There are no lyric lines to turn into cards yet. Paste or type the lyrics first.")
            return false
        }
        val texts = CardGenerator.generate(p.lyrics, p.splitSettings)
        val replacing = p.cards.isNotEmpty()
        val generated = p.copy(
            cards = ops.fromLines(texts),
            generatedSignature = p.currentSignature,
            cardsEditedSinceGeneration = false,
        )
        val synced = validSyncedLyrics(p)
        val timings = synced?.let { mapLrc(generated, LrcDocument.parse(it.lrc), p.video.syncLeadMs) }
        edit(if (replacing) "regenerate cards" else null) {
            generated.copy(video = p.video.copy(
                cardTimings = timings.orEmpty(),
                timingSource = synced?.source ?: TimingSource.NONE,
                unsnappedCardIds = emptySet(),
            ))
        }
        val created = "Created ${texts.size} cards"
        message(if (timings == null) created else "$created. Timed ${timings.size} from synced lyrics.", undoable = replacing)
        return true
    }

    // ---- Card editing ----

    fun setCardText(cardId: String, text: String) {
        val i = indexOf(cardId).takeIf { it >= 0 } ?: return
        editCards(null) { ops.setText(it, i, text) }
    }

    fun splitCardAt(cardId: String, text: String, offset: Int): Boolean {
        val i = indexOf(cardId).takeIf { it >= 0 } ?: return false
        val p = current() ?: return false
        val result = ops.splitAtOffset(p.cards, i, text, offset)
        if (result == null) {
            message("Place the cursor between lyrics to split this card into two.")
            return false
        }
        editCards("split card") { result }
        return true
    }

    fun splitCardAtLine(cardId: String, lineIndex: Int) {
        val i = indexOf(cardId).takeIf { it >= 0 } ?: return
        editCards("split card") { ops.splitAtLine(it, i, lineIndex) }
    }

    fun mergeWithNext(cardId: String) {
        val i = indexOf(cardId).takeIf { it >= 0 } ?: return
        editCards("merge cards") { ops.mergeWithNext(it, i) }
        message("Merged with the next card", undoable = true)
    }

    fun mergeWithPrevious(cardId: String) {
        val i = indexOf(cardId).takeIf { it > 0 } ?: return
        editCards("merge cards") { ops.mergeWithNext(it, i - 1) }
        message("Merged with the previous card", undoable = true)
    }

    fun moveLastLineToNext(cardId: String) {
        val i = indexOf(cardId).takeIf { it >= 0 } ?: return
        editCards("move line") { ops.moveLastLineToNext(it, i) }
    }

    fun moveFirstLineToPrevious(cardId: String) {
        val i = indexOf(cardId).takeIf { it >= 0 } ?: return
        editCards("move line") { ops.moveFirstLineToPrevious(it, i) }
    }

    /** Adds an empty card after [afterCardId] (or at the end) and returns its id. */
    fun addCardAfter(afterCardId: String?): String? {
        val p = current() ?: return null
        val i = afterCardId?.let { indexOf(it) } ?: (p.cards.size - 1)
        val newCards = ops.insertBlankAfter(p.cards, i)
        editCards("add card") { newCards }
        return newCards.getOrNull(i + 1)?.id
    }

    fun deleteCard(cardId: String) {
        val i = indexOf(cardId).takeIf { it >= 0 } ?: return
        editCards("delete card") { ops.delete(it, i) }
        message("Card deleted", undoable = true)
    }

    fun duplicateCard(cardId: String) {
        val i = indexOf(cardId).takeIf { it >= 0 } ?: return
        editCards("duplicate card") { ops.duplicate(it, i) }
        message("Card duplicated", undoable = true)
    }

    fun moveCard(cardId: String, delta: Int) {
        val i = indexOf(cardId).takeIf { it >= 0 } ?: return
        editCards("reorder cards") { ops.move(it, i, i + delta) }
    }

    // ---- Style ----

    fun updateGlobalStyle(transform: (CardStyle) -> CardStyle) = edit { it.copy(globalStyle = transform(it.globalStyle)) }

    fun setCustomStyle(cardId: String, custom: Boolean) = edit { p ->
        p.copy(cards = p.cards.map { c ->
            if (c.id != cardId) c else c.copy(styleOverride = if (custom) (c.styleOverride ?: p.globalStyle) else null)
        })
    }

    fun updateCardStyle(cardId: String, transform: (CardStyle) -> CardStyle) = edit { p ->
        p.copy(cards = p.cards.map { c -> if (c.id != cardId) c else c.copy(styleOverride = transform(c.styleOverride ?: p.globalStyle)) })
    }

    fun resetCardStyle(cardId: String) {
        edit("reset card style") { p -> p.copy(cards = p.cards.map { c -> if (c.id == cardId) c.copy(styleOverride = null) else c }) }
        message("This card now uses the project style", undoable = true)
    }

    fun applyCardStyleToAll(cardId: String) {
        val card = current()?.cards?.firstOrNull { it.id == cardId } ?: return
        val style = card.styleOverride ?: return
        edit("apply style to all cards") { p -> p.copy(globalStyle = style, cards = p.cards.map { it.copy(styleOverride = null) }) }
        message("Applied to all cards; custom styles were cleared", undoable = true)
    }

    fun setAspectRatio(aspect: AspectRatio) = edit { it.copy(aspectRatio = aspect) }
    fun setBackground(background: Background) = edit { it.copy(background = background) }
    fun updateImageBackground(transform: (Background.Image) -> Background.Image) = edit { p ->
        val bg = p.background as? Background.Image ?: return@edit p
        p.copy(background = transform(bg))
    }
    fun updateGuides(transform: (GuideSettings) -> GuideSettings) = edit { it.copy(guides = transform(it.guides)) }

    /** Fits the text area of the project style inside the current safe-area guides. */
    fun fitTextAreaToGuides() = updateGlobalStyle { s ->
        val g = current()?.guides ?: return@updateGlobalStyle s
        s.copy(
            marginLeft = maxOf(s.marginLeft, g.left + 0.02f),
            marginRight = maxOf(s.marginRight, g.right + 0.02f),
            marginTop = maxOf(s.marginTop, g.top + 0.02f),
            marginBottom = maxOf(s.marginBottom, g.bottom + 0.02f),
        )
    }

    fun importBackground(uri: Uri) {
        viewModelScope.launch {
            container.images.import(uri)
                .onSuccess { name ->
                    edit("change background") { p ->
                        val old = p.background as? Background.Image
                        p.copy(background = Background.Image(fileName = name, fallbackColor = old?.fallbackColor ?: 0xFF1B1B1F))
                    }
                    message("Background image set. Drag the preview to reposition it.")
                }
                .onFailure { message(it.message ?: "The image couldn't be imported.") }
        }
    }

    // ---- Band template, watermark ----

    /** Applies the square band look (and 1 line per card, the usual lyric-video rhythm). */
    fun applyBandPreset() {
        edit("apply band look") { p ->
            p.copy(
                globalStyle = CardStyle.BAND_PRESET.copy(fontFamily = p.globalStyle.fontFamily),
                aspectRatio = AspectRatio.SQUARE_1_1,
                splitSettings = p.splitSettings.copy(mode = SplitMode.LINES, linesPerCard = 1),
                video = p.video.copy(layout = VideoLayout.SQUARE_IN_VERTICAL),
            )
        }
        message("Band look applied: square cards, 1 line per card. Regenerate cards on the Song tab to use 1 line per card.", undoable = true)
    }

    fun setBandTag(value: String) = edit { it.copy(bandTag = value.take(40)) }
    fun setWatermark(value: String) = edit { it.copy(watermark = value.take(40)) }

    // ---- Card from selection ----

    /**
     * Makes a card from a selected span of the lyrics and inserts it where that text falls in
     * the sequence. Returns the new card's id.
     */
    fun addCardFromSelection(selected: String, selectionStart: Int): String? {
        val p = current() ?: return null
        val lines = app.versecards.lyrics.LyricsParser.normalizeLineEndings(selected).split('\n')
            .map(app.versecards.lyrics.LyricsParser::cleanLine).filter { it.isNotEmpty() }
        if (lines.isEmpty()) {
            message("Select some lyrics first.")
            return null
        }
        val index = SelectionPlacement.insertIndex(p.lyrics, selectionStart, p.cards)
        val card = Card(id = java.util.UUID.randomUUID().toString(), lines = lines)
        editCards("add card from selection") { cards -> cards.toMutableList().apply { add(index.coerceIn(0, size), card) } }
        message("Added as card ${index + 1}", undoable = true)
        return card.id
    }

    // ---- Video ----

    val videoStatus = container.videoExportManager.status

    fun updateVideo(transform: (VideoSettings) -> VideoSettings) = edit { it.copy(video = transform(it.video)) }

    fun syncTimings() {
        alignmentDeclined.value = false
        syncManager.sync(projectId, SyncMode.AUTO)
    }

    fun confirmAlignment() {
        if (syncManager.status.value[projectId] !is SyncState.AwaitingConsent) return
        alignmentDeclined.value = false
        syncManager.sync(projectId, SyncMode.ALIGN_NOW)
    }

    fun declineAlignment() {
        syncManager.reset(projectId)
        alignmentDeclined.value = true
    }

    fun cancelSync() {
        alignmentDeclined.value = false
        syncManager.cancel(projectId)
    }

    private fun validSyncedLyrics(project: Project): SyncedLyrics? = project.syncedLyrics?.takeIf {
        it.lyricsSignature == LyricsSignature.of(project.lyrics) &&
            (it.source != TimingSource.ALIGNMENT || it.audioFileName == project.video.audioFileName)
    }

    private fun mapLrc(project: Project, document: LrcDocument, leadMs: Long): Map<String, Long> {
        val alignment = CardTimingMapper.alignLines(project.lyrics, document.lyricLines)
        return CardTimingMapper.map(project, alignment.lineTimes, leadMs).timings
    }

    fun setSyncLead(ms: Long) = edit("change lead time") { p ->
        val lead = ms.coerceIn(0L, 500L)
        if (lead == p.video.syncLeadMs) return@edit p
        val cached = validSyncedLyrics(p)
        val timings = cached?.let { mapLrc(p, LrcDocument.parse(it.lrc), lead) }
        p.copy(video = p.video.copy(
            syncLeadMs = lead,
            cardTimings = timings ?: p.video.cardTimings,
            timingSource = cached?.source ?: p.video.timingSource,
        ))
    }

    fun setBeatSnap(mode: BeatSnapMode) {
        updateVideo { it.copy(beatSnap = mode) }
        val video = current()?.video ?: return
        requestBeatAnalysis(video)
    }

    fun setBeatSnapWindow(ms: Int) = updateVideo { it.copy(beatSnapWindowMs = ms.coerceIn(50, 400)) }

    private fun requestBeatAnalysis(video: VideoSettings, replacingAudio: Boolean = false) {
        val audioName = video.audioFileName ?: return
        if (video.beatSnap == BeatSnapMode.OFF || video.beatGrid?.audioFileName == audioName) return
        val analysis = container.beatAnalysisManager
        if (analysis.status.value[projectId] !is BeatAnalysisState.Analyzing) {
            analysis.analyze(projectId)
            return
        }
        // A replacement song may arrive while the manager is still analyzing the previous one.
        viewModelScope.launch {
            analysis.status.first { it[projectId] !is BeatAnalysisState.Analyzing }
            yield()
            val latest = current()?.video ?: return@launch
            if (latest.audioFileName == audioName && latest.beatSnap != BeatSnapMode.OFF &&
                latest.beatGrid?.audioFileName != audioName &&
                (analysis.status.value[projectId] == BeatAnalysisState.Idle || replacingAudio)
            ) {
                analysis.analyze(projectId)
            }
        }
    }

    fun importAudio(uri: Uri) {
        viewModelScope.launch {
            container.audio.import(uri)
                .onSuccess { a ->
                    cancelSync()
                    edit("change song") { p ->
                        p.copy(video = p.video.copy(
                            audioFileName = a.fileName,
                            audioDisplayName = a.displayName,
                            audioDurationMs = a.durationMs,
                            cardTimings = emptyMap(),
                            timingSource = TimingSource.NONE,
                            unsnappedCardIds = emptySet(),
                            beatGrid = null,
                            startMs = 0L,
                            endMs = minOf(a.durationMs, DEFAULT_EXCERPT_MS),
                        ))
                    }
                    current()?.video?.let { requestBeatAnalysis(it, replacingAudio = true) }
                    message("Song added: ${a.displayName}")
                }
                .onFailure { message(it.message ?: "The audio couldn't be imported.") }
        }
    }

    fun removeAudio() {
        cancelSync()
        edit("remove song") { p ->
            p.copy(video = p.video.copy(
                audioFileName = null,
                audioDisplayName = null,
                audioDurationMs = 0L,
                startMs = 0L,
                endMs = null,
                cardTimings = emptyMap(),
                timingSource = TimingSource.NONE,
                unsnappedCardIds = emptySet(),
                beatGrid = null,
            ))
        }
    }

    fun audioFile(): java.io.File? = current()?.video?.audioFileName?.let { container.audio.fileFor(it) }?.takeIf { it.isFile }

    fun setCardTime(cardId: String, songMs: Long) {
        cancelSync()
        updateVideo { v ->
            v.copy(
                cardTimings = v.cardTimings + (cardId to songMs.coerceAtLeast(0L)),
                timingSource = TimingSource.MANUAL,
                unsnappedCardIds = v.unsnappedCardIds - cardId,
            )
        }
    }

    fun clearCardTime(cardId: String) = updateVideo { v -> v.copy(cardTimings = v.cardTimings - cardId) }

    fun nudgeCardTime(cardId: String, deltaMs: Long) {
        val p = current() ?: return
        val i = p.cards.indexOfFirst { it.id == cardId }.takeIf { it >= 0 } ?: return
        val time = VideoTimeline.effectiveCardTimes(p.cards, p.video)[i]
        updateVideo { v ->
            v.copy(
                cardTimings = v.cardTimings + (cardId to (time + deltaMs).coerceAtLeast(0L)),
                unsnappedCardIds = v.unsnappedCardIds + cardId,
            )
        }
    }

    fun clearAllTimings() {
        cancelSync()
        edit("clear timings") { p ->
            p.copy(video = p.video.copy(
                cardTimings = emptyMap(), timingSource = TimingSource.NONE, unsnappedCardIds = emptySet(),
            ))
        }
    }

    fun spaceEvenly() {
        val p = current() ?: return
        val v = p.video
        val end = v.endMs ?: (if (v.audioDurationMs > 0) v.audioDurationMs else v.startMs + p.cards.size * v.defaultCardMs)
        edit("space cards evenly") { it.copy(video = it.video.copy(cardTimings = VideoTimeline.spaceEvenly(it.cards, v.startMs, end))) }
        message("Cards spaced evenly between ${VideoTimeline.formatTime(v.startMs)} and ${VideoTimeline.formatTime(end)}", undoable = true)
    }

    fun importLrc(uri: Uri) {
        viewModelScope.launch {
            val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { container.appContext.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
            }
            val p = current() ?: return@launch
            if (text == null) { message("That file couldn't be read."); return@launch }
            val lrc = capImportedLrc(text)
            val document = LrcDocument.parse(lrc)
            if (document.lyricLines.isEmpty()) { message("No timed lines found. LRC lines look like [01:23.45] lyrics."); return@launch }
            val matched = mapLrc(p, document, p.video.syncLeadMs)
            if (matched.isEmpty()) { message("None of the LRC lines matched your cards."); return@launch }
            cancelSync()
            edit("import timings") { current ->
                current.copy(
                    video = current.video.copy(
                        cardTimings = current.video.cardTimings + matched,
                        timingSource = TimingSource.LRC_FILE,
                        unsnappedCardIds = current.video.unsnappedCardIds - matched.keys,
                    ),
                    syncedLyrics = SyncedLyrics(lrc, TimingSource.LRC_FILE, LyricsSignature.of(p.lyrics), createdAt = System.currentTimeMillis()),
                )
            }
            message("Timed ${matched.size} of ${p.cards.size} cards from the LRC file", undoable = true)
        }
    }

    fun renderVideo() { current()?.let { container.videoExportManager.render(it) } }
    fun cancelVideo() = container.videoExportManager.cancel()
    fun dismissVideoStatus() = container.videoExportManager.dismiss()
    fun markVideoShareShown() = container.videoExportManager.markShareSheetShown()

    // ---- Export ----

    fun exportToFolder(treeUri: Uri) { current()?.let { container.exportManager.exportToFolder(it, treeUri) } }
    fun exportToZip(uri: Uri, name: String) { current()?.let { container.exportManager.exportToZip(it, uri, name) } }
    fun exportForShare(asZip: Boolean) { current()?.let { container.exportManager.exportForShare(it, asZip) } }
    fun cancelExport() = container.exportManager.cancel()
    fun markShareSheetShown() = container.exportManager.markShareSheetShown()
    fun dismissExportStatus() = container.exportManager.dismiss()

    companion object {
        /** Default song excerpt length when audio is added (short-video length). */
        const val DEFAULT_EXCERPT_MS = 30_000L
    }

    override fun onCleared() {
        session.value?.flush()
    }
}
