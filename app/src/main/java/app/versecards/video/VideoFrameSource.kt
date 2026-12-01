package app.versecards.video

import android.graphics.Canvas

/**
 * Supplies the frames of a video. The encoder calls [frameKey] for every frame and only calls
 * [drawFrame] when the key differs from the previous frame's, so static stretches are cheap.
 */
interface VideoFrameSource {
    val width: Int
    val height: Int
    val durationMs: Long

    /** Equal keys mean the frames are pixel-identical. */
    fun frameKey(timeMs: Long): Any

    /** Draws the frame at [timeMs] onto [canvas], which is exactly [width]x[height] and must be fully covered. */
    fun drawFrame(canvas: Canvas, timeMs: Long)

    /** Frees cached bitmaps. */
    fun release() {}
}
