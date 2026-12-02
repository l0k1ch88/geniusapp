package app.versecards.render

import app.versecards.model.AspectRatio
import app.versecards.model.CardStyle
import app.versecards.model.CardTemplate
import app.versecards.model.GuideSettings
import app.versecards.model.LabelPosition
import app.versecards.model.TextEffect
import app.versecards.model.VerticalPlacement
import kotlin.math.max
import kotlin.math.min

/** Axis-aligned rectangle in canvas pixels. */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    fun contains(other: Box, tolerance: Float = 0.5f): Boolean =
        other.left >= left - tolerance && other.top >= top - tolerance &&
            other.right <= right + tolerance && other.bottom <= bottom + tolerance
}

/** Measures wrapped text. The Android implementation uses StaticLayout, tests use a fake. */
interface TextMeasurer {
    /** Height in px of [text] laid out at [widthPx] with the given style and font size. */
    fun measureHeight(text: String, style: CardStyle, widthPx: Int, fontPx: Float): Float
}

/** Everything the renderer needs to place a card's content, plus overflow diagnostics. */
data class CardLayout(
    val canvasWidth: Int,
    val canvasHeight: Int,
    /** Multiplier from style px (1080 short side) to canvas px. */
    val scale: Float,
    val fontPx: Float,
    /** Region the user assigned to text (canvas minus margins). */
    val textArea: Box,
    /** Part of [textArea] available to lyrics after reserving space for the label. */
    val lyricsArea: Box,
    /** Where the text block, including highlight/panel padding, is drawn. */
    val blockBox: Box,
    /** Width given to the text layout (block width minus horizontal padding). */
    val layoutWidth: Int,
    val paddingH: Float,
    val paddingV: Float,
    val labelBox: Box?,
    val labelFontPx: Float,
    val requiredHeight: Float,
    val availableHeight: Float,
    /** Text block is taller than the space available, or the text area is too narrow to lay out text. */
    val overflow: Boolean,
    /** Text block extends outside the safe-area guides (advisory only, does not block export). */
    val outsideGuides: Boolean,
    /** BAND template: the solid band along the bottom edge; null for CLASSIC. */
    val bandBox: Box? = null,
    val bandFontPx: Float = 0f,
)

object CardLayoutCalculator {
    const val REFERENCE_SHORT_SIDE = 1080f
    const val LABEL_FONT_PX = 30f
    private const val LABEL_GAP_PX = 28f
    private const val LABEL_HEIGHT_FACTOR = 1.9f
    const val BAND_HEIGHT_PX = 150f
    const val BAND_FONT_PX = 28f
    private const val BAND_GAP_PX = 30f

    fun paddingFor(effect: TextEffect, fontPx: Float): Pair<Float, Float> = when (effect) {
        TextEffect.HIGHLIGHT -> fontPx * 0.30f to fontPx * 0.10f
        TextEffect.PANEL -> fontPx * 0.60f to fontPx * 0.55f
        TextEffect.NONE, TextEffect.SHADOW -> 0f to 0f
    }

    fun guideBox(aspect: AspectRatio, guides: GuideSettings): Box = Box(
        left = aspect.widthPx * guides.left,
        top = aspect.heightPx * guides.top,
        right = aspect.widthPx * (1f - guides.right),
        bottom = aspect.heightPx * (1f - guides.bottom),
    )

    fun calculate(
        text: String,
        style: CardStyle,
        aspect: AspectRatio,
        label: String?,
        guides: GuideSettings?,
        measurer: TextMeasurer,
    ): CardLayout {
        val w = aspect.widthPx
        val h = aspect.heightPx
        val scale = min(w, h) / REFERENCE_SHORT_SIDE
        val fontPx = style.fontSizePx * scale

        val isBand = style.template == CardTemplate.BAND
        val bandBox = if (isBand) Box(0f, h - BAND_HEIGHT_PX * scale, w.toFloat(), h.toFloat()) else null
        val marginBottomPx = h * style.marginBottom.coerceIn(0f, CardStyle.MAX_MARGIN)
        val textArea = Box(
            left = w * style.marginLeft.coerceIn(0f, CardStyle.MAX_MARGIN),
            top = h * style.marginTop.coerceIn(0f, CardStyle.MAX_MARGIN),
            right = w * (1f - style.marginRight.coerceIn(0f, CardStyle.MAX_MARGIN)),
            // In BAND mode the lyrics sit above the band; the bottom margin adds extra space above it.
            bottom = if (bandBox != null) bandBox.top - BAND_GAP_PX * scale - marginBottomPx else h - marginBottomPx,
        )

        // The band carries the song metadata, so the separate label is not drawn in BAND mode.
        val showLabel = !isBand && style.showLabel && !label.isNullOrBlank()
        val labelFontPx = LABEL_FONT_PX * scale
        val labelHeight = labelFontPx * LABEL_HEIGHT_FACTOR
        val gap = LABEL_GAP_PX * scale
        val labelBox: Box?
        val lyricsArea: Box
        if (showLabel) {
            if (style.labelPosition == LabelPosition.BOTTOM) {
                labelBox = Box(textArea.left, textArea.bottom - labelHeight, textArea.right, textArea.bottom)
                lyricsArea = textArea.copy(bottom = labelBox.top - gap)
            } else {
                labelBox = Box(textArea.left, textArea.top, textArea.right, textArea.top + labelHeight)
                lyricsArea = textArea.copy(top = labelBox.bottom + gap)
            }
        } else {
            labelBox = null
            lyricsArea = textArea
        }

        val (padH, padV) = paddingFor(style.textEffect, fontPx)
        val layoutWidth = (lyricsArea.width - 2 * padH).toInt()
        val tooNarrow = layoutWidth < fontPx
        val textHeight = if (layoutWidth > 0) measurer.measureHeight(text, style, layoutWidth, fontPx) else Float.MAX_VALUE
        val requiredHeight = if (tooNarrow) Float.MAX_VALUE else textHeight + 2 * padV
        val availableHeight = max(0f, lyricsArea.height)
        val overflow = tooNarrow || requiredHeight > availableHeight + 0.5f

        val blockHeight = if (tooNarrow) availableHeight else requiredHeight
        val blockTop = when (style.verticalPlacement) {
            VerticalPlacement.TOP -> lyricsArea.top
            VerticalPlacement.CENTER -> lyricsArea.top + (availableHeight - blockHeight) / 2f
            VerticalPlacement.BOTTOM -> lyricsArea.bottom - blockHeight
        }.let { top -> if (overflow) lyricsArea.top else top } // overflowing text starts at the area top so the excess is visible below
        val blockBox = Box(lyricsArea.left, blockTop, lyricsArea.right, blockTop + blockHeight)

        // Guides model vertical short-video overlays, so they only apply to the 9:16 canvas.
        val outsideGuides = guides != null && guides.enabled && !overflow && aspect == AspectRatio.PORTRAIT_9_16 &&
            !guideBox(aspect, guides).contains(blockBox)

        return CardLayout(
            canvasWidth = w,
            canvasHeight = h,
            scale = scale,
            fontPx = fontPx,
            textArea = textArea,
            lyricsArea = lyricsArea,
            blockBox = blockBox,
            layoutWidth = max(layoutWidth, 1),
            paddingH = padH,
            paddingV = padV,
            labelBox = labelBox,
            labelFontPx = labelFontPx,
            requiredHeight = requiredHeight,
            availableHeight = availableHeight,
            overflow = overflow,
            outsideGuides = outsideGuides,
            bandBox = bandBox,
            bandFontPx = BAND_FONT_PX * scale,
        )
    }
}
