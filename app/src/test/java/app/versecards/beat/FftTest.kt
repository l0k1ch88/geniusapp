package app.versecards.beat

import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Test

class FftTest {
    @Test fun sineAtOneKilohertz_peaksInExpectedBin() {
        val size = 1024
        val sampleRate = 11_025
        val real = DoubleArray(size) { sin(2 * PI * 1000 * it / sampleRate) }
        val imaginary = DoubleArray(size)

        Fft.transform(real, imaginary)

        val peak = (0..size / 2).maxBy { real[it] * real[it] + imaginary[it] * imaginary[it] }
        assertEquals((1000.0 * size / sampleRate).roundToInt(), peak)
    }

    @Test fun complexInput_keepsTheSignAndOrderOfFrequencyBins() {
        val real = doubleArrayOf(1.0, 0.0, -1.0, 0.0)
        val imaginary = doubleArrayOf(0.0, 1.0, 0.0, -1.0)

        Fft.transform(real, imaginary)

        for (index in real.indices) {
            assertEquals(if (index == 1) 4.0 else 0.0, real[index], 1e-12)
            assertEquals(0.0, imaginary[index], 1e-12)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun nonPowerOfTwo_throws() {
        Fft.transform(DoubleArray(6), DoubleArray(6))
    }
}
