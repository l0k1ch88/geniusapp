package app.versecards.video

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@OptIn(UnstableApi::class)
object AudioMuxer {
    suspend fun mux(context: Context, videoFile: File, audioFile: File, audioStartMs: Long, durationMs: Long, output: File, onProgress: (Float) -> Unit) = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine<Unit> { continuation ->
            val handler = Handler(Looper.getMainLooper())
            val video = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(videoFile))).setRemoveAudio(true).build()
            val clip = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(audioStartMs).setEndPositionMs(audioStartMs + durationMs).build()
            val audioItem = MediaItem.Builder().setUri(Uri.fromFile(audioFile)).setClippingConfiguration(clip).build()
            // Clipping alone ends on a whole decoded buffer; cut the PCM at the exact excerpt length.
            val trim = Effects(listOf(DurationLimitAudioProcessor(durationMs * 1000)), emptyList())
            val audio = EditedMediaItem.Builder(audioItem).setRemoveVideo(true).setEffects(trim).build()
            val videoSequence = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_VIDEO)).addItem(video).build()
            val audioSequence = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO)).addItem(audio).build()
            val composition = Composition.Builder(videoSequence, audioSequence).setTransmuxVideo(true).build()
            lateinit var transformer: Transformer
            val progress = ProgressHolder()
            val poll = object : Runnable {
                override fun run() {
                    if (!continuation.isActive) return
                    if (transformer.getProgress(progress) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(progress.progress / 100f)
                    handler.postDelayed(this, 250)
                }
            }
            val listener = object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    handler.removeCallbacks(poll)
                    if (continuation.isActive) continuation.resume(Unit)
                }
                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    handler.removeCallbacks(poll); output.delete()
                    if (continuation.isActive) continuation.resumeWithException(VideoEncodingException("Could not add the song.", exportException))
                }
            }
            transformer = Transformer.Builder(context).setAudioMimeType(MimeTypes.AUDIO_AAC).addListener(listener).build()
            continuation.invokeOnCancellation { handler.post { handler.removeCallbacks(poll); transformer.cancel(); output.delete() } }
            try {
                transformer.start(composition, output.absolutePath)
                handler.post(poll)
            } catch (e: Exception) {
                output.delete()
                if (continuation.isActive) continuation.resumeWithException(e)
            }
        }
    }
}
