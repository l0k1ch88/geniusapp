package app.versecards.render

import app.versecards.model.AspectRatio
import app.versecards.model.Card
import app.versecards.model.CardStyle
import app.versecards.model.GuideSettings
import app.versecards.model.Project
import app.versecards.model.TextEffect
import app.versecards.model.VerticalPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ceil

class CardAnalyzerTest {
    private val measurer = object : TextMeasurer {
        override fun measureHeight(text: String, style: CardStyle, widthPx: Int, fontPx: Float): Float {
            val charsPerRow = (widthPx / (fontPx * 0.6f)).toInt().coerceAtLeast(1)
            val rows = text.lineSequence().sumOf { line ->
                ceil(line.length.toFloat() / charsPerRow).toInt().coerceAtLeast(1)
            }
            return rows * fontPx * style.lineSpacing
        }
    }

    private val project = Project(
        id = "project",
        aspectRatio = AspectRatio.PORTRAIT_9_16,
        globalStyle = CardStyle(textEffect = TextEffect.NONE, marginRight = 0.16f, marginBottom = 0.2f),
        guides = GuideSettings(enabled = true),
    )

    @Test fun fittingTextHasNoIssues() {
        val card = Card(id = "short", lines = listOf("Short line"))
        val issues = CardAnalyzer.analyze(project, card, measurer)

        assertFalse(issues.overflow)
        assertFalse(issues.hasBlockingIssue)
        assertFalse(issues.hasAnyIssue)
    }

    @Test fun overflowingTextBlocksExport() {
        val card = Card(id = "long", lines = List(40) { "Line ${it + 1}" })
        val issues = CardAnalyzer.analyze(project, card, measurer)

        assertTrue(issues.overflow)
        assertTrue(issues.hasBlockingIssue)
        assertTrue(issues.hasAnyIssue)
    }

    @Test fun blankCardWarnsWithoutBlockingExport() {
        val card = Card(id = "blank", lines = listOf("  ", "\t"))
        val issues = CardAnalyzer.analyze(project, card, measurer)

        assertTrue(issues.isBlank)
        assertFalse(issues.outsideGuides)
        assertFalse(issues.hasBlockingIssue)
        assertTrue(issues.hasAnyIssue)
    }

    @Test fun textOutsideGuidesWarnsWithoutBlockingExport() {
        val bottomStyle = project.globalStyle.copy(verticalPlacement = VerticalPlacement.BOTTOM, marginBottom = 0.1f)
        val card = Card(id = "bottom", lines = listOf("Short line"))
        val issues = CardAnalyzer.analyze(project.copy(globalStyle = bottomStyle), card, measurer)

        assertTrue(issues.outsideGuides)
        assertFalse(issues.overflow)
        assertFalse(issues.hasBlockingIssue)
        assertTrue(issues.hasAnyIssue)
    }

    @Test fun customStyleCanOverflowWhenProjectStyleFits() {
        val card = Card(id = "styled", lines = List(12) { "Lyric ${it + 1}" })
        val customCard = card.copy(styleOverride = project.globalStyle.copy(fontSizePx = 160f))

        assertFalse(CardAnalyzer.analyze(project, card, measurer).overflow)
        assertTrue(CardAnalyzer.analyze(project, customCard, measurer).overflow)
    }

    @Test fun analyzeAllReturnsEachCardsIssuesById() {
        val short = Card(id = "verse-a", lines = listOf("Short line"))
        val blank = Card(id = "verse-f", lines = emptyList())
        val withCards = project.copy(cards = listOf(short, blank))
        val expected = mapOf(
            short.id to CardAnalyzer.analyze(withCards, short, measurer),
            blank.id to CardAnalyzer.analyze(withCards, blank, measurer),
        )

        assertEquals(expected, CardAnalyzer.analyzeAll(withCards, measurer))
    }
}
