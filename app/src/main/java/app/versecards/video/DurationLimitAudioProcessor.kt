package app.versecards.video

import androidx.annotation.OptIn
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import java.nio.ByteBuffer

/**
 * Passes decoded PCM through unchanged and drops everything after [maxDurationUs].
 *
 * Media3's clipping ends on a whole decoded buffer (about 100 ms for WAV), so the song excerpt
 * could run past the last video frame. This cuts it at the exact sample instead.
 */
@OptIn(UnstableApi::class)
class DurationLimitAudioProcessor(private val maxDurationUs: Long) : BaseAudioProcessor() {
    private var maxFrames = 0L
    private var framesWritten = 0L

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (!Util.isEncodingLinearPcm(inputAudioFormat.encoding)) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        maxFrames = framesFor(maxDurationUs, inputAudioFormat.sampleRate)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytesPerFrame = inputAudioFormat.bytesPerFrame
        val frames = inputBuffer.remaining() / bytesPerFrame
        val keep = (maxFrames - framesWritten).coerceIn(0L, frames.toLong()).toInt()
        val end = inputBuffer.limit()
        if (keep > 0) {
            val out = replaceOutputBuffer(keep * bytesPerFrame)
            inputBuffer.limit(inputBuffer.position() + keep * bytesPerFrame)
            out.put(inputBuffer)
            out.flip()
            framesWritten += keep
        }
        inputBuffer.limit(end)
        inputBuffer.position(end)
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        framesWritten = 0
    }

    override fun onReset() {
        maxFrames = 0
        framesWritten = 0
    }

    companion object {
        /** Number of whole sample frames that fit in [durationUs] at [sampleRate]. */
        fun framesFor(durationUs: Long, sampleRate: Int): Long =
            if (durationUs <= 0) 0 else durationUs * sampleRate / 1_000_000L
    }
}
