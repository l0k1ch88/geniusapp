package app.versecards.video

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class DurationLimitAudioProcessorTest {
    private val mono16 = AudioProcessor.AudioFormat(1000, 1, C.ENCODING_PCM_16BIT)

    private fun processor(maxUs: Long, format: AudioProcessor.AudioFormat = mono16) =
        DurationLimitAudioProcessor(maxUs).apply {
            configure(format)
            flush(AudioProcessor.StreamMetadata.DEFAULT)
        }

    private fun pcm(frames: Int, bytesPerFrame: Int = 2, first: Int = 0): ByteBuffer {
        val b = ByteBuffer.allocateDirect(frames * bytesPerFrame).order(ByteOrder.nativeOrder())
        repeat(frames * bytesPerFrame / 2) { b.putShort((first + it).toShort()) }
        b.flip()
        return b
    }

    /** Queues all buffers and returns how many frames came out. */
    private fun DurationLimitAudioProcessor.run(vararg buffers: ByteBuffer, bytesPerFrame: Int = 2): Int {
        var out = 0
        for (b in buffers) {
            queueInput(b)
            assertFalse("input must be consumed", b.hasRemaining())
            out += getOutput().remaining() / bytesPerFrame
        }
        queueEndOfStream()
        out += getOutput().remaining() / bytesPerFrame
        return out
    }

    @Test fun cutsTheBufferThatCrossesTheLimitAtTheExactSample() {
        // 1000 Hz, limit 250 ms = 250 frames; buffers of 100 frames.
        val p = processor(250_000)
        assertEquals(250, p.run(pcm(100), pcm(100), pcm(100), pcm(100)))
    }

    @Test fun keepsTheFirstSamplesOfTheCrossingBufferUnchanged() {
        val p = processor(150_000)
        p.queueInput(pcm(100, first = 0)); p.getOutput()
        p.queueInput(pcm(100, first = 100))
        val out = p.getOutput().order(ByteOrder.nativeOrder())
        assertEquals(50 * 2, out.remaining())
        assertEquals(100, out.getShort(0).toInt())
        assertEquals(149, out.getShort(out.limit() - 2).toInt())
    }

    @Test fun passesEverythingWhenShorterThanTheLimit() {
        assertEquals(300, processor(1_000_000).run(pcm(100), pcm(100), pcm(100)))
    }

    @Test fun countsFramesNotBytesForStereo() {
        val stereo = AudioProcessor.AudioFormat(1000, 2, C.ENCODING_PCM_16BIT)
        val p = processor(150_000, stereo)
        assertEquals(150, p.run(pcm(100, 4), pcm(100, 4), bytesPerFrame = 4))
    }

    @Test fun flushStartsCountingAgain() {
        val p = processor(100_000)
        assertEquals(100, p.run(pcm(200)))
        p.flush(AudioProcessor.StreamMetadata.DEFAULT)
        assertEquals(100, p.run(pcm(200)))
    }

    @Test fun framesFor_roundsDownToWholeSamples() {
        assertEquals(1098134L, DurationLimitAudioProcessor.framesFor(24_901_000, 44100))
        assertEquals(0L, DurationLimitAudioProcessor.framesFor(0, 44100))
    }

    @Test(expected = AudioProcessor.UnhandledAudioFormatException::class)
    fun rejectsEncodedAudio() {
        DurationLimitAudioProcessor(1_000_000).configure(AudioProcessor.AudioFormat(44100, 2, C.ENCODING_AAC_LC))
    }
}
