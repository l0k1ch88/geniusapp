package app.versecards.ui.video

import android.net.Uri
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import app.versecards.model.AspectRatio
import app.versecards.model.VideoLayout
import app.versecards.ui.ProjectViewModel
import app.versecards.ui.components.*
import app.versecards.video.VideoFrameComposer
import app.versecards.video.VideoTimeline

@Composable
fun VideoPlayerScreen(vm: ProjectViewModel, sync: Boolean, onBack: () -> Unit) {
    val loaded by vm.project.collectAsStateWithLifecycle()
    val p = loaded ?: return
    val context = LocalContext.current
    val v = p.video
    val timeline = remember(p.cards, v) { VideoTimeline.build(p.cards, v) }
    val start = timeline.songStartMs
    val end = start + timeline.durationMs
    var pos by rememberSaveable { mutableLongStateOf(start) }
    var index by rememberSaveable { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    var silentOriginMs by remember { mutableLongStateOf(0L) }
    var audioPlaying by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val originalTimes = rememberSaveable { android.os.Bundle() }
    val file = remember(v.audioFileName) { vm.audioFile() }
    val player = remember(file) {
        file?.let {
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(Uri.fromFile(it)))
                seekTo(pos)
                prepare()
            }
        }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { audioPlaying = isPlaying }
            override fun onPlayerError(failure: PlaybackException) {
                error = "Could not play the selected song."
                playing = false
            }
        }
        player?.addListener(listener)
        onDispose { player?.removeListener(listener); player?.release() }
    }
    fun seek(time: Long) {
        pos = time.coerceIn(start, end)
        silentOriginMs = SystemClock.elapsedRealtime() - pos
        player?.seekTo(pos)
    }
    fun pause() { player?.pause(); playing = false }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { pause(); vm.flush() }
    LaunchedEffect(playing, player, start, end) {
        if (!playing) return@LaunchedEffect
        silentOriginMs = SystemClock.elapsedRealtime() - pos
        while (playing) {
            withFrameNanos { }
            pos = (player?.currentPosition ?: (SystemClock.elapsedRealtime() - silentOriginMs)).coerceIn(start, end)
            if (pos >= end || player?.playbackState == Player.STATE_ENDED) { pause(); seek(end) }
        }
    }
    val bg by rememberBackgroundState(p.background)
    val unavailable = v.audioFileName != null && file == null
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("Back") }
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
                        val canvas = it.nativeCanvas
                        canvas.save()
                        canvas.scale(size.width / composer.width, size.height / composer.height)
                        canvas.clipRect(0f, 0f, composer.width.toFloat(), composer.height.toFloat())
                        composer.drawFrame(canvas, (pos - start).coerceIn(0, (timeline.durationMs - 1).coerceAtLeast(0)))
                        canvas.restore()
                    }
                }
            }
        }
        Text("${VideoTimeline.formatTime(pos)} / ${VideoTimeline.formatTime(end)}")
        if (unavailable || error != null) Text(error ?: "Song file missing. Choose it again in the Video tab.")
        Row {
            TextButton(onClick = { seek(pos - 5000) }) { Text("Back 5 s") }
            Button(enabled = !unavailable && error == null && end > start, onClick = {
                if (playing) pause() else { if (pos >= end) seek(start); player?.play(); playing = true }
            }) { Text(if (playing) "Pause" else "Play") }
            TextButton(onClick = { pause(); seek(start); index = 0; originalTimes.clear() }) { Text("Restart") }
        }
        if (sync) {
            val card = p.cards.getOrNull(index)
            Button(modifier = Modifier.fillMaxWidth(), enabled = card != null && playing && audioPlaying, onClick = {
                if (card != null && player != null && player.currentPosition < end) {
                    originalTimes.putLong(card.id, v.cardTimings[card.id] ?: -1)
                    vm.setCardTime(card.id, player.currentPosition)
                    index++
                    if (index == p.cards.size) pause()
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
