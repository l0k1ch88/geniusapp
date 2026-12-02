package app.versecards.beat

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BeatTrackerTest {
    @Test fun tempo_90_120_150_withinOneBpm() {
        for ((bpm, track) in regularTracks) {
            assertEquals("Tempo of $bpm BPM track", bpm.toDouble(), track.result.bpm, 1.0)
            assertTrue(track.result.confidence in 0.5f..1f)
        }
    }

    @Test fun beats_withinTwentyFiveMs_ofClicks() {
        for ((bpm, track) in regularTracks) {
            assertEquals("Beat count at $bpm BPM", track.clicksMs.size, track.result.beatsMs.size)
            for ((clickMs, beatMs) in track.clicksMs.zip(track.result.beatsMs)) {
                assertTrue("At $bpm BPM expected $clickMs ms, found $beatMs ms", abs(clickMs - beatMs) <= 25)
            }
        }
    }

    @Test fun accentedEveryFourth_givesDownbeatPhase() {
        val phase = 2
        val track = clickTrack(120) { if (it % 4 == phase) 0.85 else 0.22 }
        val expectedDownbeats = track.clicksMs.filterIndexed { index, _ -> index % 4 == phase }

        assertEquals(expectedDownbeats.size, track.result.downbeatsMs.size)
        for ((clickMs, downbeatMs) in expectedDownbeats.zip(track.result.downbeatsMs)) {
            assertTrue("Expected $clickMs ms, found $downbeatMs ms", abs(clickMs - downbeatMs) <= 25)
        }
    }

    @Test fun silence_givesEmptyGrid() {
        val expected = BeatResult(0.0, emptyList(), emptyList(), 0f)
        assertEquals(expected, BeatTracker.track(FloatArray(2600), 43.0))
        val almostConstant = FloatArray(2600) { if (it % 2 == 0) 0.5f else 0.50001f }
        assertEquals(expected, BeatTracker.track(almostConstant, 43.0))
    }

    @Test fun cleanSlowTrack_isConfident_despiteTempoPrior() {
        val track = clickTrack(64) { 0.75 }
        assertEquals(64.0, track.result.bpm, 1.0)
        assertTrue("confidence ${track.result.confidence}", track.result.confidence >= 0.9f)
    }

    @Test fun nonFiniteEnvelope_givesEmptyGrid() {
        val expected = BeatResult(0.0, emptyList(), emptyList(), 0f)
        val periodic = FloatArray(2600) { if (it % 20 == 0) 1f else 0f }
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            val envelope = periodic.copyOf().also { it[1234] = bad }
            assertEquals(expected, BeatTracker.track(envelope, 43.0))
        }
    }

    @Test fun halfTimeAmbiguity_prefersNear120() {
        val track = clickTrack(120) { if (it % 2 == 0) 0.75 else 0.45 }
        assertEquals(120.0, track.result.bpm, 1.0)
    }

    @Test fun frameRateBelowOne_cannotRepresentTheSlowestSupportedTempo() {
        val periodic = FloatArray(50) { if (it % 10 < 5) 1f else 0.8f }
        assertEquals(BeatResult(0.0, emptyList(), emptyList(), 0f), BeatTracker.track(periodic, 0.9))
    }

    private data class ClickTrack(val clicksMs: List<Long>, val result: BeatResult)

    private companion object {
        val regularTracks by lazy { listOf(90, 120, 150).associateWith { bpm -> clickTrack(bpm) { 0.75 } } }

        fun clickTrack(bpm: Int, amplitude: (Int) -> Double): ClickTrack {
            val sampleRate = 11_025
            val random = Random(11)
            val noisePeak = sqrt(3.0) * 0.0316227766 // Uniform noise at -30 dBFS RMS.
            val samples = FloatArray(60 * sampleRate) {
                ((2 * random.nextDouble() - 1) * noisePeak).toFloat()
            }
            val clicksMs = List(bpm) { (300.0 + it * 60_000.0 / bpm).roundToLong() }
            val burst = DoubleArray((0.005 * sampleRate).roundToInt()) { sin(2 * PI * 2000 * it / sampleRate) }
            clicksMs.forEachIndexed { index, timeMs ->
                val start = (timeMs * sampleRate / 1000.0).roundToInt()
                for (i in burst.indices) samples[start + i] += (amplitude(index) * burst[i]).toFloat()
            }

            val envelope = OnsetEnvelope(sampleRate).apply { accept(samples, samples.size) }
            return ClickTrack(clicksMs, BeatTracker.track(envelope.finish(), envelope.framesPerSecond))
        }
    }
}
