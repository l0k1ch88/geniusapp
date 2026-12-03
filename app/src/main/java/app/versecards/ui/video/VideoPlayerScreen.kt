package app.versecards.ui.video

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import androidx.core.graphics.withScale
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.versecards.model.AspectRatio
import app.versecards.model.VideoLayout
import app.versecards.ui.ProjectViewModel
import app.versecards.ui.components.*
import app.versecards.ui.playback.rememberPlaybackController
import app.versecards.video.VideoFrameComposer
import app.versecards.video.VideoTimeline

@Composable
fun VideoPlayerScreen(vm: ProjectViewModel, sync: Boolean, onBack: () -> Unit) {
    val loaded by vm.project.collectAsStateWithLifecycle()
    val p = loaded ?: return
    val v = p.video
    val timeline = remember(p.cards, v) { VideoTimeline.build(p.cards, v) }
    val start = timeline.songStartMs
    val end = start + timeline.durationMs
    var index by rememberSaveable { mutableIntStateOf(0) }
    val originalTimes = rememberSaveable { android.os.Bundle() }
    val file = remember(vm, v.audioFileName) { vm.audioFile() }
    val controller = rememberPlaybackController(file, start..end)
    val pos by controller.positionMs
    val playing by controller.isPlaying
    val audioPlaying by controller.isAudioPlaying
    val error by controller.error
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        controller.pause()
        vm.flush()
    }
    val bg by rememberBackgroundState(p.background)
    val unavailable = v.audioFileName != null && file == null
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { controller.pause(); onBack() }) { Text("Back") }
            Text(if (sync) "Tap to sync" else "Video preview", style = MaterialTheme.typography.titleLarge)
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (sync) {
                val card = p.cards.getOrNull(index)
                if (card == null) Text("All cards timed") else CardCanvas(if (v.layout == VideoLayout.SQUARE_IN_VERTICAL) p.copy(aspectRatio = AspectRatio.SQUARE_1_1) else p, card, bg.bitmap)
            } else {
                val composer = remember(p, timeline, bg) { VideoFrameComposer(p, timeline, bg.bitmap) }
                DisposableEffect(composer) { onDispose { composer.release() } }
                Canvas(Modifier.aspectRatio(composer.width.toFloat() / composer.height)) {
                    drawIntoCanvas {
                        it.nativeCanvas.withScale(size.width / composer.width, size.height / composer.height) {
                            clipRect(0f, 0f, composer.width.toFloat(), composer.height.toFloat())
                            composer.drawFrame(this, (pos - start).coerceIn(0, (timeline.durationMs - 1).coerceAtLeast(0)))
                        }
                    }
                }
            }
        }
        Text("${VideoTimeline.formatTime(pos)} / ${VideoTimeline.formatTime(end)}")
        if (unavailable || error != null) Text(error ?: "Song file missing. Choose it again in the Video tab.")
        Row {
            TextButton(onClick = { controller.seekTo(pos - 5000) }) { Text("Back 5 s") }
            Button(enabled = !unavailable && error == null && end > start, onClick = controller::toggle) {
                Text(if (playing) "Pause" else "Play")
            }
            TextButton(onClick = {
                controller.pause()
                controller.seekTo(start)
                index = 0
                originalTimes.clear()
            }) { Text("Restart") }
        }
        if (sync) {
            val card = p.cards.getOrNull(index)
            Button(modifier = Modifier.fillMaxWidth(), enabled = card != null && playing && audioPlaying, onClick = {
                val tapTime = controller.currentPositionNow()
                if (card != null && controller.isAudioPlaying.value && tapTime < end) {
                    originalTimes.putLong(card.id, v.cardTimings[card.id] ?: -1)
                    vm.setCardTime(card.id, tapTime)
                    index++
                    if (index == p.cards.size) controller.pause()
                }
            }) { Text("Tap when this line starts") }
            TextButton(enabled = index > 0, onClick = {
                index--
                val id = p.cards[index].id
                val old = originalTimes.getLong(id, -1)
                if (old < 0) vm.clearCardTime(id) else vm.setCardTime(id, old)
                originalTimes.remove(id)
            }) { Text("Undo last tap") }
        }
    }
}
