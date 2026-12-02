package app.versecards.beat

import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OnsetEnvelopeTest {
    @Test fun chunkedInput_equalsSingleCall() {
        val samples = FloatArray(11_027) { (0.6 * sin(2 * PI * 350 * it / 11_025)).toFloat() }
        val single = OnsetEnvelope().apply { accept(samples, samples.size) }
        val chunked = OnsetEnvelope()
        val buffer = FloatArray(2048)
        val chunkSizes = intArrayOf(1, 255, 2048, 256, 37)
        var offset = 0
        var chunk = 0
        while (offset < samples.size) {
            val count = minOf(samples.size - offset, chunkSizes[chunk++ % chunkSizes.size])
            samples.copyInto(buffer, 0, offset, offset + count)
            chunked.accept(buffer, count)
            offset += count
        }

        val expected = single.finish()
        assertEquals(44, expected.size)
        assertArrayEquals(expected, chunked.finish(), 0f)
    }

    @Test fun clicks_produceEnvelopePeaksAtClickFrames() {
        val sampleRate = 11_025
        val clickFrames = listOf(12, 35, 62)
        val samples = FloatArray(sampleRate * 2)
        for (frame in clickFrames) {
            val start = frame * 256
            for (i in 0 until (sampleRate * 0.005).roundToInt()) {
                samples[start + i] = (0.8 * sin(2 * PI * 2000 * i / sampleRate)).toFloat()
            }
        }
        val builder = OnsetEnvelope().apply { accept(samples, samples.size) }
        val envelope = builder.finish()

        assertEquals(sampleRate / 256.0, builder.framesPerSecond, 0.0)
        assertEquals(1f, envelope.max(), 0f)
        for (frame in clickFrames) {
            val peak = (frame - 3..frame + 3).maxBy { envelope[it] }
            assertEquals(frame, peak)
            assertTrue(envelope[peak] > 0.8f)
        }
        assertTrue(envelope.all { it in 0f..1f })
    }

    @Test fun silence_isFlat() {
        val samples = FloatArray(2049)
        val builder = OnsetEnvelope().apply { accept(samples, samples.size) }

        assertArrayEquals(FloatArray(9), builder.finish(), 0f)
        assertArrayEquals(FloatArray(0), OnsetEnvelope().finish(), 0f)
    }
}
