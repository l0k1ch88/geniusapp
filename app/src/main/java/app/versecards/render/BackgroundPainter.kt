package app.versecards.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.createBitmap
import app.versecards.model.Background
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Draws backgrounds in canvas coordinates. Blur is done in software on a quarter-resolution
 * working bitmap whose size depends only on the canvas size, so the preview (scaled canvas)
 * and the export (full-size bitmap) produce the same result.
 */
class BackgroundPainter {
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private data class BlurKey(val generation: Int, val src: Rect, val w: Int, val h: Int, val radius: Int)
    private var cachedSource: Bitmap? = null
    private var cachedKey: BlurKey? = null
    private var cachedBlur: Bitmap? = null

    fun drawSolid(canvas: Canvas, w: Int, h: Int, color: Long) {
        fillPaint.shader = null
        fillPaint.color = color.toInt()
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), fillPaint)
    }

    fun drawGradient(canvas: Canvas, w: Int, h: Int, g: Background.Gradient) {
        val rad = Math.toRadians(g.angleDegrees.toDouble())
        val cx = w / 2f
        val cy = h / 2f
        val half = (max(w, h) / 2f)
        val dx = (cos(rad) * half).toFloat()
        val dy = (sin(rad) * half).toFloat()
        fillPaint.shader = LinearGradient(cx - dx, cy - dy, cx + dx, cy + dy, g.startColor.toInt(), g.endColor.toInt(), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), fillPaint)
        fillPaint.shader = null
    }

    /** Source rectangle of [bitmap] that is visible on a [w]x[h] canvas ("cover" fit, then zoom and pan). */
    fun visibleSourceRect(bitmap: Bitmap, w: Int, h: Int, image: Background.Image): Rect {
        val bw = bitmap.width.toFloat()
        val bh = bitmap.height.toFloat()
        val cover = max(w / bw, h / bh) * image.zoom.coerceIn(1f, MAX_ZOOM)
        val visW = min(bw, w / cover)
        val visH = min(bh, h / cover)
        val cx = bw / 2f + image.offsetX.coerceIn(-1f, 1f) * (bw - visW) / 2f
        val cy = bh / 2f + image.offsetY.coerceIn(-1f, 1f) * (bh - visH) / 2f
        return Rect(
            (cx - visW / 2f).roundToInt().coerceAtLeast(0),
            (cy - visH / 2f).roundToInt().coerceAtLeast(0),
            (cx + visW / 2f).roundToInt().coerceAtMost(bitmap.width),
            (cy + visH / 2f).roundToInt().coerceAtMost(bitmap.height),
        )
    }

    fun drawImage(canvas: Canvas, w: Int, h: Int, bitmap: Bitmap, image: Background.Image, blur: Float) {
        val src = visibleSourceRect(bitmap, w, h, image)
        val dst = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val radiusCanvas = blur.coerceIn(0f, 1f) * 0.05f * min(w, h)
        if (radiusCanvas < 1f) {
            canvas.drawBitmap(bitmap, src, dst, bitmapPaint)
            return
        }
        val blurred = blurredRegion(bitmap, src, w, h, radiusCanvas)
        canvas.drawBitmap(blurred, null, dst, bitmapPaint)
    }

    private fun blurredRegion(bitmap: Bitmap, src: Rect, w: Int, h: Int, radiusCanvas: Float): Bitmap {
        val ww = max(1, w / WORK_DOWNSCALE)
        val wh = max(1, h / WORK_DOWNSCALE)
        val radius = max(1, (radiusCanvas / WORK_DOWNSCALE).roundToInt())
        val key = BlurKey(bitmap.generationId, Rect(src), ww, wh, radius)
        synchronized(this) {
            if (cachedSource === bitmap && key == cachedKey) cachedBlur?.let { if (!it.isRecycled) return it }
        }
        val work = createBitmap(ww, wh, Bitmap.Config.ARGB_8888)
        Canvas(work).drawBitmap(bitmap, src, Rect(0, 0, ww, wh), bitmapPaint)
        BoxBlur.blur(work, radius)
        synchronized(this) {
            cachedKey = key
            cachedSource = bitmap
            cachedBlur = work
        }
        return work
    }

    companion object {
        const val MAX_ZOOM = 4f
        private const val WORK_DOWNSCALE = 4
    }
}

/** Three-pass box blur (approximates a Gaussian) on a mutable ARGB_8888 bitmap. */
object BoxBlur {
    fun blur(bitmap: Bitmap, radius: Int) {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val tmp = IntArray(w * h)
        repeat(3) {
            pass(pixels, tmp, w, h, radius, horizontal = true)
            pass(tmp, pixels, w, h, radius, horizontal = false)
        }
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    private fun pass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val outer = if (horizontal) h else w
        val inner = if (horizontal) w else h
        val window = 2 * r + 1
        for (o in 0 until outer) {
            var sa = 0; var sr = 0; var sg = 0; var sb = 0
            fun idx(i: Int): Int {
                val c = i.coerceIn(0, inner - 1)
                return if (horizontal) o * w + c else c * w + o
            }
            for (i in -r..r) {
                val p = src[idx(i)]
                sa += p ushr 24; sr += (p shr 16) and 0xFF; sg += (p shr 8) and 0xFF; sb += p and 0xFF
            }
            for (i in 0 until inner) {
                dst[idx(i)] = ((sa / window) shl 24) or ((sr / window) shl 16) or ((sg / window) shl 8) or (sb / window)
                val add = src[idx(i + r + 1)]
                val rem = src[idx(i - r)]
                sa += (add ushr 24) - (rem ushr 24)
                sr += ((add shr 16) and 0xFF) - ((rem shr 16) and 0xFF)
                sg += ((add shr 8) and 0xFF) - ((rem shr 8) and 0xFF)
                sb += (add and 0xFF) - (rem and 0xFF)
            }
        }
    }
}
