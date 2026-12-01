package app.versecards.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.text.TextPaint
import android.text.TextUtils
import app.versecards.model.Background
import app.versecards.model.Card
import app.versecards.model.CardStyle
import app.versecards.model.Project
import app.versecards.model.TextAlignment
import app.versecards.model.TextEffect

/**
 * Draws one card in canvas pixel coordinates (the export size, e.g. 1080x1920).
 * The preview calls this with a scaled canvas; the exporter with a full-size bitmap canvas.
 * Text is never clipped to the text area or shrunk: overflow is reported, not hidden.
 */
class CardRenderer(private val backgroundPainter: BackgroundPainter = BackgroundPainter()) {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun layoutFor(project: Project, card: Card): CardLayout =
        CardLayoutCalculator.calculate(
            text = card.text,
            style = project.styleFor(card),
            aspect = project.aspectRatio,
            label = project.labelText,
            guides = project.guides,
            measurer = AndroidTextEngine,
        )

    /**
     * @param backgroundBitmap decoded image for an image background, or null when it is missing
     *   (the image's fallback colour is drawn instead).
     */
    fun draw(canvas: Canvas, project: Project, card: Card, backgroundBitmap: Bitmap?) {
        val style = project.styleFor(card)
        val layout = layoutFor(project, card)
        val w = layout.canvasWidth
        val h = layout.canvasHeight

        when (val bg = project.background) {
            is Background.Solid -> backgroundPainter.drawSolid(canvas, w, h, bg.color)
            is Background.Gradient -> backgroundPainter.drawGradient(canvas, w, h, bg)
            is Background.Image ->
                if (backgroundBitmap != null && !backgroundBitmap.isRecycled) {
                    backgroundPainter.drawImage(canvas, w, h, backgroundBitmap, bg, style.backgroundBlur)
                } else {
                    backgroundPainter.drawSolid(canvas, w, h, bg.fallbackColor)
                }
        }
        if (style.backgroundDim > 0f) {
            fillPaint.color = (((style.backgroundDim.coerceIn(0f, 1f) * 255).toInt()) shl 24)
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), fillPaint)
        }

        drawText(canvas, card.text, style, layout)
        if (layout.labelBox != null) drawLabel(canvas, project, style, layout)
    }

    private fun drawText(canvas: Canvas, text: String, style: CardStyle, layout: CardLayout) {
        if (text.isEmpty()) return
        val staticLayout = AndroidTextEngine.buildLayout(text, style, layout.layoutWidth, layout.fontPx)
        val textLeft = layout.blockBox.left + layout.paddingH
        val textTop = layout.blockBox.top + layout.paddingV

        when (style.textEffect) {
            TextEffect.PANEL -> {
                fillPaint.color = withAlpha(style.effectColor, style.panelOpacity)
                val textBottom = textTop + staticLayout.height + layout.paddingV
                val radius = layout.fontPx * 0.25f
                canvas.drawRoundRect(layout.blockBox.left, layout.blockBox.top, layout.blockBox.right, textBottom, radius, radius, fillPaint)
            }
            TextEffect.HIGHLIGHT -> {
                fillPaint.color = style.effectColor.toInt()
                val metrics = staticLayout.paint.fontMetrics
                for (i in 0 until staticLayout.lineCount) {
                    val lineStart = staticLayout.getLineStart(i)
                    val lineEnd = staticLayout.getLineEnd(i)
                    if (text.substring(lineStart, lineEnd).isBlank()) continue
                    val left = textLeft + staticLayout.getLineLeft(i) - layout.paddingH
                    val right = textLeft + staticLayout.getLineLeft(i) + staticLayout.getLineWidth(i) + layout.paddingH
                    // Bars span the glyphs (ascent..descent) plus padding, so line spacing reads as a gap between bars.
                    val baseline = textTop + staticLayout.getLineBaseline(i)
                    val top = baseline + metrics.ascent - layout.paddingV
                    val bottom = baseline + metrics.descent + layout.paddingV
                    canvas.drawRect(left, top, right, bottom, fillPaint)
                }
            }
            TextEffect.NONE, TextEffect.SHADOW -> Unit
        }

        canvas.save()
        canvas.translate(textLeft, textTop)
        staticLayout.draw(canvas)
        canvas.restore()
    }

    /**
     * Song label: title in bold, artist in regular weight, set apart by spacing alone, on one line.
     * The label is metadata, not lyrics, so an over-long title/artist is ellipsized (artist first).
     */
    private fun drawLabel(canvas: Canvas, project: Project, style: CardStyle, layout: CardLayout) {
        val box = layout.labelBox ?: return
        fun paint(weight: Int, alpha: Float) = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
            textSize = layout.labelFontPx
            color = withAlpha(style.labelColor, alpha * ((style.labelColor ushr 24) and 0xFF) / 255f)
            typeface = AndroidTextEngine.typeface(style.fontFamily, weight)
            if (style.textEffect != TextEffect.PANEL) setShadowLayer(layout.labelFontPx * 0.25f, 0f, 0f, 0x99000000.toInt())
        }
        val titlePaint = paint(700, 1f)
        val artistPaint = paint(400, 0.85f)
        val gap = layout.labelFontPx * 0.7f
        var title = project.title.trim()
        var artist = project.artist.trim()
        if (title.isEmpty()) { title = artist; artist = "" }
        title = TextUtils.ellipsize(title, titlePaint, box.width, TextUtils.TruncateAt.END).toString()
        val titleWidth = titlePaint.measureText(title)
        val artistRoom = box.width - titleWidth - gap
        artist = if (artist.isEmpty() || artistRoom < layout.labelFontPx * 2f) "" else
            TextUtils.ellipsize(artist, artistPaint, artistRoom, TextUtils.TruncateAt.END).toString()
        val total = titleWidth + if (artist.isEmpty()) 0f else gap + artistPaint.measureText(artist)
        val x = when (style.textAlignment) {
            TextAlignment.START -> box.left
            TextAlignment.CENTER -> box.left + (box.width - total) / 2f
            TextAlignment.END -> box.right - total
        }
        val barWidth = layout.labelFontPx * 1.6f
        val barHeight = layout.labelFontPx * 0.16f
        val barX = when (style.textAlignment) {
            TextAlignment.START -> box.left
            TextAlignment.CENTER -> box.left + (box.width - barWidth) / 2f
            TextAlignment.END -> box.right - barWidth
        }
        fillPaint.color = style.labelColor.toInt()
        canvas.drawRect(barX, box.top, barX + barWidth, box.top + barHeight, fillPaint)
        val baseline = box.bottom - titlePaint.descent()
        canvas.drawText(title, x, baseline, titlePaint)
        if (artist.isNotEmpty()) canvas.drawText(artist, x + titleWidth + gap, baseline, artistPaint)
    }

    private fun withAlpha(color: Long, alpha: Float): Int =
        (((alpha.coerceIn(0f, 1f) * 255).toInt()) shl 24) or (color.toInt() and 0x00FFFFFF)
}
