package app.versecards.video

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withTranslation
import app.versecards.model.AspectRatio
import app.versecards.model.Card
import app.versecards.model.Project
import app.versecards.model.VideoLayout
import app.versecards.model.VideoSettings
import app.versecards.model.VideoTransition
import app.versecards.render.BackgroundPainter
import app.versecards.render.CardRenderer

/**
 * Turns a project's cards and timeline into video frames using the same [CardRenderer] as the
 * card preview and PNG export, so the video shows exactly the designed cards.
 *
 * Layouts: FULL_FRAME renders cards at the project canvas size; SQUARE_IN_VERTICAL renders 1:1
 * cards centred in a 1080x1920 black frame. Cards are cached as bitmaps (a few at a time), so a
 * static card costs one render however long it stays on screen.
 */
class VideoFrameComposer(
    project: Project,
    private val timeline: Timeline,
    private val backgroundBitmap: Bitmap?,
) : VideoFrameSource {
    private val settings: VideoSettings = project.video
    /** The project as rendered: square cards for the vertical-letterbox layout. */
    private val cardProject: Project =
        if (settings.layout == VideoLayout.SQUARE_IN_VERTICAL) project.copy(aspectRatio = AspectRatio.SQUARE_1_1) else project
    private val cards: List<Card> = project.cards
    private val introCard = Card(id = "__intro__", lines = emptyList())

    private val cardW = cardProject.aspectRatio.widthPx
    private val cardH = cardProject.aspectRatio.heightPx
    override val width: Int = if (settings.layout == VideoLayout.SQUARE_IN_VERTICAL) VideoSettings.VIDEO_WIDTH else cardW
    override val height: Int = if (settings.layout == VideoLayout.SQUARE_IN_VERTICAL) VideoSettings.VIDEO_HEIGHT else cardH
    override val durationMs: Long = timeline.durationMs
    private val offsetX = (width - cardW) / 2f
    private val offsetY = (height - cardH) / 2f

    private val renderer = CardRenderer(BackgroundPainter())
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val alphaPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    /** LRU of rendered layers keyed by (card index, layer kind). */
    private val cache = object : LinkedHashMap<Pair<Int, Boolean>, Bitmap>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<Int, Boolean>, Bitmap>): Boolean {
            if (size > MAX_CACHED) { eldest.value.recycle(); return true }
            return false
        }
    }

    private fun cardAt(index: Int): Card = if (index < 0) introCard else cards[index]

    private fun zoomFor(segment: TimelineSegment, timeMs: Long): Float {
        if (!settings.slowZoom || segment.durationMs <= 0) return 1f
        val progress = ((timeMs - segment.startMs).toFloat() / segment.durationMs).coerceIn(0f, 1f)
        return 1f + SLOW_ZOOM_AMOUNT * progress
    }

    private fun transitionProgress(segIndex: Int, timeMs: Long): Float? {
        if (settings.transition != VideoTransition.CROSSFADE || segIndex <= 0) return null
        val seg = timeline.segments[segIndex]
        val elapsed = timeMs - seg.startMs
        if (elapsed >= settings.transitionMs) return null
        return (elapsed.toFloat() / settings.transitionMs).coerceIn(0f, 1f)
    }

    private fun segmentIndexAt(timeMs: Long): Int {
        val segs = timeline.segments
        if (segs.isEmpty()) return -1
        var idx = 0
        for (i in segs.indices) if (timeMs >= segs[i].startMs) idx = i
        return idx
    }

    override fun frameKey(timeMs: Long): Any {
        val si = segmentIndexAt(timeMs)
        if (si < 0) return "empty"
        val seg = timeline.segments[si]
        val fade = transitionProgress(si, timeMs)
        val frameStep = timeMs
        return when {
            settings.slowZoom -> "z$si:$frameStep"
            fade != null -> "f$si:$frameStep"
            else -> "c${seg.cardIndex}"
        }
    }

    override fun drawFrame(canvas: Canvas, timeMs: Long) {
        canvas.drawColor(Color.BLACK)
        val si = segmentIndexAt(timeMs)
        if (si < 0) return
        val seg = timeline.segments[si]
        val fade = transitionProgress(si, timeMs)
        canvas.withTranslation(offsetX, offsetY) {
            clipRect(0f, 0f, cardW.toFloat(), cardH.toFloat())
            if (fade != null) {
                val prev = timeline.segments[si - 1]
                drawCard(this, prev, timeMs, alpha = 255)
                drawCard(this, seg, timeMs, alpha = (fade * 255).toInt())
            } else {
                drawCard(this, seg, timeMs, alpha = 255)
            }
        }
    }

    private fun drawCard(canvas: Canvas, seg: TimelineSegment, timeMs: Long, alpha: Int) {
        val card = cardAt(seg.cardIndex)
        if (settings.slowZoom) {
            // Background is redrawn every frame with a growing zoom; text comes from a cached layer.
            if (alpha < 255) canvas.saveLayerAlpha(0f, 0f, cardW.toFloat(), cardH.toFloat(), alpha)
            renderer.drawBackground(canvas, cardProject, cardProject.styleFor(card), backgroundBitmap, zoomFor(seg, timeMs))
            canvas.drawBitmap(layer(seg.cardIndex, foregroundOnly = true), 0f, 0f, bitmapPaint)
            if (alpha < 255) canvas.restore()
        } else {
            alphaPaint.alpha = alpha
            canvas.drawBitmap(layer(seg.cardIndex, foregroundOnly = false), 0f, 0f, alphaPaint)
        }
    }

    private fun layer(index: Int, foregroundOnly: Boolean): Bitmap {
        val key = index to foregroundOnly
        cache[key]?.let { if (!it.isRecycled) return it }
        val bmp = createBitmap(cardW, cardH, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val card = cardAt(index)
        if (foregroundOnly) renderer.drawForeground(c, cardProject, card) else renderer.draw(c, cardProject, card, backgroundBitmap)
        cache[key] = bmp
        return bmp
    }

    override fun release() {
        cache.values.forEach { it.recycle() }
        cache.clear()
    }

    companion object {
        private const val MAX_CACHED = 3
        const val SLOW_ZOOM_AMOUNT = 0.08f
    }
}
