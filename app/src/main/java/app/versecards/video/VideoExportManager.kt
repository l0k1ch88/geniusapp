package app.versecards.video

import android.graphics.Bitmap
import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import app.versecards.data.AudioStore
import app.versecards.data.BackgroundImageStore
import app.versecards.export.ExportNaming
import app.versecards.model.Background
import app.versecards.model.Project
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface VideoStatus {
    data object Idle : VideoStatus
    data class Running(val projectId: String, val phase: String, val progress: Float) : VideoStatus
    data class Done(
        val projectId: String,
        val galleryUri: Uri?,
        val shareUri: Uri,
        val fileName: String,
        val durationMs: Long,
        val withAudio: Boolean,
        val shareSheetShown: Boolean = false,
    ) : VideoStatus
    data class Failed(val projectId: String, val message: String) : VideoStatus
    data class Cancelled(val projectId: String) : VideoStatus
}

/**
 * Renders a lyric video: frames from [VideoFrameComposer] are encoded to H.264, the song excerpt
 * is added as AAC, and the MP4 is saved to the gallery (Movies/VerseCards) and kept for sharing.
 * Runs in the application scope so it survives rotation; one video at a time.
 */
class VideoExportManager(
    private val context: Context,
    private val images: BackgroundImageStore,
    private val audio: AudioStore,
    private val scope: CoroutineScope,
) {
    private val _status = MutableStateFlow<VideoStatus>(VideoStatus.Idle)
    val status: StateFlow<VideoStatus> = _status.asStateFlow()
    private val shareCache = VideoShareCache(File(context.cacheDir, VIDEO_DIR))
    private val lifecycleLock = Any()
    private var job: Job? = null

    val isRunning: Boolean get() = status.value is VideoStatus.Running

    fun cancel() {
        synchronized(lifecycleLock) { job }?.cancel()
    }

    fun dismiss() {
        synchronized(lifecycleLock) {
            if (!isRunning) _status.value = VideoStatus.Idle
        }
    }

    fun markShareSheetShown() { _status.update { if (it is VideoStatus.Done) it.copy(shareSheetShown = true) else it } }

    fun render(project: Project) {
        var result: VideoStatus? = null
        val launched = synchronized(lifecycleLock) {
            if (isRunning) return
            scope.launch(Dispatchers.Default, start = CoroutineStart.LAZY) {
                result = renderVideo(project)
            }.also {
                job = it
                _status.value = VideoStatus.Running(project.id, "Preparing", 0f)
            }
        }
        // Publish after the worker exits, including when cancellation prevented it from starting.
        launched.invokeOnCompletion { cause ->
            val finished = result ?: if (cause is CancellationException) {
                VideoStatus.Cancelled(project.id)
            } else {
                VideoStatus.Failed(project.id, "The video couldn't be created.")
            }
            synchronized(lifecycleLock) {
                job = null
                _status.value = finished
            }
        }
        launched.start()
    }

    private suspend fun renderVideo(p: Project): VideoStatus {
        var dir: File? = null
        var savedToGallery: Uri? = null
        var background: Bitmap? = null
        var composer: VideoFrameComposer? = null
        return try {
            // Older renders keep their own directories so earlier share URIs stay valid.
            withContext(Dispatchers.IO) { runCatching { shareCache.prune() } }
            if (p.cards.isEmpty()) throw VideoEncodingException("There are no cards to put in the video.")
            val timeline = VideoTimeline.build(p.cards, p.video)
            if (timeline.durationMs <= 0) throw VideoEncodingException("The video would be empty. Check the start and end times.")
            background = (p.background as? Background.Image)?.let {
                images.decode(it.fileName, BackgroundImageStore.EXPORT_MAX_SIDE)
                    ?: throw VideoEncodingException("The background image is missing. Choose it again in Design.")
            }
            val audioFile = p.video.audioFileName?.let { name ->
                audio.fileFor(name).takeIf { it.isFile }
                    ?: throw VideoEncodingException("The song file is missing. Choose the audio again on the Video tab.")
            }
            composer = VideoFrameComposer(p, timeline, background)
            val renderDir = shareCache.newRenderDir().also { dir = it }
            val silent = File.createTempFile("silent-", ".mp4", renderDir)
            val videoShare = if (audioFile != null) 0.85f else 1f
            H264VideoEncoder().encode(composer, p.video.fps, silent) { f ->
                _status.value = VideoStatus.Running(p.id, "Rendering frames", f * videoShare)
            }
            val name = ExportNaming.sanitize(ExportNaming.baseName(p.title, p.artist)) + ".mp4"
            val finalFile = File(renderDir, name)
            if (audioFile != null) {
                AudioMuxer.mux(context, silent, audioFile, timeline.songStartMs, timeline.durationMs, finalFile) { f ->
                    _status.value = VideoStatus.Running(p.id, "Adding the song", videoShare + f * (1f - videoShare))
                }
                silent.delete()
            } else {
                check(silent.renameTo(finalFile)) { "Could not save the finished video." }
            }
            _status.value = VideoStatus.Running(p.id, "Saving to gallery", 1f)
            val gallery = try {
                VideoSaver.saveToGallery(context, finalFile, name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null // still shareable from the app's cache
            }
            savedToGallery = gallery
            val share = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", finalFile)
            // A cancel that arrives after the gallery save must not end as a shareable "Done".
            currentCoroutineContext().ensureActive()
            VideoStatus.Done(p.id, gallery, share, name, timeline.durationMs, audioFile != null)
        } catch (e: CancellationException) {
            discard(dir)
            savedToGallery?.let { uri ->
                withContext(Dispatchers.IO + NonCancellable) { runCatching { context.contentResolver.delete(uri, null, null) } }
            }
            VideoStatus.Cancelled(p.id)
        } catch (e: OutOfMemoryError) {
            discard(dir)
            VideoStatus.Failed(p.id, "The device ran out of memory while making the video. Close other apps and try again.")
        } catch (e: VideoEncodingException) {
            discard(dir)
            VideoStatus.Failed(p.id, e.message ?: "The video couldn't be created.")
        } catch (e: Exception) {
            discard(dir)
            VideoStatus.Failed(p.id, "The video couldn't be created (${e.message ?: e.javaClass.simpleName}).")
        } finally {
            composer?.release()
            background?.recycle()
        }
    }

    /** Deletes only this render's directory; finished renders from earlier exports are left alone. */
    private suspend fun discard(dir: File?) {
        if (dir == null) return
        withContext(Dispatchers.IO + NonCancellable) { dir.deleteRecursively() }
    }

    companion object {
        const val VIDEO_DIR = "video"
    }
}
