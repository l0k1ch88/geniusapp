package app.versecards.sync

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File

class MultipartTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun body_hasAllParts_withCorrectHeaders() = runTest {
        val audio = temp.newFile("song.WAV").apply { writeText("audio data") }
        val body = multipart(audio)
        assertEquals("multipart/form-data; boundary=$BOUNDARY", body.contentType)
        val expected = listOf(
            "--$BOUNDARY",
            "Content-Disposition: form-data; name=\"audio\"; filename=\"song.WAV\"",
            "Content-Type: audio/wav", "", "audio data",
            "--$BOUNDARY",
            "Content-Disposition: form-data; name=\"lines\"",
            "Content-Type: application/json", "", """{"lines":["first","second"]}""",
            "--$BOUNDARY",
            "Content-Disposition: form-data; name=\"stanzaBreaks\"",
            "Content-Type: application/json", "", "[0]",
            "--$BOUNDARY",
            "Content-Disposition: form-data; name=\"language\"",
            "Content-Type: text/plain; charset=UTF-8", "", "uk",
            "--$BOUNDARY",
            "Content-Disposition: form-data; name=\"granularity\"",
            "Content-Type: text/plain; charset=UTF-8", "", "line",
            "--$BOUNDARY--", "",
        )
        assertEquals(expected, body.bytes().decodeToString().split("\r\n"))
    }

    @Test fun contentLength_matchesBytesWritten() = runTest {
        val audio = temp.newFile("музика.dat").apply { writeBytes(ByteArray(20_000) { it.toByte() }) }
        val body = multipart(audio, listOf("слова 🎵"))
        val bytes = body.bytes()
        assertEquals(bytes.size.toLong(), body.contentLength)
        val header = "--$BOUNDARY\r\nContent-Disposition: form-data; name=\"audio\"; filename=\"музика.dat\"\r\n" +
            "Content-Type: application/octet-stream\r\n\r\n"
        assertTrue(bytes.copyOfRange(0, header.encodeToByteArray().size).contentEquals(header.encodeToByteArray()))
        val start = header.encodeToByteArray().size
        assertTrue(bytes.copyOfRange(start, start + audio.length().toInt()).contentEquals(audio.readBytes()))
    }

    @Test fun cyrillicLines_areUtf8Json() = runTest {
        val lines = listOf("Український \"рядок\" 🎙️", "Інший\\рядок\nз переносом")
        val wire = multipart(temp.newFile(), lines).bytes().decodeToString(throwOnInvalidSequence = true)
        val part = wire.substringAfter("name=\"lines\"\r\nContent-Type: application/json\r\n\r\n")
            .substringBefore("\r\n--$BOUNDARY")
        assertTrue("Український" in part)
        assertEquals(mapOf("lines" to lines), Json.decodeFromString<Map<String, List<String>>>(part))
    }

    @Test fun boundary_notInPayload() = runTest {
        val audio = temp.newFile().apply {
            writeText("x".repeat(DEFAULT_BUFFER_SIZE - 3) + "audio-collision")
        }
        val candidates = listOf("lyric-collision", "audio-collision", BOUNDARY).iterator()
        val body = Multipart.alignment(audio, audio.length(), listOf("lyric-collision"), emptyList(), "auto") {
            candidates.next()
        }
        assertEquals("multipart/form-data; boundary=$BOUNDARY", body.contentType)
        val wire = body.bytes().decodeToString()
        assertEquals(6, Regex("--$BOUNDARY").findAll(wire).count()) // Five parts plus the closing delimiter.
        assertTrue("audio-collision" in wire && "lyric-collision" in wire)
    }

    private suspend fun multipart(audio: File, lines: List<String> = listOf("first", "second")) =
        Multipart.alignment(audio, audio.length(), lines, listOf(0), "uk") { BOUNDARY }

    private fun HttpBody.bytes(): ByteArray = ByteArrayOutputStream().also(::writeTo).toByteArray()

    private companion object {
        const val BOUNDARY = "test-boundary"
    }
}
