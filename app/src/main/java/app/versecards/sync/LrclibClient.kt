package app.versecards.sync

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.CharacterCodingException

private const val MAX_LRCLIB_BODY_BYTES = 2_000_000L

@Serializable
data class LrclibRecord(
    val id: Long,
    val trackName: String,
    val artistName: String,
    val albumName: String,
    @SerialName("duration") val durationSec: Double,
    val instrumental: Boolean,
    val plainLyrics: String? = null,
    val syncedLyrics: String? = null,
)

sealed class LrclibError : Exception() {
    object NotFound : LrclibError()
    object Offline : LrclibError()
    data class Busy(val retryAfterMs: Long?) : LrclibError()
    data class BadResponse(val detail: String) : LrclibError()
    data class Http(val code: Int) : LrclibError()
}

class LrclibClient(
    private val transport: HttpTransport,
    userAgent: String,
    baseUrl: String = "https://lrclib.net",
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val random: () -> Double = Math::random,
) {
    private val baseUrl = baseUrl.trimEnd('/')
    private val headers = mapOf("User-Agent" to userAgent, "Accept" to "application/json")
    private val requests = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun search(trackName: String?, artistName: String?, query: String? = null): Result<List<LrclibRecord>> {
        val track = trackName.orEmpty().trim()
        val artist = artistName.orEmpty().trim()
        val params = if (track.isNotEmpty() && artist.isNotEmpty()) {
            listOf("track_name" to track, "artist_name" to artist)
        } else {
            val terms = listOf(track, artist, query.orEmpty().trim()).filter { it.isNotEmpty() }
            if (terms.isEmpty()) return Result.success(emptyList())
            listOf("q" to terms.joinToString(" "))
        }
        return request<List<LrclibRecord>>("/api/search?${encodeQuery(params)}").map { records ->
            records.map { it.withoutBlankLyrics() }
        }
    }

    suspend fun get(
        trackName: String,
        artistName: String,
        albumName: String?,
        durationSec: Int?,
    ): Result<LrclibRecord> {
        val params = buildList {
            add("track_name" to trackName)
            add("artist_name" to artistName)
            if (!albumName.isNullOrBlank()) add("album_name" to albumName)
            if (durationSec != null && durationSec in 1..3600) add("duration" to durationSec.toString())
        }
        return request<LrclibRecord>("/api/get?${encodeQuery(params)}").map { it.withoutBlankLyrics() }
    }

    suspend fun getById(id: Long): Result<LrclibRecord> =
        request<LrclibRecord>("/api/get/$id").map { it.withoutBlankLyrics() }

    private suspend inline fun <reified T> request(path: String): Result<T> = requests.withLock {
        val request = HttpRequest("GET", baseUrl + path, headers)
        val response = try {
            val first = execute(request)
            if (first.code == 429 || first.code == 503) {
                val waitMs = first.retryAfterMs() ?: 2_000L
                sleep((waitMs * (1 + 0.3 * random())).toLong())
                execute(request)
            } else {
                first
            }
        } catch (e: HttpBodyTooLargeException) {
            return@withLock Result.failure(LrclibError.BadResponse(e.message.orEmpty()))
        } catch (_: IOException) {
            return@withLock Result.failure(LrclibError.Offline)
        }

        when (response.code) {
            in 200..299 -> decode(response.body)
            404 -> Result.failure(LrclibError.NotFound)
            429, 503 -> Result.failure(LrclibError.Busy(response.retryAfterMs()))
            else -> Result.failure(LrclibError.Http(response.code))
        }
    }

    private suspend fun execute(request: HttpRequest): HttpResponse =
        transport.execute(request, MAX_LRCLIB_BODY_BYTES).also {
            if (it.body.size > MAX_LRCLIB_BODY_BYTES) throw HttpBodyTooLargeException(MAX_LRCLIB_BODY_BYTES)
        }

    private inline fun <reified T> decode(body: ByteArray): Result<T> = try {
        Result.success(json.decodeFromString<T>(body.decodeToString(throwOnInvalidSequence = true)))
    } catch (_: CharacterCodingException) {
        Result.failure(LrclibError.BadResponse("Invalid UTF-8"))
    } catch (_: IllegalArgumentException) {
        Result.failure(LrclibError.BadResponse("Malformed LRCLIB JSON"))
    }

    private fun HttpResponse.retryAfterMs(): Long? = headers.entries
        .firstOrNull { it.key.equals("Retry-After", ignoreCase = true) }?.value?.firstOrNull()
        ?.trim()?.toLongOrNull()?.takeIf { it in 0..Long.MAX_VALUE / 1_000 }?.times(1_000)

    private fun LrclibRecord.withoutBlankLyrics(): LrclibRecord = copy(
        plainLyrics = plainLyrics?.takeIf { it.isNotBlank() },
        syncedLyrics = syncedLyrics?.takeIf { it.isNotBlank() },
    )

    private fun encodeQuery(params: List<Pair<String, String>>): String = params.joinToString("&") { (name, value) ->
        "$name=${URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")}"
    }
}
