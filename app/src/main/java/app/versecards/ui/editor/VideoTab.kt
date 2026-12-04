package app.versecards.ui.editor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.versecards.beat.BeatAnalysisState
import app.versecards.model.*
import app.versecards.render.CardAnalyzer
import app.versecards.sync.SyncState
import app.versecards.sync.SyncStep
import app.versecards.sync.SyncWarning
import app.versecards.sync.UnavailableReason
import app.versecards.ui.ProjectViewModel
import app.versecards.ui.components.*
import app.versecards.ui.playback.LocalEditorPlayback
import app.versecards.video.VideoStatus
import app.versecards.video.VideoTimeline
import kotlin.math.roundToInt

private const val VIDEO_SECTIONS = 5

@Composable
fun VideoTab(project: Project, vm: ProjectViewModel, onPlayer: (Boolean) -> Unit) {
    val v = project.video
    val audio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::importAudio) }
    val lrc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::importLrc) }
    val times = remember(project.cards, v) { VideoTimeline.effectiveCardTimes(project.cards, v) }
    val snapped = remember(project.cards, v) { VideoTimeline.isSnapped(project.cards, v) }
    val conflicts = remember(project.cards, v) { VideoTimeline.resolveCardTimes(project.cards, v).second }
    val status by vm.videoStatus.collectAsStateWithLifecycle()
    val syncState by vm.syncState.collectAsStateWithLifecycle()
    val beatState by vm.beatState.collectAsStateWithLifecycle()
    val syncBusy = syncState is SyncState.Fetching || syncState is SyncState.Aligning
    val playback = LocalEditorPlayback.current
    val activeIndex = if (playback?.hasPosition?.value == true) playback.activeCardIndex.value else -1
    val listState = rememberLazyListState()
    val context = LocalContext.current
    val done = (status as? VideoStatus.Done)?.takeIf { it.projectId == project.id }
    val run = status as? VideoStatus.Running
    val failed = (status as? VideoStatus.Failed)?.takeIf { it.projectId == project.id }
    var exportWarning by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmReplaceTimings by rememberSaveable { mutableStateOf(false) }
    val hasCards = project.cards.isNotEmpty()
    fun requestSync() {
        if (v.timingSource == TimingSource.MANUAL && v.cardTimings.isNotEmpty()) confirmReplaceTimings = true
        else vm.syncTimings()
    }

    fun requestRender() {
        val canvas = if (v.layout == VideoLayout.SQUARE_IN_VERTICAL) project.copy(aspectRatio = AspectRatio.SQUARE_1_1) else project
        val visibleCards = VideoTimeline.build(project.cards, v).segments
            .filter { it.containsVideoFrame(v.fps) }
            .mapNotNull { project.cards.getOrNull(it.cardIndex) }
        val hiddenCount = project.cards.size - visibleCards.size
        val warnings = buildList {
            if (hiddenCount == 1) add("The selected excerpt leaves out 1 lyric card.")
            if (hiddenCount > 1) add("The selected excerpt leaves out $hiddenCount lyric cards.")
            if (visibleCards.any { CardAnalyzer.analyze(canvas, it).overflow }) add("Some lyrics exceed the video frame and may be cut off.")
        }
        if (warnings.isEmpty()) vm.renderVideo() else exportWarning = warnings.joinToString("\n\n")
    }
    LaunchedEffect(done) {
        if (done != null && !done.shareSheetShown) {
            vm.markVideoShareShown()
            share(context, listOf(done.shareUri), "video/mp4")
        }
    }
    LaunchedEffect(activeIndex, playback) {
        if (activeIndex in project.cards.indices && playback?.isPlaying?.value == true) {
            val itemIndex = VIDEO_SECTIONS + activeIndex
            val layout = listState.layoutInfo
            val visible = layout.visibleItemsInfo.any {
                it.index == itemIndex && it.offset >= layout.viewportStartOffset &&
                    it.offset + it.size <= layout.viewportEndOffset
            }
            if (!visible) listState.animateScrollToItem(itemIndex)
        }
    }
    if (confirmReplaceTimings) {
        ConfirmDialog(
            "Replace your tapped timings?", "You can undo this.", "Replace timings",
            onConfirm = { confirmReplaceTimings = false; vm.syncTimings() },
            onDismiss = { confirmReplaceTimings = false },
        )
    }
    (syncState as? SyncState.AwaitingConsent)?.let { consent ->
        val size = "%.2f MB".format(consent.audioBytes / 1_000_000.0)
        ConfirmDialog(
            "Align with the song?",
            "Upload ${consent.audioName} ($size) and the lyrics to ${consent.host} for alignment? The server deletes them when it's done.",
            "Upload", onConfirm = vm::confirmAlignment, onDismiss = vm::declineAlignment, dismissLabel = "Not now",
        )
    }
    exportWarning?.let { warning ->
        ConfirmDialog("Review video export", warning, "Create anyway",
            onConfirm = { exportWarning = null; vm.renderVideo() }, onDismiss = { exportWarning = null })
    }
    LazyColumn(
        modifier = Modifier.testTag("video-timing-list"),
        state = listState,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "audio") {
            SectionHeader("Audio")
            OutlinedButton(onClick = { audio.launch(arrayOf("audio/*")) }) { Text(if (v.audioFileName == null) "Choose song" else "Replace song") }
            if (v.audioFileName != null && v.audioDurationMs > 0) {
                Text("${v.audioDisplayName} · ${VideoTimeline.formatTime(v.audioDurationMs)}")
                TextButton(onClick = vm::removeAudio) { Text("Remove song") }
                val end = (v.endMs ?: v.audioDurationMs).coerceIn(1, v.audioDurationMs)
                val start = v.startMs.coerceIn(0, end - 1)
                SectionHeader("Excerpt")
                Text("${VideoTimeline.formatTime(start)} – ${VideoTimeline.formatTime(end)}")
                RangeSlider(value = start.toFloat()..end.toFloat(), valueRange = 0f..v.audioDurationMs.toFloat(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    onValueChange = { range ->
                        val until = range.endInclusive.toLong().coerceIn(1, v.audioDurationMs)
                        vm.updateVideo { it.copy(startMs = range.start.toLong().coerceIn(0, until - 1), endMs = until) }
                    })
            } else Text("Without a song, the video is silent.")
        }
        item(key = "layout") {
            SectionHeader("Video layout")
            SegmentedRow(VideoLayout.entries, v.layout, { if (it == VideoLayout.FULL_FRAME) "Full frame" else "Square in vertical" }, { layout -> vm.updateVideo { it.copy(layout = layout) } })
            SegmentedRow(VideoTransition.entries, v.transition, { if (it == VideoTransition.CUT) "Cut" else "Crossfade" }, { transition -> vm.updateVideo { it.copy(transition = transition) } })
            SwitchRow("Slow background zoom", v.slowZoom, { zoom -> vm.updateVideo { it.copy(slowZoom = zoom) } })
        }
        item(key = "timing") {
            SectionHeader("Timing")
            OutlinedButton(onClick = ::requestSync, enabled = hasCards && !syncBusy) { Text("Sync automatically") }
            SyncFeedback(syncState, onRetry = ::requestSync, onCancel = vm::cancelSync)
            SyncLead(v.syncLeadMs, enabled = !syncBusy, onChange = vm::setSyncLead)
            OutlinedButton(onClick = dropUnlessResumed { onPlayer(true) }, enabled = hasCards && v.audioFileName != null && !syncBusy) { Text("Tap to sync") }
            Row {
                TextButton(onClick = vm::spaceEvenly, enabled = hasCards && !syncBusy) { Text("Space evenly") }
                TextButton(onClick = { lrc.launch(arrayOf("*/*")) }, enabled = hasCards && !syncBusy) { Text("Import .lrc") }
                TextButton(onClick = vm::clearAllTimings, enabled = v.cardTimings.isNotEmpty()) { Text("Clear timings") }
            }
        }
        item(key = "beat") {
            BeatControls(v, beatState, onModeChange = vm::setBeatSnap, onWindowChange = vm::setBeatSnapWindow)
        }
        item(key = "export") {
            if (conflicts.isNotEmpty()) NoticeCard("Check the highlighted timings. These cards start too close together or out of order.")
            OutlinedButton(onClick = dropUnlessResumed { onPlayer(false) }, enabled = hasCards) { Text("Play preview") }
            Button(onClick = ::requestRender, enabled = hasCards && run == null) { Text(if (failed == null) "Create video" else "Retry video export") }
            if (run != null) {
                Text(run.phase)
                LinearProgressIndicator(progress = { run.progress }, modifier = Modifier.fillMaxWidth())
                if (run.projectId == project.id) TextButton(onClick = vm::cancelVideo) { Text("Cancel") }
            }
            if (failed != null) NoticeCard(failed.message, isError = true)
            if ((status as? VideoStatus.Cancelled)?.projectId == project.id) Text("Video export cancelled.")
            if (done != null) {
                Text(if (done.galleryUri != null) "Saved to gallery (Movies/VerseCards)" else "Gallery save failed. You can still share the video.")
                TextButton(onClick = { share(context, listOf(done.shareUri), "video/mp4") }) { Text("Share again") }
            }
        }
        itemsIndexed(project.cards, key = { _, card -> "card-${card.id}" }) { i, card ->
            val time = VideoTimeline.formatTime(times[i])
            val active = i == activeIndex
            val colors = MaterialTheme.colorScheme
            Surface(
                modifier = Modifier.fillMaxWidth().semantics { if (active) stateDescription = "Active card" },
                color = if (active) colors.primaryContainer else colors.surface,
                contentColor = if (active) colors.onPrimaryContainer else colors.onSurface,
                shape = MaterialTheme.shapes.medium,
            ) {
                Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                    Text("${i + 1}. ${card.text}")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = { playback?.seekTo(times[i]) },
                            enabled = playback != null,
                            modifier = Modifier.semantics {
                                contentDescription = "Seek to $time" + if (snapped[i]) ", snapped to the beat" else ""
                            },
                        ) {
                            Text(time + if (snapped[i]) " ♪" else "", color = if (i in conflicts) colors.error else LocalContentColor.current)
                        }
                        TextButton(
                            onClick = { vm.nudgeCardTime(card.id, -100) },
                            enabled = !syncBusy,
                            modifier = Modifier.semantics { contentDescription = "Move card ${i + 1} 0.1 seconds earlier" },
                        ) { Text("−0.1 s") }
                        TextButton(
                            onClick = { vm.nudgeCardTime(card.id, 100) },
                            enabled = !syncBusy,
                            modifier = Modifier.semantics { contentDescription = "Move card ${i + 1} 0.1 seconds later" },
                        ) { Text("+0.1 s") }
                    }
                }
            }
        }
    }
}

