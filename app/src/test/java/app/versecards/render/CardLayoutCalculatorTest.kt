package app.versecards.render

import app.versecards.model.AspectRatio
import app.versecards.model.CardStyle
import app.versecards.model.GuideSettings
import app.versecards.model.LabelPosition
import app.versecards.model.TextEffect
import app.versecards.model.VerticalPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

class CardLayoutCalculatorTest {
    /** Monospace fake: char width = 0.6 * font; each '\n' line wraps independently. */
    private val measurer = object : TextMeasurer {
        override fun measureHeight(text: String, style: CardStyle, widthPx: Int, fontPx: Float): Float {
            val perRow = max(1, floor(widthPx / (fontPx * 0.6f)).toInt())
            val rows = text.split('\n').sumOf { max(1, ceil(it.length / perRow.toFloat()).toInt()) }
            return rows * fontPx * style.lineSpacing
        }
    }

    private val plain = CardStyle(textEffect = TextEffect.NONE)
    /** Margins whose text area lies inside the default guide box (guides: l .04, r .15, t .10, b .20). */
    private val fitsGuides = plain.copy(marginLeft = 0.08f, marginRight = 0.16f, marginTop = 0.12f, marginBottom = 0.2f)

    private fun calc(
        text: String = "Short line",
        style: CardStyle = plain,
        aspect: AspectRatio = AspectRatio.PORTRAIT_9_16,
        label: String? = null,
        guides: GuideSettings? = null,
    ) = CardLayoutCalculator.calculate(text, style, aspect, label, guides, measurer)

    @Test fun bandReservesBottomAndSuppressesClassicLabel() {
        val band = calc(style = CardStyle.BAND_PRESET.copy(showLabel = true), label = "Song")
        assertNull(band.labelBox)
        assertTrue(band.lyricsArea.bottom < band.bandBox!!.top)
        val classic = calc(style = plain.copy(showLabel = true), label = "Song")
        assertNull(classic.bandBox)
        assertNotNull(classic.labelBox)
    }

    @Test fun shortTextFits() {
        val l = calc()
        assertFalse(l.overflow)
        assertTrue(l.requiredHeight <= l.availableHeight)
    }

    @Test fun manyLinesOverflow() {
        assertTrue(calc(text = (1..40).joinToString("\n") { "line $it" }).overflow)
    }

    @Test fun longWrappingLineOverflows() {
        assertTrue(calc(text = "x".repeat(3000)).overflow)
    }

    @Test fun largerFontCausesOverflow() {
        val text = (1..12).joinToString("\n") { "some lyric line $it" }
        assertFalse(calc(text = text, style = plain.copy(fontSizePx = 40f)).overflow)
        assertTrue(calc(text = text, style = plain.copy(fontSizePx = 160f)).overflow)
    }

    @Test fun biggerMarginsCauseOverflow() {
        val text = (1..14).joinToString("\n") { "lyric $it" }
        assertFalse(calc(text = text).overflow)
        val tight = plain.copy(marginTop = 0.4f, marginBottom = 0.4f)
        assertTrue(calc(text = text, style = tight).overflow)
    }

    @Test fun wideMarginsNarrowTheLayoutAndWrapMore() {
        val text = "a fairly long lyric line that wraps when narrow"
        val narrow = calc(text = text, style = plain.copy(marginLeft = 0.4f, marginRight = 0.4f))
        val wide = calc(text = text)
        assertTrue(narrow.requiredHeight > wide.requiredHeight)
    }

    @Test fun labelReservesSpace() {
        val without = calc(label = null)
        val with = calc(label = "Song")
        assertTrue(with.availableHeight < without.availableHeight)
        assertNotNull(with.labelBox)
        assertNull(without.labelBox)
        assertEquals(without.textArea, with.textArea)
    }

    @Test fun labelIgnoredWhenDisabledOrBlank() {
        val base = calc(label = null).availableHeight
        assertEquals(base, calc(label = "Song", style = plain.copy(showLabel = false)).availableHeight, 0.01f)
        assertEquals(base, calc(label = "  ").availableHeight, 0.01f)
    }

    @Test fun labelPositionTopMovesLyricsDown() {
        val top = calc(label = "Song", style = plain.copy(labelPosition = LabelPosition.TOP))
        val bottom = calc(label = "Song", style = plain.copy(labelPosition = LabelPosition.BOTTOM))
        assertTrue(top.lyricsArea.top > bottom.lyricsArea.top)
        assertEquals(top.availableHeight, bottom.availableHeight, 0.01f)
    }

    @Test fun labelPushesBorderlineTextIntoOverflow() {
        // find a line count that fits without a label but not with one
        var found = false
        for (n in 1..60) {
            val text = (1..n).joinToString("\n") { "l" }
            val a = calc(text = text, label = null).overflow
            val b = calc(text = text, label = "Song").overflow
            if (!a && b) found = true
            assertFalse("label must never reduce overflow", a && !b)
        }
        assertTrue(found)
    }

