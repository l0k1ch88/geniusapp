package app.versecards.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

data class HttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: HttpBody? = null,
    val connectTimeoutMs: Int = 10_000,
    val readTimeoutMs: Int = 20_000,
)

interface HttpBody {
    val contentType: String
    val contentLength: Long
    fun writeTo(out: OutputStream)
}

data class HttpResponse(val code: Int, val headers: Map<String, List<String>>, val body: ByteArray)

interface HttpTransport {
    /** Throws [HttpBodyTooLargeException] if the response exceeds [maxBodyBytes]. */
    suspend fun execute(request: HttpRequest, maxBodyBytes: Long = 2_000_000): HttpResponse
}

internal class HttpBodyTooLargeException(limit: Long) : IOException("Response exceeds $limit bytes")

class UrlConnectionTransport internal constructor(
    private val openConnection: (String) -> HttpURLConnection,
) : HttpTransport {
    constructor() : this({ URL(it).openConnection() as HttpURLConnection })

    override suspend fun execute(request: HttpRequest, maxBodyBytes: Long): HttpResponse =
        withContext(Dispatchers.IO) {
            suspendCancellableCoroutine { continuation ->
                val result = runCatching {
                    require(maxBodyBytes >= 0)
                    val connection = openConnection(request.url)
                    continuation.invokeOnCancellation { connection.disconnect() }
                    try {
                        connection.requestMethod = request.method
                        connection.connectTimeout = request.connectTimeoutMs
                        connection.readTimeout = request.readTimeoutMs
                        // Requests may contain lyrics or audio. Keep them on the configured host.
                        connection.instanceFollowRedirects = false
                        request.headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
                        continuation.context.ensureActive()
                        request.body?.let { body ->
                            connection.doOutput = true
                            connection.setRequestProperty("Content-Type", body.contentType)
                            connection.setFixedLengthStreamingMode(body.contentLength)
                            connection.outputStream.use(body::writeTo)
                        }

                        continuation.context.ensureActive()
                        val code = connection.responseCode
                        if (code == -1) throw IOException("Missing HTTP status")
                        val stream = if (code >= 400) connection.errorStream else connection.inputStream
                        val bytes = stream?.use { it.readBounded(maxBodyBytes) } ?: ByteArray(0)
                        val headers = connection.headerFields.entries.mapNotNull { (name, values) ->
                            name?.let { it to values }
                        }.toMap()
                        HttpResponse(code, headers, bytes)
                    } finally {
                        connection.disconnect()
                    }
                }
                continuation.resumeWith(result)
            }
        }

    private fun InputStream.readBounded(limit: Long): ByteArray {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        val result = ByteArrayOutputStream()
        while (true) {
            val remaining = limit - result.size()
            val count = minOf(remaining, buffer.size - 1L).toInt() + 1
            val read = read(buffer, 0, count)
            if (read == -1) return result.toByteArray()
            if (read > remaining) throw HttpBodyTooLargeException(limit)
            result.write(buffer, 0, read)
        }
    }
}
