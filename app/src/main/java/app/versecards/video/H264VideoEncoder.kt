package app.versecards.video

import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

class VideoEncodingException(message: String, cause: Throwable? = null) : Exception(message, cause)

class H264VideoEncoder {
    suspend fun encode(source: VideoFrameSource, fps: Int, output: File, onProgress: (Float) -> Unit) = withContext(Dispatchers.Default) {
        require(fps > 0 && source.durationMs > 0 && source.width % 2 == 0 && source.height % 2 == 0)
        fun encoderFor(w: Int, h: Int) = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { info ->
            info.isEncoder && info.supportedTypes.any { it.equals(MIME, true) } && runCatching {
                val caps = info.getCapabilitiesForType(MIME)
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible in caps.colorFormats &&
                    caps.videoCapabilities?.isSizeSupported(w, h) == true
            }.getOrDefault(false)
        }
        var w = source.width
        var h = source.height
        val codecInfo = encoderFor(w, h) ?: run {
            val factor = 720.0 / minOf(w, h)
            if (factor >= 1) throw VideoEncodingException("This device cannot encode this video size.")
            w = (w * factor / 2).toInt() * 2
            h = (h * factor / 2).toInt() * 2
            encoderFor(w, h) ?: throw VideoEncodingException("This device cannot encode the video at 720p or full size.")
        }
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var bitmap: Bitmap? = null
        var muxerStarted = false
        var success = false
        try {
            output.parentFile?.mkdirs()
            val encoder = MediaCodec.createByCodecName(codecInfo.name).also { codec = it }
            val format = MediaFormat.createVideoFormat(MIME, w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT601_NTSC)
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                setInteger(MediaFormat.KEY_BIT_RATE, 8_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            val writer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also { muxer = it }
            val image = createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bitmap = it }
            val canvas = Canvas(image).apply { scale(w.toFloat() / source.width, h.toFloat() / source.height) }
            val pixels = IntArray(w * h)
            val y = ByteArray(w * h)
            val u = ByteArray(w * h / 4)
            val v = ByteArray(w * h / 4)
            val count = (source.durationMs * fps + 999) / 1000
            var submitted = 0L
            var inputEnded = false
            var outputEnded = false
            var previousKey: Any? = null
            var track = -1
            val info = MediaCodec.BufferInfo()
            while (!outputEnded) {
                coroutineContext.ensureActive()
                if (!inputEnded) {
                    val index = encoder.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        if (submitted >= count) {
                            encoder.queueInputBuffer(index, 0, 0, submitted * 1_000_000 / fps, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            val time = submitted * 1000 / fps
                            val key = source.frameKey(time)
                            if (submitted == 0L || key != previousKey) {
                                source.drawFrame(canvas, time)
                                image.getPixels(pixels, 0, w, 0, 0, w, h)
                                convert(pixels, w, h, y, u, v)
                                previousKey = key
                            }
                            val input = encoder.getInputImage(index) ?: throw VideoEncodingException("The video encoder cannot accept YUV images.")
                            try {
                                writePlane(input.planes[0], y, w, h)
                                writePlane(input.planes[1], u, w / 2, h / 2)
                                writePlane(input.planes[2], v, w / 2, h / 2)
                            } finally { input.close() }
                            encoder.queueInputBuffer(index, 0, w * h * 3 / 2, submitted * 1_000_000 / fps, 0)
                            submitted++
                            onProgress(submitted.toFloat() / count)
                        }
                    }
                }
                when (val index = encoder.dequeueOutputBuffer(info, 10_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        check(!muxerStarted)
                        track = writer.addTrack(encoder.outputFormat)
                        writer.start(); muxerStarted = true
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    else -> if (index >= 0) {
                        val buffer = encoder.getOutputBuffer(index) ?: error("Missing encoder output")
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0) {
                            check(muxerStarted)
                            buffer.position(info.offset); buffer.limit(info.offset + info.size)
                            writer.writeSampleData(track, buffer, info)
                        }
                        outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        encoder.releaseOutputBuffer(index, false)
                    }
                }
            }
            writer.stop()
            muxerStarted = false
            success = true
        } finally {
            bitmap?.recycle()
            runCatching { codec?.stop() }; codec?.release()
            if (muxerStarted) runCatching { muxer?.stop() }
            muxer?.release()
            if (!success) output.delete()
        }
    }

    private fun writePlane(plane: android.media.Image.Plane, data: ByteArray, width: Int, height: Int) {
        val buffer = plane.buffer
        val base = buffer.position()
        val stride = plane.rowStride
        val step = plane.pixelStride
        for (row in 0 until height) {
            val offset = base + row * stride
            if (step == 1) {
                buffer.position(offset)
                buffer.put(data, row * width, width)
            } else {
                for (col in 0 until width) buffer.put(offset + col * step, data[row * width + col])
            }
        }
    }

    private fun convert(pixels: IntArray, width: Int, height: Int, y: ByteArray, u: ByteArray, v: ByteArray) {
        for (row in 0 until height) for (col in 0 until width) {
            val p = pixels[row * width + col]
            val r = p shr 16 and 255; val g = p shr 8 and 255; val b = p and 255
            y[row * width + col] = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).coerceIn(0, 255).toByte()
            if (row % 2 == 0 && col % 2 == 0) {
                val i = row / 2 * (width / 2) + col / 2
                u[i] = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).coerceIn(0, 255).toByte()
                v[i] = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).coerceIn(0, 255).toByte()
            }
        }
    }

    companion object { private const val MIME = "video/avc" }
}
