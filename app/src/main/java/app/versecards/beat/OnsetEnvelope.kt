package app.versecards.beat

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln1p
import kotlin.math.sqrt

class OnsetEnvelope(sampleRate: Int = 11_025, private val window: Int = 1024, private val hop: Int = 256) {
    init {
        require(sampleRate > 0 && hop > 0 && Fft.isPowerOfTwo(window))
    }

    val framesPerSecond: Double = sampleRate.toDouble() / hop

    private val hann = DoubleArray(window) { index ->
        if (window == 1) 1.0 else 0.5 - 0.5 * cos(2 * PI * index / (window - 1))
    }
    private val pcm = FloatArray(window)
    private val real = DoubleArray(window)
    private val imaginary = DoubleArray(window)
    private val previousSpectrum = DoubleArray(window / 2 + 1)
    private val onsets = ArrayList<Float>()

    // Flux rises as sound enters the window. Timestamp frames after their center to account for that lead.
    private var buffered = window / 2 + minOf(hop, window / 4)
    private var samplesAccepted = 0L
    private var previousFlux = 0.0
    private var highPass = 0.0
    private var finished = false

    /** Streams the first [count] mono samples of [samples]. */
    fun accept(samples: FloatArray, count: Int) {
        check(!finished)
        require(count in 0..samples.size)
        samplesAccepted += count
        var offset = 0
        while (offset < count) {
            if (buffered < 0) {
                // A hop longer than the window leaves unused samples between frames.
                val skipped = minOf(-buffered, count - offset)
                buffered += skipped
                offset += skipped
            }
            val copied = minOf(window - buffered, count - offset)
            samples.copyInto(pcm, buffered.coerceAtLeast(0), offset, offset + copied)
            offset += copied
            buffered += copied
            if (buffered == window) appendFrame()
        }
    }

    /** Flushes the last windows with zero padding and returns one value per hop from song time zero. */
    fun finish(): FloatArray {
        while (onsets.size.toLong() * hop < samplesAccepted) {
            pcm.fill(0f, fromIndex = buffered.coerceAtLeast(0))
            appendFrame()
        }
        finished = true
        if (onsets.isEmpty()) return FloatArray(0)

        val sorted = onsets.toFloatArray().apply { sort() }
        val position = sorted.lastIndex * 0.99
        val lower = position.toInt()
        val upper = minOf(lower + 1, sorted.lastIndex)
        val percentile = sorted[lower] + (sorted[upper] - sorted[lower]) * (position - lower)
        // Very sparse transients can fall entirely above the 99th percentile.
        val scale = if (percentile > 0) percentile else sorted.last().toDouble()
        if (scale == 0.0) return sorted
        return FloatArray(onsets.size) { (onsets[it] / scale).coerceAtMost(1.0).toFloat() }
    }

    private fun appendFrame() {
        for (index in pcm.indices) real[index] = pcm[index] * hann[index]
        imaginary.fill(0.0)
        Fft.transform(real, imaginary)

        var flux = 0.0
        // Real PCM has a mirrored spectrum. Each nonnegative-frequency bin contributes once.
        for (bin in previousSpectrum.indices) {
            val magnitude = sqrt(real[bin] * real[bin] + imaginary[bin] * imaginary[bin])
            val compressed = ln1p(1000 * magnitude)
            flux += (compressed - previousSpectrum[bin]).coerceAtLeast(0.0)
            previousSpectrum[bin] = compressed
        }
        highPass = flux - previousFlux + 0.98 * highPass
        previousFlux = flux
        onsets += highPass.coerceAtLeast(0.0).toFloat()

        if (hop < window) pcm.copyInto(pcm, 0, hop)
        buffered = window - hop
    }
}
