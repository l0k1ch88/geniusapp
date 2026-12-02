package app.versecards.beat

import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class BeatResult(val bpm: Double, val beatsMs: List<Long>, val downbeatsMs: List<Long>, val confidence: Float)

object BeatTracker {
    private val empty = BeatResult(0.0, emptyList(), emptyList(), 0f)

    fun track(envelope: FloatArray, framesPerSecond: Double): BeatResult {
        require(framesPerSecond.isFinite() && framesPerSecond > 0)
        // NaN/Inf (e.g. from a float decoder) would poison every comparison below.
        if (envelope.size < 2 || envelope.any { !it.isFinite() }) return empty
        if (envelope.max() - envelope.min() <= 1e-4f) return empty
        val tempo = estimateTempo(envelope, framesPerSecond) ?: return empty
        val beatFrames = findBeats(envelope, tempo.period)

        val phaseStrength = DoubleArray(4)
        beatFrames.forEachIndexed { index, frame -> phaseStrength[index % 4] += envelope[frame].toDouble() }
        val downbeatPhase = phaseStrength.indices.maxBy { phaseStrength[it] }
        val beatsMs = beatFrames.map { (it * 1000.0 / framesPerSecond).roundToLong() }
        val downbeatsMs = beatsMs.filterIndexed { index, _ -> index % 4 == downbeatPhase }
        val bpm = (600.0 * framesPerSecond / tempo.period).roundToInt() / 10.0
        return BeatResult(bpm, beatsMs, downbeatsMs, tempo.confidence)
    }

    private data class Tempo(val period: Double, val confidence: Float)

    private fun estimateTempo(envelope: FloatArray, framesPerSecond: Double): Tempo? {
        val shortestPeriod = 60 * framesPerSecond / 200
        val longestPeriod = framesPerSecond // 60 BPM
        if (longestPeriod < 1.0) return null
        val firstLag = shortestPeriod.roundToInt().coerceAtLeast(1)
        val lastLag = minOf(longestPeriod.roundToInt(), envelope.lastIndex)
        if (firstLag > lastLag) return null

        val mean = envelope.average()
        val centered = DoubleArray(envelope.size) { envelope[it] - mean }
        // Include adjacent lags for interpolation even if the peak falls at a search boundary.
        val firstSample = firstLag - 1
        val lastSample = minOf(lastLag + 1, envelope.lastIndex)
        val correlations = DoubleArray(lastSample - firstSample + 1) { index ->
            val lag = firstSample + index
            var sum = 0.0
            for (frame in 0 until centered.size - lag) sum += centered[frame] * centered[frame + lag]
            sum
        }
        val weighted = DoubleArray(correlations.size) { index ->
            val lag = firstSample + index
            val octaves = log2((framesPerSecond / 2) / lag)
            correlations[index] * exp(-0.5 * octaves * octaves)
        }
        val candidates = (firstLag - firstSample)..(lastLag - firstSample)
        val peak = candidates.maxBy { weighted[it] }
        if (weighted[peak] <= 0.0) return null
        val shift = peakOffset(weighted, peak)
        val period = (firstSample + peak + shift).coerceIn(shortestPeriod.coerceAtLeast(1.0), longestPeriod)

        // Spec: (peak autocorrelation - mean) / (max - mean), all from the raw autocorrelation. The tempo prior only
        // picks the peak; it must not lower the confidence of a clean beat far from 120 BPM.
        val correlationMean = candidates.sumOf { correlations[it] } / candidates.count()
        val spread = candidates.maxOf { correlations[it] } - correlationMean
        val confidence = if (spread > 0.0) ((correlations[peak] - correlationMean) / spread).coerceIn(0.0, 1.0) else 0.0
        return Tempo(period, confidence.toFloat())
    }

    private fun peakOffset(values: DoubleArray, peak: Int): Double {
        val left = values.getOrNull(peak - 1) ?: return 0.0
        val right = values.getOrNull(peak + 1) ?: return 0.0
        val curvature = left - 2 * values[peak] + right
        if (curvature >= 0.0) return 0.0
        return (0.5 * (left - right) / curvature).coerceIn(-0.5, 0.5)
    }

    // Ellis (2007), Beat Tracking by Dynamic Programming, doi:10.1080/09298210701653344.
    private fun findBeats(envelope: FloatArray, period: Double): List<Int> {
        val minInterval = ceil(period / 2).toInt().coerceAtLeast(1)
        val maxInterval = minOf(floor(2 * period).toInt(), envelope.lastIndex)
        val penalties = DoubleArray(maxInterval + 1)
        for (interval in minInterval..maxInterval) {
            val deviation = ln(interval / period)
            penalties[interval] = 100 * deviation * deviation
        }
        val scores = DoubleArray(envelope.size)
        val previous = IntArray(envelope.size) { -1 }

        for (frame in envelope.indices) {
            // A zero predecessor score starts a new beat sequence at this frame.
            var best = 0.0
            for (interval in minInterval..minOf(frame, maxInterval)) {
                val predecessor = frame - interval
                val score = scores[predecessor] - penalties[interval]
                if (score > best) {
                    best = score
                    previous[frame] = predecessor
                }
            }
            scores[frame] = envelope[frame] + best
        }

        val lastPeriodStart = (envelope.size - ceil(period).toInt()).coerceAtLeast(0)
        var beat = (lastPeriodStart..envelope.lastIndex).maxBy { scores[it] }
        val path = mutableListOf<Int>()
        while (beat >= 0) {
            path += beat
            beat = previous[beat]
        }
        path.reverse()
        return path
    }
}
