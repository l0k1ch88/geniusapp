package app.versecards.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.io.IOException
import java.net.URL
import java.net.URLEncoder
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

@Serializable
data class AlignedLine(val index: Int, val startMs: Long?, val endMs: Long?, val confidence: Float)

@Serializable
data class AlignmentResult(
    val lines: List<AlignedLine>,
    val lrc: String,
    val language: String? = null,
    val audioDurationMs: Long? = null,
)

sealed class AlignmentError : Exception() {
    object Disabled : AlignmentError()
    object Offline : AlignmentError()
    data class Busy(val retryAfterMs: Long?) : AlignmentError()
    object TooLarge : AlignmentError()
    object UnsupportedMedia : AlignmentError()
    data class Rejected(val code: String, override val message: String) : AlignmentError()
    object Expired : AlignmentError()
    object TimedOut : AlignmentError()
    data class Failed(override val message: String) : AlignmentError()
}

class AlignmentClient(
    private val transport: HttpTransport,
    baseUrl: String,
    userAgent: String,
    apiKey: String? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    val enabled = baseUrl.isNotBlank()
    val host: String = if (enabled) runCatching { URL(baseUrl.trim()).host }.getOrDefault("") else ""
    private val alignmentsUrl = "${baseUrl.trim().trimEnd('/')}/v1/alignments"
    private val headers = buildMap {
        put("User-Agent", userAgent)
        put("Accept", "application/json")
        if (apiKey != null) put("X-VerseCards-Key", apiKey)
    }
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun align(
        audio: File,
        lines: List<String>,
        stanzaBreaks: List<Int>,
        language: String = "auto",
        onProgress: (elapsedMs: Long, progress: Float?) -> Unit = { _, _ -> },
    ): Result<AlignmentResult> {
        if (!enabled) return Result.failure(AlignmentError.Disabled)
        val audioLength = audio.length()
        if (audioLength > MAX_AUDIO_BYTES) return Result.failure(AlignmentError.TooLarge)
        if (lines.isEmpty()) return Result.failure(AlignmentError.Rejected("bad_request", "Lyrics are required"))

        var jobUrl: String? = null
        return try {
            val submittedLines = lines.toList()
            val body = withContext(Dispatchers.IO) {
                Multipart.alignment(audio, audioLength, submittedLines, stanzaBreaks, language)
            }
            val startedAt = clock()
            val result = withTimeoutOrNull(JOB_TIMEOUT_MS + 1) {
                val response = transport.execute(HttpRequest("POST", alignmentsUrl, headers, body))
                if (response.code != 202) throw response.asError()
                val job = decode<Accepted>(response.body)
                val jobId = job.jobId.takeUnless { it.isBlank() || it == "." || it == ".." }
                    ?: throw AlignmentError.Failed("malformed acceptance")
                val encodedId = URLEncoder.encode(jobId, Charsets.UTF_8.name()).replace("+", "%20")
                val url = "$alignmentsUrl/$encodedId"
                jobUrl = url
                poll(url, startedAt, job.pollAfterMs, submittedLines.size, onProgress)
            } ?: throw AlignmentError.TimedOut
            Result.success(result)
        } catch (e: CancellationException) {
            jobUrl?.let { deleteJob(it) }
            throw e
        } catch (e: AlignmentError) {
            if (e == AlignmentError.TimedOut) jobUrl?.let { deleteJob(it) }
            currentCoroutineContext().ensureActive()
            Result.failure(e)
        } catch (_: IOException) {
            currentCoroutineContext().ensureActive()
            Result.failure(AlignmentError.Offline)
        }
    }

    private suspend fun poll(
        url: String,
        startedAt: Long,
        firstWait: Long?,
        lineCount: Int,
        onProgress: (Long, Float?) -> Unit,
    ): AlignmentResult {
        fun elapsed(): Long = (clock() - startedAt).coerceAtLeast(0).also {
            if (it > JOB_TIMEOUT_MS) throw AlignmentError.TimedOut
        }

        var waitMs = firstWait?.takeIf { it >= 0 } ?: INITIAL_POLL_MS
        while (true) {
            sleep(minOf(waitMs, JOB_TIMEOUT_MS + 1 - elapsed()))
            elapsed()
            val response = transport.execute(HttpRequest("GET", url, headers))
            val elapsedMs = elapsed()
            val job = if (response.code == 200) decode<Poll>(response.body) else null
            onProgress(elapsedMs, job?.progress)
            currentCoroutineContext().ensureActive()
            if (job == null) throw response.asError(polling = true)
            when (job.status) {
                "done" -> return validatedResult(job.result, lineCount)
                "failed" -> throw job.error?.asRejection() ?: AlignmentError.Failed("malformed job error")
                "queued", "running" -> waitMs = job.pollAfterMs?.takeIf { it >= 0 }
                    ?: ((waitMs.coerceAtMost(MAX_BACKOFF_MS) * 3) / 2).coerceIn(1, MAX_BACKOFF_MS)
                else -> throw AlignmentError.Failed("unknown job status")
            }
        }
    }

    private fun validatedResult(payload: JsonElement?, lineCount: Int): AlignmentResult {
        val result = try {
            payload?.let { json.decodeFromJsonElement(AlignmentResult.serializer(), it) }
        } catch (_: IllegalArgumentException) {
            null
        } ?: throw AlignmentError.Failed("malformed result")
        val ordered = result.lines.sortedBy { it.index }
        if (ordered.size != lineCount || ordered.withIndex().any { (index, line) -> line.index != index }) {
            throw AlignmentError.Failed("malformed result")
        }
        return result.copy(lines = ordered)
    }

    private suspend fun deleteJob(url: String) = withContext(NonCancellable) {
        try {
            transport.execute(HttpRequest("DELETE", url, headers))
        } catch (_: IOException) {
            // The server expires abandoned jobs even when cleanup cannot reach it.
        } catch (_: CancellationException) {
            // Cleanup must preserve the original cancellation or timeout.
        }
    }

    private fun HttpResponse.asError(polling: Boolean = false): AlignmentError = when (code) {
        400, 422 -> decode<ErrorResponse>(body).error.asRejection()
        404 -> if (polling) AlignmentError.Expired else AlignmentError.Failed("HTTP $code")
        413 -> AlignmentError.TooLarge
        415 -> AlignmentError.UnsupportedMedia
        429, 503 -> AlignmentError.Busy(retryAfterMs())
        else -> AlignmentError.Failed("HTTP $code")
    }

    private fun HttpResponse.retryAfterMs(): Long? {
        val value = headers.entries.firstOrNull { it.key.equals("Retry-After", ignoreCase = true) }
            ?.value?.firstOrNull()?.trim() ?: return null
        value.toLongOrNull()?.let { seconds ->
            return seconds.takeIf { it in 0..Long.MAX_VALUE / 1_000 }?.times(1_000)
        }
        return try {
            val retryAt = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME)
            (retryAt.toInstant().toEpochMilli() - clock()).coerceAtLeast(0)
        } catch (_: DateTimeParseException) {
            null
        }
    }

    private inline fun <reified T> decode(body: ByteArray): T = try {
        json.decodeFromString(body.decodeToString(throwOnInvalidSequence = true))
    } catch (_: IllegalArgumentException) {
        throw AlignmentError.Failed("malformed response")
    } catch (_: IOException) {
        throw AlignmentError.Failed("malformed response")
    }

    @Serializable
    private data class Accepted(val jobId: String, val pollAfterMs: Long? = null)

    @Serializable
    private data class Poll(
        val status: String,
        val progress: Float? = null,
        val pollAfterMs: Long? = null,
        val result: JsonElement? = null,
        val error: ApiError? = null,
    )

    @Serializable
    private data class ErrorResponse(val error: ApiError)

    @Serializable
    private data class ApiError(val code: String, val message: String) {
        fun asRejection() = AlignmentError.Rejected(code, message)
    }

    private companion object {
        const val MAX_AUDIO_BYTES = 50_000_000L
        const val JOB_TIMEOUT_MS = 600_000L
        const val INITIAL_POLL_MS = 2_000L
        const val MAX_BACKOFF_MS = 10_000L
    }
}