@Composable
private fun SyncFeedback(state: SyncState, onRetry: () -> Unit, onCancel: () -> Unit) {
    when (state) {
        SyncState.Idle, is SyncState.AwaitingConsent -> Unit
        is SyncState.Fetching -> {
            Text(when (state.step) {
                SyncStep.CHECKING_CACHE -> "Checking saved timings…"
                SyncStep.SEARCHING_LRCLIB -> "Searching LRCLIB…"
                SyncStep.UPLOADING -> "Uploading song…"
            })
        }
        is SyncState.Aligning -> {
            val elapsed = VideoTimeline.formatTime(state.elapsedMs).substringBefore('.')
            Text("Aligning with the song… $elapsed")
            val progress = state.progress
            if (progress == null) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = onCancel) { Text("Cancel") }
        }
        is SyncState.Synced -> {
            Text(when (state.source) {
                TimingSource.LRCLIB -> "Synced from LRCLIB"
                TimingSource.ALIGNMENT -> "Synced by alignment"
                TimingSource.LRC_FILE -> "Synced from LRC file"
                TimingSource.NONE, TimingSource.MANUAL -> "Timings synced"
            }, style = MaterialTheme.typography.titleSmall)
            Text("${state.timedCards} of ${state.totalCards} cards")
            state.warnings.forEach { Text(it.videoMessage(), style = MaterialTheme.typography.bodySmall) }
        }
        is SyncState.Unavailable -> {
            Text("Couldn't sync: ${state.reason.videoMessage()}", color = MaterialTheme.colorScheme.error)
            TextButton(onClick = onRetry) { Text("Retry") }
        }
    }
}

