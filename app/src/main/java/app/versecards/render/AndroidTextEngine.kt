package app.versecards.render

import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import app.versecards.model.CardStyle
import app.versecards.model.FontFamilyOption
import app.versecards.model.TextAlignment
import app.versecards.model.TextEffect

/**
 * Builds the StaticLayout used for both measuring (overflow detection) and drawing, so the
 * overflow check always agrees with what is rendered in the preview and the exported PNG.
 */
object AndroidTextEngine : TextMeasurer {
    private val typefaceCache = HashMap<Pair<FontFamilyOption, Int>, Typeface>()

    fun typeface(family: FontFamilyOption, weight: Int): Typeface = synchronized(typefaceCache) {
        typefaceCache.getOrPut(family to weight) {
            val base = when (family) {
                FontFamilyOption.SANS -> Typeface.SANS_SERIF
                FontFamilyOption.SANS_CONDENSED -> Typeface.create("sans-serif-condensed", Typeface.NORMAL)
                FontFamilyOption.SERIF -> Typeface.SERIF
                FontFamilyOption.MONO -> Typeface.MONOSPACE
            }
            Typeface.create(base, weight, false)
        }
    }

    fun textPaint(style: CardStyle, fontPx: Float): TextPaint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
        textSize = fontPx
        color = style.textColor.toInt()
        typeface = typeface(style.fontFamily, style.fontWeight.weight)
        isSubpixelText = true
        if (style.textEffect == TextEffect.SHADOW) {
            setShadowLayer(fontPx * 0.12f, 0f, fontPx * 0.04f, 0xCC000000.toInt())
        }
    }

    fun alignment(style: CardStyle): Layout.Alignment = when (style.textAlignment) {
        TextAlignment.START -> Layout.Alignment.ALIGN_NORMAL
        TextAlignment.CENTER -> Layout.Alignment.ALIGN_CENTER
        TextAlignment.END -> Layout.Alignment.ALIGN_OPPOSITE
    }

    fun buildLayout(text: String, style: CardStyle, widthPx: Int, fontPx: Float): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, textPaint(style, fontPx), widthPx.coerceAtLeast(1))
            .setAlignment(alignment(style))
            .setLineSpacing(0f, style.lineSpacing)
            .setIncludePad(false)
            .setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_HIGH_QUALITY)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
            .build()

    override fun measureHeight(text: String, style: CardStyle, widthPx: Int, fontPx: Float): Float =
        buildLayout(text, style, widthPx, fontPx).height.toFloat()
}
