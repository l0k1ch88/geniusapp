package app.versecards.beat

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PcmDecoderTest {
    @get:Rule val temp = TemporaryFolder(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
    private val source = MediaCodecPcmSource()

    @Test fun wavDownmixAndResample_tracks120Bpm() = runBlocking {
        val wav = temp.newFile("clicks.wav").also(::writeWav)
        val decoded = decode(wav)

        assertEquals(20 * ANALYSIS_RATE, decoded.samples)
        assertTrue("Left-only stereo averaged to mono: peak ${decoded.peak}", decoded.peak in 0.3f..0.46f)
        assertEquals(120.0, decoded.bpm, 1.0)
    }

    @Test fun aacInM4a_tracks120Bpm() = runBlocking {
        val aac = temp.newFile("clicks.m4a").also(::writeAac)
        val decoded = decode(aac)

        assertEquals((20 * ANALYSIS_RATE).toDouble(), decoded.samples.toDouble(), 0.1 * ANALYSIS_RATE)
        assertEquals(120.0, decoded.bpm, 1.0)
    }

    @Test fun unsupportedFile_hasReadableError() = runBlocking {
        val file = temp.newFile("invalid.txt").apply { writeText("No audio track here") }
        val failure = runCatching { source.decodeMono(file, ANALYSIS_RATE, { _, _ -> }, {}) }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertEquals("This audio format can't be analysed", failure?.message)
    }

    @Test fun cancelAfterFirstChunk_stopsOutputAndAllowsAnotherDecode() = runBlocking {
        val wav = temp.newFile("clicks.wav").also(::writeWav)
        var chunks = 0
        val job = launch {
            val decodeJob = coroutineContext.job
            source.decodeMono(wav, ANALYSIS_RATE, { _, _ ->
                chunks++
                decodeJob.cancel()
            }, {})
        }
        job.join()

        assertTrue(job.isCancelled)
        assertEquals(1, chunks)
        assertEquals(20 * ANALYSIS_RATE, decode(wav).samples)
    }

    private data class Decoded(val samples: Int, val peak: Float, val bpm: Double)

    private suspend fun decode(file: File): Decoded {
        val envelope = OnsetEnvelope(ANALYSIS_RATE)
        var samples = 0
        var peak = 0f
        val progress = mutableListOf<Float>()
        source.decodeMono(file, ANALYSIS_RATE, { chunk, count ->
            assertTrue(count in 1..8192 && count <= chunk.size)
            for (index in 0 until count) peak = maxOf(peak, abs(chunk[index]))
            envelope.accept(chunk, count)
            samples += count
        }, progress::add)
        assertEquals(0f, progress.first(), 0f)
        assertEquals(1f, progress.last(), 0f)
        assertTrue(progress.any { it > 0f && it < 1f })
        assertTrue(progress.zipWithNext().all { (previous, next) -> previous <= next })
        return Decoded(samples, peak, BeatTracker.track(envelope.finish(), envelope.framesPerSecond).bpm)
    }

    private fun writeWav(file: File) {
        val dataBytes = TOTAL_FRAMES * FRAME_BYTES
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(36 + dataBytes).put("WAVEfmt ".toByteArray()).putInt(16)
        header.putShort(1).putShort(CHANNELS.toShort()).putInt(INPUT_RATE).putInt(INPUT_RATE * FRAME_BYTES)
        header.putShort(FRAME_BYTES.toShort()).putShort(16).put("data".toByteArray()).putInt(dataBytes)

        val pcm = ByteBuffer.allocate(1024 * FRAME_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        file.outputStream().buffered().use { output ->
            output.write(header.array())
            for (start in 0 until TOTAL_FRAMES step 1024) {
                pcm.clear()
                writeClickFrames(pcm, start, minOf(1024, TOTAL_FRAMES - start))
                output.write(pcm.array(), 0, pcm.position())
            }
        }
    }

    private fun writeAac(file: File) {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, INPUT_RATE, CHANNELS).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            try {
                encodeClicks(encoder, muxer)
                muxer.stop()
            } finally {
                muxer.release()
            }
        } finally {
            encoder.release()
        }
    }

    private fun encodeClicks(encoder: MediaCodec, muxer: MediaMuxer) {
        var frame = 0
        var inputEnded = false
        var track = -1
        val info = MediaCodec.BufferInfo()
        val deadline = SystemClock.elapsedRealtime() + 30_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (!inputEnded) {
                val index = encoder.dequeueInputBuffer(10_000)
                if (index >= 0) {
                    val input = checkNotNull(encoder.getInputBuffer(index)).order(ByteOrder.nativeOrder())
                    val count = minOf(input.remaining() / FRAME_BYTES, TOTAL_FRAMES - frame)
                    writeClickFrames(input, frame, count)
                    inputEnded = frame == TOTAL_FRAMES
                    val flags = if (inputEnded) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0
                    encoder.queueInputBuffer(index, 0, count * FRAME_BYTES, frame * 1_000_000L / INPUT_RATE, flags)
                    frame += count
                }
            }
            val index = encoder.dequeueOutputBuffer(info, 10_000)
            when {
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    track = muxer.addTrack(encoder.outputFormat)
                    muxer.start()
                }
                index >= 0 -> {
                    if (info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        muxer.writeSampleData(track, checkNotNull(encoder.getOutputBuffer(index)), info)
                    }
                    encoder.releaseOutputBuffer(index, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return
                }
            }
        }
        error("Timed out writing AAC fixture at frame $frame")
    }

    private fun writeClickFrames(buffer: ByteBuffer, start: Int, count: Int) {
        val clickLength = INPUT_RATE / 40
        for (frame in start until start + count) {
            val age = (frame + INPUT_RATE / 4) % (INPUT_RATE / 2)
            val left = if (age < clickLength) {
                (29_000 * sin(2 * PI * 440 * age / INPUT_RATE) * (1.0 - age.toDouble() / clickLength)).toInt().toShort()
            } else 0.toShort()
            buffer.putShort(left).putShort(0)
        }
    }

    private companion object {
        const val INPUT_RATE = 48_000
        const val ANALYSIS_RATE = 11_025
        const val CHANNELS = 2
        const val FRAME_BYTES = CHANNELS * Short.SIZE_BYTES
        const val TOTAL_FRAMES = 20 * INPUT_RATE
    }
}