@Composable
private fun SyncLead(leadMs: Long, enabled: Boolean, onChange: (Long) -> Unit) {
    val sliderState = remember(leadMs, enabled) {
        SliderState(steps = 9, trackRange = 0f..500f).apply { value = leadMs.coerceIn(0, 500).toFloat() }
    }
    Text("Show cards early", style = MaterialTheme.typography.titleSmall)
    Text("%.2f s early".format(sliderState.value / 1000f))
    Slider(
        state = sliderState,
        onValueChange = { sliderState.value = it },
        onValueChangeFinished = { onChange(sliderState.value.roundToInt().toLong()) },
        enabled = enabled,
        modifier = Modifier.semantics { contentDescription = "Show cards early" },
    )
}

@Composable
private fun BeatControls(
    video: VideoSettings,
    state: BeatAnalysisState,
    onModeChange: (BeatSnapMode) -> Unit,
    onWindowChange: (Int) -> Unit,
) {
    val modes = BeatSnapMode.entries
    val hasAudio = video.audioFileName != null
    SectionHeader("Cut on the beat")
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        modes.forEachIndexed { index, mode ->
            SegmentedButton(
                selected = mode == video.beatSnap,
                onClick = { onModeChange(mode) },
                shape = SegmentedButtonDefaults.itemShape(index, modes.size),
                enabled = hasAudio,
            ) { Text(when (mode) {
                BeatSnapMode.OFF -> "Off"
                BeatSnapMode.BEAT -> "Beat"
                BeatSnapMode.BAR -> "Bar"
            }) }
        }
    }
    if (!hasAudio) Text("Choose a song first")
    if (video.beatSnap == BeatSnapMode.OFF) return
    Text("Snap window · ${video.beatSnapWindowMs} ms")
    val sliderState = remember { SliderState(trackRange = 50f..400f) }
    sliderState.value = video.beatSnapWindowMs.coerceIn(50, 400).toFloat()
    Slider(
        state = sliderState,
        onValueChange = { onWindowChange(it.roundToInt()) },
        enabled = hasAudio,
        modifier = Modifier.semantics { contentDescription = "Snap window" },
    )
    if (!hasAudio) return
    val grid = video.beatGrid?.takeIf { it.audioFileName == video.audioFileName }
    when {
        grid != null -> {
            Text("≈ ${grid.bpm.roundToInt()} BPM")
            if (grid.confidence < 0.3f) Text("The beat is unclear in this song, so snapping may feel random.")
        }
        state is BeatAnalysisState.Analyzing -> {
            Text("Finding the beat… ${(state.progress * 100).roundToInt()} %")
            LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
        }
        state is BeatAnalysisState.Failed -> {
            Text("Couldn't find the beat. ${state.message}", color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { onModeChange(video.beatSnap) }) { Text("Retry beat analysis") }
        }
    }
}

