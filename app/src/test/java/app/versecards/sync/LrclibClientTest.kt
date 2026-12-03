package app.versecards.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class LrclibClientTest {
    private val transport = FakeHttpTransport()
    private val waits = mutableListOf<Long>()
    private val client = LrclibClient(transport, "VerseCards/Test", sleep = { waits.add(it) }, random = { 0.5 })

    @Test fun search_trackAndArtist_buildsStructuredQuery() = runTest {
        transport.respond(200, "[]")

        assertEquals(emptyList<LrclibRecord>(), client.search("A + B", "Artist & Band").getOrThrow())

        val request = transport.requests.single()
        assertEquals("GET", request.method)
        assertEquals(
            "https://lrclib.net/api/search?track_name=A%20%2B%20B&artist_name=Artist%20%26%20Band",
            request.url,
        )
    }

    @Test fun search_onlyTitle_usesQ() = runTest {
        transport.respond(200, "[]")

        client.search("  My Title  ", " \t").getOrThrow()

        assertEquals("https://lrclib.net/api/search?q=My%20Title", transport.requests.single().url)
    }

    @Test fun search_cyrillic_isUtf8Encoded() = runTest {
        transport.respond(200, "[]")

        client.search(null, "Кіт", query = "🐈").getOrThrow()

        assertEquals("https://lrclib.net/api/search?q=%D0%9A%D1%96%D1%82%20%F0%9F%90%88", transport.requests.single().url)
    }

    @Test fun search_allBlank_makesNoRequest() = runTest {
        assertEquals(emptyList<LrclibRecord>(), client.search(null, " ", "\t").getOrThrow())
        assertTrue(transport.requests.isEmpty())
    }

    @Test fun allRequests_sendUserAgent() = runTest {
        transport.respond(200, "[]")
        transport.respond(200, recordJson())
        transport.respond(200, recordJson())

        client.search("Title", "Artist").getOrThrow()
        client.get("Title", "Artist", "A/B", 3600).getOrThrow()
        client.getById(42).getOrThrow()

        assertEquals(
            listOf(
                "https://lrclib.net/api/search?track_name=Title&artist_name=Artist",
                "https://lrclib.net/api/get?track_name=Title&artist_name=Artist&album_name=A%2FB&duration=3600",
                "https://lrclib.net/api/get/42",
            ),
            transport.requests.map { it.url },
        )
        transport.requests.forEach {
            assertEquals("GET", it.method)
            assertEquals(mapOf("User-Agent" to "VerseCards/Test", "Accept" to "application/json"), it.headers)
        }
    }

    @Test fun get_omitsBlankAlbumAndOutOfRangeDuration() = runTest {
        for (duration in listOf(null, 0, 3601)) {
            transport.respond(200, recordJson())
            client.get("Title", "Artist", " \t", duration).getOrThrow()
        }

        assertEquals(
            List(3) { "https://lrclib.net/api/get?track_name=Title&artist_name=Artist" },
            transport.requests.map { it.url },
        )
    }

    @Test fun parse_nullAndBlankLyrics_areNull() = runTest {
        val nullAndBlank = recordJson(extraFields = """, "plainLyrics": null, "syncedLyrics": " \n\t"""")
        transport.respond(200, "[$nullAndBlank,${recordJson()}]")

        val records = client.search("Title", null).getOrThrow()

        assertEquals(2, records.size)
        records.forEach {
            assertNull(it.plainLyrics)
            assertNull(it.syncedLyrics)
        }
        assertEquals(123.0, records.first().durationSec, 0.0)
    }

    @Test fun parse_fractionalDuration() = runTest {
        transport.respond(200, recordJson(duration = "123.75", extraFields = """, "extra": true"""))

        assertEquals(123.75, client.getById(42).getOrThrow().durationSec, 0.0)
    }

    @Test fun notFound_mapsTo404() = runTest {
        transport.respond(404, "Track not found")

        assertEquals(LrclibError.NotFound, client.getById(42).exceptionOrNull())
    }

    @Test fun rateLimited_retriesOnceWithRetryAfter_thenBusy() = runTest {
        transport.respond(429, headers = mapOf("retry-after" to listOf("10")))
        transport.respond(429, headers = mapOf("Retry-After" to listOf("7")))

        assertEquals(LrclibError.Busy(7_000), client.getById(42).exceptionOrNull())
        assertEquals(listOf(11_500L), waits)
        assertEquals(2, transport.requests.size)
        assertEquals(transport.requests[0], transport.requests[1])
    }

    @Test fun serviceUnavailable_retriesWithDefaultWait() = runTest {
        transport.respond(503)
        transport.respond(200, recordJson())

        assertEquals(42L, client.getById(42).getOrThrow().id)
        assertEquals(listOf(2_300L), waits)
        assertEquals(2, transport.requests.size)
    }

    @Test fun otherHttpError_keepsItsStatus() = runTest {
        transport.respond(500)

        assertEquals(LrclibError.Http(500), client.getById(42).exceptionOrNull())
        assertEquals(1, transport.requests.size)
    }

    @Test fun ioException_isOffline() = runTest {
        transport.enqueue { throw SocketTimeoutException() }

        assertEquals(LrclibError.Offline, client.getById(42).exceptionOrNull())
    }

    @Test fun malformedJson_isBadResponse() = runTest {
        transport.respond(200, "{broken JSON")

        assertTrue(client.getById(42).exceptionOrNull() is LrclibError.BadResponse)
    }

    @Test fun oversizedBody_isBadResponse() = runTest {
        transport.enqueue { HttpResponse(200, emptyMap(), ByteArray(2_000_001)) }

        assertEquals(
            LrclibError.BadResponse("Response exceeds 2000000 bytes"),
            client.getById(42).exceptionOrNull(),
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun requests_waitForTheCurrentRequestAndItsRetry() = runTest {
        val allowRetry = CompletableDeferred<Unit>()
        val retryingClient = LrclibClient(transport, "VerseCards/Test", sleep = { allowRetry.await() })
        transport.respond(429)
        transport.respond(200, recordJson())
        transport.respond(200, "[]")

        val lookup = async { retryingClient.getById(42).getOrThrow() }
        runCurrent()
        val search = async { retryingClient.search("Title", null).getOrThrow() }
        runCurrent()
        assertEquals(1, transport.requests.size)

        allowRetry.complete(Unit)

        assertEquals(42L, lookup.await().id)
        assertTrue(search.await().isEmpty())
        assertEquals(
            listOf("/api/get/42", "/api/get/42", "/api/search?q=Title"),
            transport.requests.map { URL(it.url).file },
        )
    }
}

class LrclibTransportTest {
    @Test fun read_readsOnlyOneBytePastTheLimitAndDisconnects() = runBlocking {
        val stream = ByteArrayInputStream(ByteArray(10))
        val connection = TestConnection(stream)
        val transport = UrlConnectionTransport { connection }

        val result = runCatching { transport.execute(HttpRequest("GET", connection.url.toString()), 4) }

        assertTrue(result.exceptionOrNull() is HttpBodyTooLargeException)
        assertEquals(5, stream.available())
        assertEquals(0L, connection.disconnected.count)
    }

    @Test fun cancellingRequest_disconnectsWhileTheResponseIsBlocked() = runBlocking {
        val reading = CompletableDeferred<Unit>()
        val disconnected = CountDownLatch(1)
        val unblockedByDisconnect = CompletableDeferred<Boolean>()
        val stream = object : InputStream() {
            override fun read(): Int {
                reading.complete(Unit)
                unblockedByDisconnect.complete(disconnected.await(5, TimeUnit.SECONDS))
                return -1
            }
        }
        val connection = TestConnection(stream, disconnected)
        val transport = UrlConnectionTransport { connection }
        val finished = CompletableDeferred<Unit>()
        val request = launch {
            transport.execute(HttpRequest("GET", connection.url.toString()))
            finished.complete(Unit)
        }

        reading.await()
        request.cancelAndJoin()

        assertTrue("Request did not disconnect on cancel", unblockedByDisconnect.await())
        assertTrue(request.isCancelled)
        assertFalse(finished.isCompleted)
    }

    private class TestConnection(
        private val response: InputStream,
        val disconnected: CountDownLatch = CountDownLatch(1),
    ) : HttpURLConnection(URL("https://lrclib.net/test")) {
        override fun connect() = Unit
        override fun usingProxy(): Boolean = false
        override fun disconnect() = disconnected.countDown()
        override fun getResponseCode(): Int = 200
        override fun getInputStream(): InputStream = response
    }
}

internal fun recordJson(duration: String = "123", extraFields: String = ""): String = """
    {"id":42,"trackName":"Кіт","artistName":"Artist","albumName":"Album","duration":$duration,
     "instrumental":false$extraFields}
""".trimIndent()
