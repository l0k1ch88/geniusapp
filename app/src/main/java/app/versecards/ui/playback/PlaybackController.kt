package app.versecards.ui.playback

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import java.io.File

class PlaybackController internal constructor(
    private var range: LongRange,
    private val position: MutableLongState,
    private val positionSet: MutableState<Boolean>,
) {
    private val playing = mutableStateOf(false)
    private val audioPlaying = mutableStateOf(false)
    private val playbackError = mutableStateOf<String?>(null)
    private var silentOriginMs = 0L
    private var player: ExoPlayer? = null

    val positionMs: State<Long> get() = position
    val isPlaying: State<Boolean> get() = playing
    val hasPosition: State<Boolean> get() = positionSet
    val isAudioPlaying: State<Boolean> get() = audioPlaying
    val error: State<String?> get() = playbackError

    internal fun prepare(context: Context, audioFile: File?) {
        position.longValue = position.longValue.coerceIn(range)
        if (audioFile == null) return
        val audioPlayer = ExoPlayer.Builder(context).build()
        player = audioPlayer
        audioPlayer.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                audioPlaying.value = isPlaying
            }

            override fun onPlayerError(error: PlaybackException) {
                playbackError.value = "Could not play the selected song."
                pause()
            }
        })
        audioPlayer.setMediaItem(MediaItem.fromUri(Uri.fromFile(audioFile)), position.longValue)
        audioPlayer.prepare()
    }

    fun play() {
        if (playing.value || playbackError.value != null || range.first >= range.last) return
        if (position.longValue >= range.last) moveTo(range.first)
        positionSet.value = true
        silentOriginMs = SystemClock.elapsedRealtime() - position.longValue
        player?.play()
        playing.value = true
    }

    fun pause() {
        if (playing.value) position.longValue = currentPositionNow()
        player?.pause()
        playing.value = false
    }

    fun toggle() {
        if (playing.value) pause() else play()
    }

    fun seekTo(songMs: Long) {
        positionSet.value = true
        moveTo(songMs.coerceIn(range))
    }

    fun currentPositionNow(): Long {
        val now = if (playing.value) {
            player?.currentPosition ?: (SystemClock.elapsedRealtime() - silentOriginMs)
        } else {
            position.longValue
        }
        return now.coerceIn(range)
    }

    internal fun updateRange(newRange: LongRange) {
        if (newRange == range) return
        val now = currentPositionNow()
        range = newRange
        val clamped = now.coerceIn(range)
        if (playing.value && clamped == range.last) {
            pause()
            moveTo(clamped)
        } else if (clamped != now) {
            moveTo(clamped)
        }
    }

    internal suspend fun updateWhilePlaying() {
        while (playing.value) {
            withFrameNanos { }
            if (!playing.value) break
            val now = currentPositionNow()
            if (now >= range.last || player?.playbackState == Player.STATE_ENDED) {
                pause()
                moveTo(range.last)
            } else {
                position.longValue = now
            }
        }
    }

    private fun moveTo(songMs: Long) {
        position.longValue = songMs
        silentOriginMs = SystemClock.elapsedRealtime() - songMs
        player?.seekTo(songMs)
    }

    fun release() {
        pause()
        player?.release()
        player = null
        audioPlaying.value = false
    }
}

@Composable
fun rememberPlaybackController(audioFile: File?, range: LongRange): PlaybackController {
    val context = LocalContext.current
    val position = rememberSaveable(audioFile) { mutableLongStateOf(range.first) }
    val positionSet = rememberSaveable(audioFile) { mutableStateOf(false) }
    val controller = remember(audioFile) { PlaybackController(range, position, positionSet) }
    DisposableEffect(controller) {
        controller.prepare(context, audioFile)
        onDispose { controller.release() }
    }
    SideEffect { controller.updateRange(range) }
    LaunchedEffect(controller, controller.isPlaying.value) { controller.updateWhilePlaying() }
    return controller
}
