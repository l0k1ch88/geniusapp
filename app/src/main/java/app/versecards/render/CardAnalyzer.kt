package app.versecards.render

import app.versecards.model.Card
import app.versecards.model.Project

/** Export-relevant problems of one card. */
data class CardIssues(
    val layout: CardLayout,
    val isBlank: Boolean,
) {
    val overflow: Boolean get() = layout.overflow
    val outsideGuides: Boolean get() = layout.outsideGuides
    val hasBlockingIssue: Boolean get() = overflow
    val hasAnyIssue: Boolean get() = overflow || outsideGuides || isBlank
}

object CardAnalyzer {
    fun analyze(project: Project, card: Card, measurer: TextMeasurer = AndroidTextEngine): CardIssues =
        CardIssues(
            layout = CardLayoutCalculator.calculate(card.text, project.styleFor(card), project.aspectRatio, project.labelText, project.guides, measurer),
            isBlank = card.isBlank,
        )

    fun analyzeAll(project: Project, measurer: TextMeasurer = AndroidTextEngine): Map<String, CardIssues> =
        project.cards.associate { it.id to analyze(project, it, measurer) }
}
