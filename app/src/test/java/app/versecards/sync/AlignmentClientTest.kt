package app.versecards.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.io.RandomAccessFile

@OptIn(ExperimentalCoroutinesApi::class)
class AlignmentClientTest {
    @get:Rule val temp = TemporaryFolder()

    private val transport = FakeHttpTransport()
    private val waits = mutableListOf<Long>()
    private val lyrics = listOf("Привіт", "Світ")
    private val audio by lazy { temp.newFile("song.wav").apply { writeText("audio") } }

    @Test fun disabled_noRequest() = runTest {
        val client = client(baseUrl = "  ")
        assertFalse(client.enabled)
        assertEquals(AlignmentError.Disabled, client.align(audio, lyrics, emptyList()).exceptionOrNull())
        assertTrue(transport.requests.isEmpty())
    }

    @Test fun tooLarge_noRequest() = runTest {
        RandomAccessFile(audio, "rw").use { it.setLength(50_000_001) }
        assertEquals(AlignmentError.TooLarge, client().align(audio, lyrics, emptyList()).exceptionOrNull())
        assertTrue(transport.requests.isEmpty())
    }

    @Test fun emptyLyrics_noRequest() = runTest {
        val error = client().align(audio, emptyList(), emptyList()).exceptionOrNull() as AlignmentError.Rejected
        assertEquals("bad_request", error.code)
        assertTrue(transport.requests.isEmpty())
    }

    @Test fun accepted_polls_untilDone() = runTest {
        accepted()
        transport.respond(200, """{"status":"running","progress":0.5}""")
        done()
        val progress = mutableListOf<Pair<Long, Float?>>()
        val client = client()
        assertTrue(client.enabled)
        val result = client.align(audio, lyrics, listOf(0), "uk") { elapsed, fraction ->
            progress.add(elapsed to fraction)
        }.getOrThrow()

        assertEquals(listOf(2_000L to 0.5f, 5_000L to null), progress)
        assertEquals(AlignmentResult(
            listOf(AlignedLine(0, 350, 900, 0.9f), AlignedLine(1, null, null, 0f)),
            "[00:00.35]Привіт", "uk", 2_500,
        ), result)
        assertEquals(listOf("POST", "GET", "GET"), transport.requests.map { it.method })
        assertEquals(listOf(URL, "$URL/job-1", "$URL/job-1"), transport.requests.map { it.url })
        assertTrue(transport.requests.first().body is Multipart)
        assertTrue(transport.requests.drop(1).all { it.body == null })
    }

    @Test fun backoff_schedule() = runTest {
        accepted()
        repeat(6) { transport.respond(200, """{"status":"queued"}""") }
        done()
        client().align(audio, lyrics, emptyList()).getOrThrow()
        assertEquals(listOf(2_000L, 3_000L, 4_500L, 6_750L, 10_000L, 10_000L, 10_000L), waits)
    }

    @Test fun serverPollAfter_isHonoured() = runTest {
        accepted(pollAfterMs = 1_001)
        transport.respond(200, """{"status":"running"}""")
        transport.respond(200, """{"status":"running","pollAfterMs":12000}""")
        transport.respond(200, """{"status":"running"}""")
        done()
        client().align(audio, lyrics, emptyList()).getOrThrow()
        assertEquals(listOf(1_001L, 1_501L, 12_000L, 10_000L), waits)
    }

    @Test fun failedStatus_mapsToRejected() = runTest {
        accepted()
        transport.respond(200, """{"status":"failed","error":{"code":"no_vocals","message":"No vocals found"}}""")
        assertEquals(AlignmentError.Rejected("no_vocals", "No vocals found"), client().failure())
    }

    @Test fun resultWithWrongLineCount_isFailed() = runTest {
        accepted()
        done(linesJson = FIRST_LINE)
        assertEquals(AlignmentError.Failed("malformed result"), client().failure())
    }

    @Test fun resultWithDuplicateOrOutOfRangeIndices_isFailed() = runTest {
        for (linesJson in listOf("$FIRST_LINE,$FIRST_LINE", "$FIRST_LINE,${SECOND_LINE.replace(":1", ":2")}")) {
            accepted()
            done(linesJson)
            assertEquals(AlignmentError.Failed("malformed result"), client().failure())
        }
    }

    @Test fun timeout_sendsDelete() = runTest {
        accepted(pollAfterMs = 1_000)
        transport.enqueue {
            delay(600_000)
            error("A request still in flight at the deadline must be cancelled")
        }
        transport.respond(204)
        assertEquals(AlignmentError.TimedOut, client().failure())
        assertEquals(600_001L, testScheduler.currentTime)
        assertEquals(listOf("POST", "GET", "DELETE"), transport.requests.map { it.method })
        assertEquals("$URL/job-1", transport.requests.last().url)
    }

