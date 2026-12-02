package app.versecards.ui.editor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.versecards.model.*
import app.versecards.render.CardAnalyzer
import app.versecards.ui.ProjectViewModel
import app.versecards.ui.components.*
import app.versecards.video.VideoStatus
import app.versecards.video.VideoTimeline

@Composable
fun VideoTab(project: Project, vm: ProjectViewModel, onPlayer: (Boolean) -> Unit) {
    val v = project.video
    val audio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::importAudio) }
    val lrc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::importLrc) }
    val (times, conflicts) = remember(project.cards, v) { VideoTimeline.resolveCardTimes(project.cards, v) }
    val status by vm.videoStatus.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val done = (status as? VideoStatus.Done)?.takeIf { it.projectId == project.id }
    val run = status as? VideoStatus.Running
    val failed = (status as? VideoStatus.Failed)?.takeIf { it.projectId == project.id }
    var exportWarning by rememberSaveable { mutableStateOf<String?>(null) }
    val hasCards = project.cards.isNotEmpty()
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
    exportWarning?.let { warning ->
        ConfirmDialog("Review video export", warning, "Create anyway",
            onConfirm = { exportWarning = null; vm.renderVideo() }, onDismiss = { exportWarning = null })
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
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
            SectionHeader("Video layout")
            SegmentedRow(VideoLayout.entries, v.layout, { if (it == VideoLayout.FULL_FRAME) "Full frame" else "Square in vertical" }, { layout -> vm.updateVideo { it.copy(layout = layout) } })
            SegmentedRow(VideoTransition.entries, v.transition, { if (it == VideoTransition.CUT) "Cut" else "Crossfade" }, { transition -> vm.updateVideo { it.copy(transition = transition) } })
            SwitchRow("Slow background zoom", v.slowZoom, { zoom -> vm.updateVideo { it.copy(slowZoom = zoom) } })
            SectionHeader("Timing")
            OutlinedButton(onClick = dropUnlessResumed { onPlayer(true) }, enabled = hasCards && v.audioFileName != null) { Text("Tap to sync") }
            Row {
                TextButton(onClick = vm::spaceEvenly, enabled = hasCards) { Text("Space evenly") }
                TextButton(onClick = { lrc.launch(arrayOf("*/*")) }, enabled = hasCards) { Text("Import .lrc") }
                TextButton(onClick = vm::clearAllTimings, enabled = v.cardTimings.isNotEmpty()) { Text("Clear timings") }
            }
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
        itemsIndexed(project.cards, key = { _, card -> card.id }) { i, card ->
            Text("${i + 1}. ${card.text}")
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(VideoTimeline.formatTime(times[i]), color = if (i in conflicts) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                TextButton(onClick = { vm.nudgeCardTime(card.id, -100) }) { Text("−0.1 s") }
                TextButton(onClick = { vm.nudgeCardTime(card.id, 100) }) { Text("+0.1 s") }
            }
        }
    }
}
