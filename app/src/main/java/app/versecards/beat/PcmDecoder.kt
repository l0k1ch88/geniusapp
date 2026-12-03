package app.versecards.beat

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

interface PcmSource {
    /** Streams mono samples. The sink receives a buffer and the number of valid samples at its start. */
    suspend fun decodeMono(file: File, sampleRate: Int, sink: (FloatArray, Int) -> Unit, onProgress: (Float) -> Unit)
}

class MediaCodecPcmSource : PcmSource {
    override suspend fun decodeMono(
        file: File,
        sampleRate: Int,
        sink: (FloatArray, Int) -> Unit,
        onProgress: (Float) -> Unit,
    ) {
        require(sampleRate > 0)
        currentCoroutineContext().ensureActive()
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            for (track in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(track)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("audio/")) continue
                extractor.selectTrack(track)
                val codec = try {
                    MediaCodec.createDecoderByType(mime)
                } catch (e: IllegalArgumentException) {
                    unsupported(e)
                }
                try {
                    try {
                        codec.configure(format, null, null, 0)
                    } catch (e: IllegalArgumentException) {
                        unsupported(e)
                    }
                    codec.start()
                    val durationUs = format.getLong(MediaFormat.KEY_DURATION, 0L)
                    decode(extractor, codec, durationUs, sampleRate, sink, onProgress)
                    return
                } finally {
                    codec.release()
                }
            }
            unsupported()
        } catch (e: IOException) {
            unsupported(e)
        } catch (e: MediaCodec.CodecException) {
            unsupported(e)
        } finally {
            extractor.release()
        }
    }

    private suspend fun decode(
        extractor: MediaExtractor,
        codec: MediaCodec,
        durationUs: Long,
        sampleRate: Int,
        sink: (FloatArray, Int) -> Unit,
        onProgress: (Float) -> Unit,
    ) {
        val context = currentCoroutineContext()
        val cancellableSink = { samples: FloatArray, count: Int ->
            context.ensureActive()
            sink(samples, count)
            context.ensureActive()
        }
        var inputEnded = false
        var outputEnded = false
        var format: PcmFormat? = null
        var resampler: MonoResampler? = null
        var progress = 0f
        val info = MediaCodec.BufferInfo()
        onProgress(progress)
        while (!outputEnded) {
            context.ensureActive()
            if (!inputEnded) inputEnded = queueInput(extractor, codec)
            val index = codec.dequeueOutputBuffer(info, POLL_US)
            when {
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> format = PcmFormat(codec.outputFormat)
                index >= 0 -> {
                    try {
                        if (info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            val pcm = format ?: PcmFormat(codec.getOutputFormat(index)).also { format = it }
                            val converter = resampler?.takeIf { it.inputRate == pcm.sampleRate }
                                ?: MonoResampler(pcm.sampleRate, sampleRate, cancellableSink).also {
                                    resampler?.finish()
                                    resampler = it
                                }
                            val buffer = codec.getOutputBuffer(index) ?: unsupported()
                            pcm.consume(buffer.order(ByteOrder.nativeOrder()), converter)
                            if (durationUs > 0) {
                                val fraction = (info.presentationTimeUs.toDouble() / durationUs).toFloat().coerceIn(0f, 1f)
                                if (fraction > progress) {
                                    progress = fraction
                                    onProgress(progress)
                                }
                            }
                        }
                    } finally {
                        codec.releaseOutputBuffer(index, false)
                    }
                    outputEnded = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                }
            }
        }
        context.ensureActive()
        resampler?.finish()
        if (progress < 1f) onProgress(1f)
    }

    private fun queueInput(extractor: MediaExtractor, codec: MediaCodec): Boolean {
        val index = codec.dequeueInputBuffer(POLL_US)
        if (index < 0) return false
        val input = codec.getInputBuffer(index) ?: unsupported()
        val size = extractor.readSampleData(input, 0)
        if (size < 0) {
            codec.queueInputBuffer(index, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            return true
        }
        val flags = extractor.sampleFlags
        if ((flags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED) != 0) unsupported()
        val codecFlags = if ((flags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0) MediaCodec.BUFFER_FLAG_PARTIAL_FRAME else 0
        codec.queueInputBuffer(index, 0, size, extractor.sampleTime, codecFlags)
        extractor.advance()
        return false
    }

    private class PcmFormat(format: MediaFormat) {
        val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE, 0)
        private val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT, 0)
        private val isFloat = when (format.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)) {
            AudioFormat.ENCODING_PCM_FLOAT -> true
            AudioFormat.ENCODING_PCM_16BIT -> false
            else -> unsupported()
        }
        private val frameBytes = channels * if (isFloat) Float.SIZE_BYTES else Short.SIZE_BYTES

        init {
            if (sampleRate <= 0 || channels <= 0) unsupported()
        }

        fun consume(buffer: ByteBuffer, converter: MonoResampler) {
            if (buffer.remaining() % frameBytes != 0) unsupported()
            while (buffer.hasRemaining()) {
                var sum = 0f
                repeat(channels) { sum += if (isFloat) buffer.float else buffer.short / 32768f }
                converter.accept(sum / channels)
            }
        }
    }

    private class MonoResampler(val inputRate: Int, private val outputRate: Int, private val sink: (FloatArray, Int) -> Unit) {
        private val chunk = FloatArray(8192)
        private var count = 0
        private var previous = 0f
        // Positions use integer units of 1 / (inputRate * outputRate) seconds across codec buffers.
        private var inputPosition = -outputRate.toLong()
        private var outputPosition = 0L

        fun accept(sample: Float) {
            val start = inputPosition
            inputPosition += outputRate
            while (outputPosition <= inputPosition) {
                val fraction = (outputPosition - start).toFloat() / outputRate
                emit(previous + (sample - previous) * fraction)
            }
            previous = sample
        }

        fun finish() {
            // Hold the last sample through its frame, where no next sample exists to interpolate toward.
            while (outputPosition < inputPosition + outputRate) emit(previous)
            flush()
        }

        private fun emit(sample: Float) {
            chunk[count++] = sample
            outputPosition += inputRate
            if (count == chunk.size) flush()
        }

        private fun flush() {
            if (count == 0) return
            sink(chunk, count)
            count = 0
        }
    }

    private companion object {
        const val POLL_US = 10_000L

        fun unsupported(cause: Exception? = null): Nothing =
            throw IllegalStateException("This audio format can't be analysed", cause)
    }
}