    @Test fun timeout_countsTimeSpentPosting_andBoundsTheFirstWait() = runTest {
        transport.enqueue {
            delay(599_500)
            HttpResponse(202, emptyMap(), """{"jobId":"job-1"}""".encodeToByteArray())
        }
        transport.respond(204)
        assertEquals(AlignmentError.TimedOut, client().failure())
        assertEquals(listOf(501L), waits)
        assertEquals(listOf("POST", "DELETE"), transport.requests.map { it.method })
    }

    @Test fun cancel_sendsDelete() = runTest {
        val polling = CompletableDeferred<Unit>()
        var cleanupFinished = false
        accepted()
        transport.enqueue {
            polling.complete(Unit)
            awaitCancellation()
        }
        transport.enqueue {
            delay(1)
            cleanupFinished = true
            throw IOException("Cleanup failed")
        }
        val pending = async { client(apiKey = "test-key").align(audio, lyrics, emptyList()) }
        polling.await()
        pending.cancel()
        pending.join()
        assertTrue(pending.isCancelled)
        assertTrue(cleanupFinished)
        assertEquals(listOf("POST", "GET", "DELETE"), transport.requests.map { it.method })
        assertEquals("$URL/job-1", transport.requests.last().url)
        assertEquals("test-key", transport.requests.last().headers["X-VerseCards-Key"])
    }

    @Test fun httpErrors_mapped() = runTest {
        val cases = mapOf(
            400 to AlignmentError.Rejected("bad_request", "Rejected"),
            413 to AlignmentError.TooLarge,
            415 to AlignmentError.UnsupportedMedia,
            422 to AlignmentError.Rejected("lyrics_mismatch", "Rejected"),
            429 to AlignmentError.Busy(12_000),
            503 to AlignmentError.Busy(null),
        )
        for ((status, expected) in cases) {
            val previous = transport.requests.size
            val body = if (expected is AlignmentError.Rejected) {
                """{"error":{"code":"${expected.code}","message":"${expected.message}"}}"""
            } else ""
            val headers = if (status == 429) mapOf("retry-after" to listOf("12")) else emptyMap()
            transport.respond(status, body, headers)
            assertEquals(expected, client().failure())
            assertEquals("No retries for $status", previous + 1, transport.requests.size)
        }
        accepted()
        transport.respond(404)
        val progress = mutableListOf<Pair<Long, Float?>>()
        val result = client().align(audio, lyrics, emptyList()) { ms, fraction -> progress.add(ms to fraction) }
        assertEquals(AlignmentError.Expired, result.exceptionOrNull())
        assertEquals(listOf(2_000L to null), progress)
        transport.enqueue { throw IOException("No network") }
        assertEquals(AlignmentError.Offline, client().failure())
    }

    @Test fun retryAfterHttpDate_isRelativeToClock() = runTest {
        transport.respond(503, headers = mapOf("Retry-After" to listOf("Thu, 01 Jan 1970 00:00:08 GMT")))
        assertEquals(AlignmentError.Busy(8_000), client().failure())
        assertEquals(listOf("POST"), transport.requests.map { it.method })
    }

    @Test fun apiKeyHeader_onlyWhenSet() = runTest {
        for (key in listOf(null, "test-key")) {
            val previous = transport.requests.size
            accepted()
            done()
            client(apiKey = key).align(audio, lyrics, emptyList()).getOrThrow()
            for (request in transport.requests.drop(previous)) {
                assertEquals("VerseCards/Test", request.headers["User-Agent"])
                if (key == null) assertNull(request.headers["X-VerseCards-Key"])
                else assertEquals(key, request.headers["X-VerseCards-Key"])
            }
        }
    }

    private fun TestScope.client(baseUrl: String = "https://alignment.example/", apiKey: String? = null) =
        AlignmentClient(transport, baseUrl, "VerseCards/Test", apiKey, { testScheduler.currentTime }) {
            waits.add(it)
            delay(it)
        }

    private suspend fun AlignmentClient.failure() = align(audio, lyrics, emptyList()).exceptionOrNull()

    private fun accepted(pollAfterMs: Long? = null) {
        transport.respond(202, """{"jobId":"job-1","status":"queued","pollAfterMs":$pollAfterMs}""")
    }

    private fun done(linesJson: String = "$SECOND_LINE,$FIRST_LINE") {
        transport.respond(200, """{"status":"done","result":{"lines":[$linesJson],"language":"uk",
            "audioDurationMs":2500,"model":"test","lrc":"[00:00.35]Привіт"}}""")
    }

    private companion object {
        const val URL = "https://alignment.example/v1/alignments"
        const val FIRST_LINE = """{"index":0,"startMs":350,"endMs":900,"confidence":0.9}"""
        const val SECOND_LINE = """{"index":1,"startMs":null,"endMs":null,"confidence":0}"""
    }
}
