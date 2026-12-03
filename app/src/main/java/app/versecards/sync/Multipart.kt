package app.versecards.sync

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.UUID

internal class Multipart private constructor(
    boundary: String,
    private val audio: File,
    private val audioLength: Long,
    private val audioHeader: ByteArray,
    private val suffix: ByteArray,
) : HttpBody {
    override val contentType = "multipart/form-data; boundary=$boundary"
    override val contentLength = audioHeader.size + audioLength + suffix.size

    override fun writeTo(out: OutputStream) {
        out.write(audioHeader)
        audio.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var remaining = audioLength
            while (remaining > 0) {
                val count = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                if (count < 0) throw IOException("Audio file changed during upload")
                out.write(buffer, 0, count)
                remaining -= count
            }
            if (input.read() != -1) throw IOException("Audio file changed during upload")
        }
        out.write(suffix)
    }

    companion object {
        /** Scans for a collision before writing any request bytes. Call on the I/O dispatcher. */
        suspend fun alignment(
            audio: File,
            audioLength: Long,
            lines: List<String>,
            stanzaBreaks: List<Int>,
            language: String,
            newBoundary: () -> String = { "VerseCards-${UUID.randomUUID()}" },
        ): Multipart {
            val filename = audio.name.replace(Regex("\\p{Cntrl}"), "_")
                .replace("\\", "\\\\").replace("\"", "\\\"")
            val audioHeaders = headers("audio", audioType(audio), "; filename=\"$filename\"")
            val parts = listOf(
                headers("lines", "application/json") + Json.encodeToString(mapOf("lines" to lines)),
                headers("stanzaBreaks", "application/json") + Json.encodeToString(stanzaBreaks),
                headers("language", "text/plain; charset=UTF-8") + language,
                headers("granularity", "text/plain; charset=UTF-8") + "line",
            )
            val context = currentCoroutineContext()
            while (true) {
                context.ensureActive()
                val boundary = newBoundary()
                if (boundary in audioHeaders || parts.any { boundary in it } || audio.contains(boundary)) continue
                val suffix = buildString {
                    for (part in parts) append("\r\n--$boundary\r\n").append(part)
                    append("\r\n--$boundary--\r\n")
                }
                return Multipart(
                    boundary, audio, audioLength,
                    "--$boundary\r\n$audioHeaders".encodeToByteArray(), suffix.encodeToByteArray(),
                )
            }
        }

        private fun headers(name: String, type: String, dispositionSuffix: String = "") =
            "Content-Disposition: form-data; name=\"$name\"$dispositionSuffix\r\nContent-Type: $type\r\n\r\n"

        private fun audioType(audio: File): String = when (audio.extension.lowercase()) {
            "mp3", "mp2", "mpeg" -> "audio/mpeg"
            "m4a", "m4b", "mp4" -> "audio/mp4"
            "wav", "wave" -> "audio/wav"
            "aac" -> "audio/aac"
            "flac" -> "audio/flac"
            "oga", "ogg", "opus" -> "audio/ogg"
            "aif", "aiff" -> "audio/aiff"
            "amr" -> "audio/amr"
            "webm" -> "audio/webm"
            "3ga", "3gp" -> "audio/3gpp"
            else -> "application/octet-stream"
        }

        private suspend fun File.contains(boundary: String): Boolean {
            val pattern = boundary.encodeToByteArray()
            // Keep the longest matching prefix across reads, including repeated bytes in the boundary.
            val prefix = IntArray(pattern.size)
            var matched = 0
            for (index in 1 until pattern.size) {
                while (matched > 0 && pattern[index] != pattern[matched]) matched = prefix[matched - 1]
                if (pattern[index] == pattern[matched]) matched++
                prefix[index] = matched
            }
            matched = 0
            val context = currentCoroutineContext()
            inputStream().use { input ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    context.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) return false
                    for (index in 0 until count) {
                        while (matched > 0 && buffer[index] != pattern[matched]) matched = prefix[matched - 1]
                        if (buffer[index] == pattern[matched]) {
                            matched++
                            if (matched == pattern.size) return true
                        }
                    }
                }
            }
        }
    }
}
