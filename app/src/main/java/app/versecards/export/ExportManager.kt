package app.versecards.export

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import androidx.documentfile.provider.DocumentFile
import app.versecards.data.BackgroundImageStore
import app.versecards.model.Background
import app.versecards.model.Project
import app.versecards.render.BackgroundPainter
import app.versecards.render.CardRenderer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext

enum class ExportTarget { FOLDER, ZIP, SHARE_IMAGES, SHARE_ZIP }

sealed interface ExportStatus {
    data object Idle : ExportStatus
    data class Running(val projectId: String, val target: ExportTarget, val done: Int, val total: Int) : ExportStatus
    data class Succeeded(
        val projectId: String,
        val target: ExportTarget,
        val count: Int,
        val locationName: String,
        /** content:// URIs to hand to the share sheet (share targets only). */
        val shareUris: List<Uri> = emptyList(),
        val shareMimeType: String = "image/png",
        /** True once the share sheet was opened for this result, so it isn't reopened on recomposition. */
        val shareSheetShown: Boolean = false,
    ) : ExportStatus
    data class Failed(
        val projectId: String,
        val target: ExportTarget,
        val message: String,
        val completed: Int,
        val total: Int,
        val partialLocation: String?,
    ) : ExportStatus
    data class Cancelled(val projectId: String, val completed: Int, val total: Int, val partialLocation: String?) : ExportStatus
}

/**
 * Renders every card of a project to PNG at the canvas size of its aspect ratio and writes the
 * files in playback order (001.png, 002.png, ...). Lives in the application scope so an export
 * keeps running across screen rotation. Text is never shrunk or cropped by the exporter.
 */
