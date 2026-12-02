package app.versecards.data

import android.content.ContentResolver
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class AudioStore(private val directory: File, private val resolver: ContentResolver) {
    data class ImportedAudio(val fileName: String, val displayName: String, val durationMs: Long)

    fun fileFor(fileName: String): File = File(directory, File(fileName).name)
    fun exists(fileName: String): Boolean = fileFor(fileName).isFile
    fun delete(fileName: String) { fileFor(fileName).delete() }

    suspend fun import(uri: Uri): Result<ImportedAudio> = withContext(Dispatchers.IO) {
        val name = "audio-${UUID.randomUUID()}"
        val target = fileFor(name)
        try {
            check(directory.isDirectory || directory.mkdirs()) { "Could not create audio storage." }
            val displayName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            } ?: "Song"
            val input = resolver.openInputStream(uri) ?: error("Unable to open this audio file.")
            input.use { source -> target.outputStream().use { source.copyTo(it) } }
            val retriever = MediaMetadataRetriever()
            val duration = try {
                retriever.setDataSource(target.absolutePath)
                check(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes") { "This file contains no audio track." }
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            } finally { retriever.release() }
            check(duration > 0) { "This file has no readable audio duration." }
            Result.success(ImportedAudio(name, displayName, duration))
        } catch (e: CancellationException) {
            target.delete(); throw e
        } catch (e: Exception) {
            target.delete()
            Result.failure(AudioAccessException("Could not import the audio (${e.message ?: e.javaClass.simpleName}).", e))
        }
    }

    fun deleteUnreferenced(referenced: Set<String>, olderThanMs: Long = 60 * 60 * 1000L) {
        val cutoff = System.currentTimeMillis() - olderThanMs
        directory.listFiles()?.forEach { if (it.name !in referenced && it.lastModified() < cutoff) it.delete() }
    }
}

class AudioAccessException(message: String, cause: Throwable?) : Exception(message, cause)