    @Test fun textAreaPortrait() {
        val l = calc(aspect = AspectRatio.PORTRAIT_9_16)
        assertEquals(1080, l.canvasWidth)
        assertEquals(1920, l.canvasHeight)
        assertBox(Box(1080 * 0.08f, 1920 * 0.12f, 1080 * 0.83f, 1920 * 0.78f), l.textArea)
    }

    @Test fun textAreaSquare() {
        val l = calc(aspect = AspectRatio.SQUARE_1_1)
        assertBox(Box(1080 * 0.08f, 1080 * 0.12f, 1080 * 0.83f, 1080 * 0.78f), l.textArea)
        assertEquals(1f, l.scale, 0f)
    }

    @Test fun textAreaLandscape() {
        val l = calc(aspect = AspectRatio.LANDSCAPE_16_9)
        assertBox(Box(1920 * 0.08f, 1080 * 0.12f, 1920 * 0.83f, 1080 * 0.78f), l.textArea)
        assertEquals(1080f * 0.66f, l.textArea.height, 0.01f)
    }

    @Test fun fontScalesWithShortSideOnlySoAllRatiosMatch() {
        for (ar in AspectRatio.values()) assertEquals(66f, calc(aspect = ar).fontPx, 0.001f)
    }

    @Test fun textAreaUsesCustomMargins() {
        val l = calc(style = plain.copy(marginLeft = 0.1f, marginRight = 0.2f, marginTop = 0.05f, marginBottom = 0.3f), aspect = AspectRatio.SQUARE_1_1)
        assertBox(Box(108f, 54f, 864f, 756f), l.textArea)
    }

    @Test fun textAreaNarrowerThanOneCharacterIsOverflow() {
        val l = calc(text = "a", style = plain.copy(marginLeft = 0.4f, marginRight = 0.4f, fontSizePx = 160f), aspect = AspectRatio.SQUARE_1_1)
        // 1080 * 0.2 = 216 px wide, but make it narrower than a glyph via padding
        val panel = calc(text = "a", style = plain.copy(marginLeft = 0.4f, marginRight = 0.4f, fontSizePx = 160f, textEffect = TextEffect.PANEL), aspect = AspectRatio.SQUARE_1_1)
        assertTrue(panel.overflow)
        assertFalse(l.overflow)
    }

    @Test fun tooNarrowOverflowIsNeverAnOutsideGuidesWarning() {
        val panel = calc(
            text = "a",
            style = plain.copy(marginLeft = 0.4f, marginRight = 0.4f, fontSizePx = 160f, textEffect = TextEffect.PANEL),
            aspect = AspectRatio.SQUARE_1_1,
            guides = GuideSettings(),
        )
        assertTrue(panel.overflow)
        assertFalse(panel.outsideGuides)
    }

    @Test fun paddingAddsToRequiredHeight() {
        val a = calc(style = plain)
        val b = calc(style = plain.copy(textEffect = TextEffect.PANEL))
        assertTrue(b.requiredHeight > a.requiredHeight)
        assertTrue(b.paddingH > 0f && b.paddingV > 0f)
    }

    @Test fun outsideGuidesWhenBlockExceedsGuideBox() {
        val style = fitsGuides.copy(verticalPlacement = VerticalPlacement.BOTTOM, marginBottom = 0.1f)
        val l = calc(style = style, guides = GuideSettings(enabled = true))
        assertFalse(l.overflow)
        assertTrue(l.outsideGuides)
    }

    @Test fun insideGuidesWhenBlockFitsGuideBox() {
        val l = calc(style = fitsGuides, guides = GuideSettings(enabled = true))
        assertFalse(l.overflow)
        assertFalse(l.outsideGuides)
    }

    @Test fun neverOutsideGuidesWhenGuidesDisabledOrNull() {
        val bottom = fitsGuides.copy(verticalPlacement = VerticalPlacement.BOTTOM, marginBottom = 0.1f)
        assertTrue(calc(style = bottom, guides = GuideSettings(enabled = true)).outsideGuides)
        assertFalse(calc(style = bottom, guides = GuideSettings(enabled = false)).outsideGuides)
        assertFalse(calc(style = bottom, guides = null).outsideGuides)
    }

    @Test fun guideBoxFromFractions() {
        val g = GuideSettings(top = 0.1f, bottom = 0.2f, left = 0.05f, right = 0.15f)
        val b = CardLayoutCalculator.guideBox(AspectRatio.SQUARE_1_1, g)
        assertEquals(Box(54f, 108f, 918f, 864f), b)
    }

    @Test fun boxContainsHonoursTolerance() {
        val outer = Box(0f, 0f, 10f, 10f)
        assertTrue(outer.contains(Box(0f, 0f, 10.4f, 10f)))
        assertFalse(outer.contains(Box(0f, 0f, 11f, 10f)))
    }

    private fun assertBox(expected: Box, actual: Box) {
        assertEquals(expected.left, actual.left, 0.01f)
        assertEquals(expected.top, actual.top, 0.01f)
        assertEquals(expected.right, actual.right, 0.01f)
        assertEquals(expected.bottom, actual.bottom, 0.01f)
    }
}
