package app.versecards.data

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID
import kotlin.math.max

sealed interface BackgroundLoad {
    data class Loaded(val bitmap: Bitmap) : BackgroundLoad
    /** The stored image file is gone or unreadable; the user must choose the image again. */
    data object Missing : BackgroundLoad
}

/**
 * Background images are copied into app-private storage when chosen. This keeps projects working
 * after restarts even if the system revokes the picker's temporary read grant, and means images
 * never leave the device. Imported images are decoded with EXIF rotation applied and downscaled
 * so the long side is at most [MAX_STORED_SIDE] px, bounding memory use during export.
 */
class BackgroundImageStore(private val directory: File, private val resolver: ContentResolver) {
    private val previewCache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    fun fileFor(fileName: String): File = File(directory, File(fileName).name)

    /** Copies the image behind [uri] into private storage and returns the stored file name. */
    suspend fun import(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        try {
            directory.mkdirs()
            val source = ImageDecoder.createSource(resolver, uri)
            val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val longSide = max(info.size.width, info.size.height)
                if (longSide > MAX_STORED_SIDE) {
                    val f = MAX_STORED_SIDE.toFloat() / longSide
                    decoder.setTargetSize((info.size.width * f).toInt().coerceAtLeast(1), (info.size.height * f).toInt().coerceAtLeast(1))
                }
            }
            val name = "bg-${UUID.randomUUID()}.jpg"
            val out = fileFor(name)
            out.outputStream().use { stream ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 92, stream)) error("Could not save the image")
            }
            bitmap.recycle()
            Result.success(name)
        } catch (e: SecurityException) {
            Result.failure(ImageAccessException("The app no longer has permission to read that image. Please choose it again.", e))
        } catch (e: FileNotFoundException) {
            Result.failure(ImageAccessException("That image is no longer available. Please choose another one.", e))
        } catch (e: ImageDecoder.DecodeException) {
            Result.failure(ImageAccessException("This file couldn't be read as an image.", e))
        } catch (e: OutOfMemoryError) {
            Result.failure(ImageAccessException("This image is too large to open on this device.", e))
        } catch (e: Exception) {
            Result.failure(ImageAccessException("The image couldn't be imported (${e.message ?: e.javaClass.simpleName}).", e))
        }
    }

    fun exists(fileName: String): Boolean = fileFor(fileName).isFile

    /** Decodes the stored image so its long side is roughly <= [maxSide]. Null when missing or unreadable. */
    fun decode(fileName: String, maxSide: Int): Bitmap? {
        val file = fileFor(fileName)
        if (!file.isFile) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    /** Preview-resolution bitmap, cached in memory. */
    suspend fun loadPreview(fileName: String): BackgroundLoad = withContext(Dispatchers.IO) {
        previewCache.get(fileName)?.let { return@withContext BackgroundLoad.Loaded(it) }
        val bitmap = decode(fileName, PREVIEW_MAX_SIDE) ?: return@withContext BackgroundLoad.Missing
        previewCache.put(fileName, bitmap)
        BackgroundLoad.Loaded(bitmap)
    }

    fun delete(fileName: String) {
        previewCache.remove(fileName)
        fileFor(fileName).delete()
    }

    /**
     * Deletes stored images not referenced by any project. Recently written files are kept so an
     * image imported while this runs (before its project is saved) is never removed.
     */
    fun deleteUnreferenced(referenced: Set<String>, olderThanMs: Long = 60 * 60 * 1000L) {
        val cutoff = System.currentTimeMillis() - olderThanMs
        directory.listFiles()?.forEach { f -> if (f.name !in referenced && f.lastModified() < cutoff) delete(f.name) }
    }

    companion object {
        const val MAX_STORED_SIDE = 3840
        const val PREVIEW_MAX_SIDE = 1440
        const val EXPORT_MAX_SIDE = 3840
    }
}

class ImageAccessException(message: String, cause: Throwable?) : Exception(message, cause)