class ExportManager(
    private val context: Context,
    private val images: BackgroundImageStore,
    private val scope: CoroutineScope,
) {
    private val _status = MutableStateFlow<ExportStatus>(ExportStatus.Idle)
    val status: StateFlow<ExportStatus> = _status.asStateFlow()
    private val lifecycleLock = Any()
    private var job: Job? = null
    private val resolver: ContentResolver get() = context.contentResolver

    val isRunning: Boolean get() = status.value is ExportStatus.Running

    fun dismiss() {
        synchronized(lifecycleLock) {
            if (!isRunning) _status.value = ExportStatus.Idle
        }
    }

    fun markShareSheetShown() {
        _status.update { s -> if (s is ExportStatus.Succeeded) s.copy(shareSheetShown = true) else s }
    }

    fun cancel() {
        synchronized(lifecycleLock) { job }?.cancel()
    }

    fun exportToFolder(project: Project, treeUri: Uri) = start(project, ExportTarget.FOLDER) { progress ->
        val tree = DocumentFile.fromTreeUri(context, treeUri) ?: throw ExportException("The selected folder can't be opened.")
        if (!tree.canWrite()) throw ExportException("The app can't write to the selected folder. Choose a different folder.")
        val folderName = ExportNaming.baseName(project.title, project.artist)
        val folder = tree.createDirectory(folderName) ?: throw ExportException("Couldn't create the folder \"$folderName\" in the selected location.")
        val location = "${tree.name ?: "selected folder"}/${folder.name ?: folderName}"
        progress.location = location
        renderAll(project, progress) { name, writeTo ->
            val file = folder.createFile("image/png", name) ?: throw ExportException("Couldn't create $name.")
            if (file.name != null && file.name != name) {
                file.delete()
                throw ExportException("The storage provider renamed $name to ${file.name}; the sequence would be out of order.")
            }
            (resolver.openOutputStream(file.uri, "w") ?: throw ExportException("Couldn't open $name for writing.")).use(writeTo)
        }
        val sheets = mutableListOf<DocumentFile>()
        try {
            writeTimingSheets(project) { name, contents ->
                val mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.'))
                    ?: "application/octet-stream"
                val file = checkNotNull(folder.createFile(mimeType, name))
                sheets += file
                check(file.name == name)
                val stream = checkNotNull(resolver.openOutputStream(file.uri, "w"))
                stream.use { it.write(contents) }
            }
        } catch (e: Exception) {
            sheets.forEach { file -> runCatching { file.delete() } }
            throw e
        }
        ExportStatus.Succeeded(project.id, ExportTarget.FOLDER, project.cards.size, location)
    }

    fun exportToZip(project: Project, zipUri: Uri, zipDisplayName: String) = start(project, ExportTarget.ZIP) { progress ->
        progress.location = zipDisplayName
        val stream = resolver.openOutputStream(zipUri, "wt") ?: throw ExportException("Couldn't open the ZIP file for writing.")
        writeZip(project, stream, progress)
        ExportStatus.Succeeded(project.id, ExportTarget.ZIP, project.cards.size, zipDisplayName)
    }

    fun exportForShare(project: Project, asZip: Boolean) = start(project, if (asZip) ExportTarget.SHARE_ZIP else ExportTarget.SHARE_IMAGES) { progress ->
        val root = File(context.cacheDir, SHARE_DIR)
        root.deleteRecursively() // previous share batches are no longer needed
        val dir = File(root, System.currentTimeMillis().toString()).apply { mkdirs() }
        progress.shareDir = dir
        val authority = "${context.packageName}.fileprovider"
        progress.location = "temporary share files"
        if (asZip) {
            val zip = File(dir, ExportNaming.sanitize(ExportNaming.baseName(project.title, project.artist)) + ".zip")
            writeZip(project, zip.outputStream(), progress)
            val uri = FileProvider.getUriForFile(context, authority, zip)
            ExportStatus.Succeeded(project.id, ExportTarget.SHARE_ZIP, project.cards.size, zip.name, listOf(uri), "application/zip")
        } else {
            val uris = mutableListOf<Uri>()
            renderAll(project, progress) { name, writeTo ->
                val file = File(dir, name)
                file.outputStream().use(writeTo)
                uris += FileProvider.getUriForFile(context, authority, file)
            }
            ExportStatus.Succeeded(project.id, ExportTarget.SHARE_IMAGES, project.cards.size, "share sheet", uris)
        }
    }

    private class Progress(val total: Int) {
        var done = 0
        var location: String? = null
        var shareDir: File? = null
    }

    private fun start(project: Project, target: ExportTarget, block: suspend (Progress) -> ExportStatus) {
        val progress = Progress(project.cards.size)
        var result: ExportStatus? = null
        val launched = synchronized(lifecycleLock) {
            if (isRunning) return
            scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                result = try {
                    if (project.cards.isEmpty()) throw ExportException("There are no cards to export.")
                    block(progress).also { ensureActive() }
                } catch (e: CancellationException) {
                    if (progress.shareDir?.deleteRecursively() == true) progress.location = null
                    ExportStatus.Cancelled(project.id, progress.done, progress.total, progress.location)
                } catch (e: OutOfMemoryError) {
                    ExportStatus.Failed(project.id, target, "The device ran out of memory while rendering card ${progress.done + 1}. Close other apps and try again.", progress.done, progress.total, progress.location)
                } catch (e: TimingSheetWriteException) {
                    ExportStatus.Failed(project.id, target, "Couldn't write the timing sheet", progress.done, progress.total, progress.location)
                } catch (e: Exception) {
                    val reason = e.message ?: e.javaClass.simpleName
                    ExportStatus.Failed(project.id, target, "Export stopped at card ${progress.done + 1} of ${progress.total}: $reason", progress.done, progress.total, progress.location)
                }
            }.also {
                job = it
                _status.value = ExportStatus.Running(project.id, target, 0, progress.total)
            }
        }
        // Publish after the worker exits, including when cancellation prevented it from starting.
        launched.invokeOnCompletion { cause ->
            val finished = result ?: if (cause is CancellationException) {
                ExportStatus.Cancelled(project.id, progress.done, progress.total, progress.location)
            } else {
                ExportStatus.Failed(project.id, target, "The export could not finish.", progress.done, progress.total, progress.location)
            }
            synchronized(lifecycleLock) {
                job = null
                _status.value = finished
            }
        }
        launched.start()
    }

    private suspend fun writeZip(project: Project, stream: OutputStream, progress: Progress) {
        ZipOutputStream(stream.buffered()).use { zip ->
            renderAll(project, progress) { name, writeTo ->
                zip.putNextEntry(ZipEntry(name))
                writeTo(NonClosingStream(zip))
                zip.closeEntry()
            }
            writeTimingSheets(project) { name, contents ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(contents)
                zip.closeEntry()
                zip.flush()
            }
        }
    }

    private suspend fun writeTimingSheets(project: Project, sink: (name: String, contents: ByteArray) -> Unit) {
        try {
            coroutineContext.ensureActive()
            val rows = TimingSheet.rows(project)
            if (rows.isEmpty()) return
            sink("timings.csv", TimingSheet.csv(rows).toByteArray(Charsets.UTF_8))
            coroutineContext.ensureActive()
            sink("timings.lrc", TimingSheet.lrc(rows, project).toByteArray(Charsets.UTF_8))
            coroutineContext.ensureActive()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw TimingSheetWriteException(e)
        }
    }

    private class TimingSheetWriteException(cause: Exception) : IOException(cause)

    /** Renders cards in order and hands each PNG to [sink]; one reusable bitmap keeps memory flat. */
    private suspend fun renderAll(project: Project, progress: Progress, sink: (name: String, writeTo: (OutputStream) -> Unit) -> Unit) {
        val total = project.cards.size
        val w = project.aspectRatio.widthPx
        val h = project.aspectRatio.heightPx
        val background = (project.background as? Background.Image)?.let { image ->
            images.decode(image.fileName, BackgroundImageStore.EXPORT_MAX_SIDE)
                ?: throw ExportException("The background image is missing. Choose it again in Design before exporting.")
        }
        val renderer = CardRenderer(BackgroundPainter())
        val bitmap = createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            project.cards.forEachIndexed { index, card ->
                coroutineContext.ensureActive()
                bitmap.eraseColor(0)
                renderer.draw(canvas, project, card, background)
                val name = ExportNaming.fileName(index, total)
                sink(name) { out ->
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) throw ExportException("Couldn't encode $name.")
                    out.flush()
                }
                progress.done = index + 1
                _status.value = ExportStatus.Running(project.id, currentTarget(), progress.done, total)
            }
        } finally {
            bitmap.recycle()
            background?.recycle()
        }
    }

    private fun currentTarget(): ExportTarget = (status.value as? ExportStatus.Running)?.target ?: ExportTarget.FOLDER

    private class NonClosingStream(private val delegate: OutputStream) : OutputStream() {
        override fun write(b: Int) = delegate.write(b)
        override fun write(b: ByteArray, off: Int, len: Int) = delegate.write(b, off, len)
        override fun flush() = delegate.flush()
        override fun close() = delegate.flush()
    }

    companion object {
        const val SHARE_DIR = "share"
    }
}

class ExportException(message: String) : Exception(message)