private fun UnavailableReason.videoMessage(): String = when (this) {
    UnavailableReason.NO_LYRICS -> "Add the lyrics on the Song tab, then retry."
    UnavailableReason.NO_CARDS -> "Generate lyric cards on the Song tab, then retry."
    UnavailableReason.NO_TITLE_ARTIST -> "Add the song title and artist on the Song tab, or choose a song to align."
    UnavailableReason.INSTRUMENTAL -> "This track is marked as instrumental. Check the song details or tap to sync."
    UnavailableReason.NOT_FOUND -> "Check the song title and artist, choose a song to align, or import an LRC file."
    UnavailableReason.LYRICS_MISMATCH -> "Check that the lyrics and audio are from the same version of the song, then retry."
    UnavailableReason.NO_AUDIO -> "Choose a song to align."
    UnavailableReason.ALIGNMENT_DISABLED -> "Alignment is unavailable in this build. Import an LRC file or tap to sync."
    UnavailableReason.ALIGNMENT_DECLINED -> "Upload declined. Retry to align the song, or tap to sync."
    UnavailableReason.OFFLINE -> "Check your internet connection, then retry. You can also import an LRC file."
    UnavailableReason.SERVER_BUSY -> "Wait a moment, then retry."
    UnavailableReason.FAILED -> "Retry, import an LRC file, or tap to sync."
    UnavailableReason.LYRICS_CHANGED_DURING_SYNC -> "The lyrics or cards changed during sync. Retry with the current cards."
}

private fun SyncWarning.videoMessage(): String = when (this) {
    SyncWarning.DURATION_MISMATCH -> "The song length differs from the LRCLIB version. Check the timings against your audio."
    SyncWarning.LOW_COVERAGE -> "Some lyric lines could not be matched. Check the card timings."
    SyncWarning.OUT_OF_ORDER -> "Some cards are timed out of order. Check the highlighted timings."
    SyncWarning.LRC_PAST_AUDIO_END -> "Some lyric timestamps are beyond the end of the audio. Check that you chose the right version."
}
