package app.versecards.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.versecards.model.CardStyle
import app.versecards.model.CardTemplate
import app.versecards.model.FontFamilyOption
import app.versecards.model.FontWeightOption
import app.versecards.model.LabelPosition
import app.versecards.model.TextAlignment
import app.versecards.model.TextEffect
import app.versecards.model.VerticalPlacement
import kotlin.math.roundToInt

private fun pct(v: Float) = "${(v * 100).roundToInt()}%"

/** Every per-card style option. Used for the project style and for individual card overrides. */
@Composable
fun StyleControls(style: CardStyle, onChange: (CardStyle) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        SegmentedRow(CardTemplate.entries, style.template, { if (it == CardTemplate.CLASSIC) "Classic" else "Band" }, { onChange(style.copy(template = it)) }, title = "Card layout")
        if (style.template == CardTemplate.BAND) {
            ColorRow("Band colour", style.bandColor, { onChange(style.copy(bandColor = it)) })
            ColorRow("Band text colour", style.bandTextColor, { onChange(style.copy(bandTextColor = it)) })
        }
        SectionHeader("Text")
        SliderRow("Font size", style.fontSizePx, CardStyle.MIN_FONT_SIZE..CardStyle.MAX_FONT_SIZE, "${style.fontSizePx.roundToInt()} px",
            { onChange(style.copy(fontSizePx = it.roundToInt().toFloat())) })
        SliderRow("Line spacing", style.lineSpacing, 0.9f..2f, "%.2f×".format(style.lineSpacing),
            { onChange(style.copy(lineSpacing = (it * 20).roundToInt() / 20f)) })
        SegmentedRow(
            options = FontFamilyOption.entries,
            selected = style.fontFamily,
            label = { when (it) { FontFamilyOption.SANS -> "Sans"; FontFamilyOption.SANS_CONDENSED -> "Narrow"; FontFamilyOption.SERIF -> "Serif"; FontFamilyOption.MONO -> "Mono" } },
            onSelect = { onChange(style.copy(fontFamily = it)) },
            title = "Font",
        )
        SegmentedRow(
            options = FontWeightOption.entries,
            selected = style.fontWeight,
            label = { when (it) { FontWeightOption.REGULAR -> "Regular"; FontWeightOption.BOLD -> "Bold"; FontWeightOption.BLACK -> "Black" } },
            onSelect = { onChange(style.copy(fontWeight = it)) },
            title = "Weight",
        )
        ColorRow("Text colour", style.textColor, { onChange(style.copy(textColor = it)) })
        SegmentedRow(
            options = TextAlignment.entries,
            selected = style.textAlignment,
            label = { when (it) { TextAlignment.START -> "Left"; TextAlignment.CENTER -> "Centre"; TextAlignment.END -> "Right" } },
            onSelect = { onChange(style.copy(textAlignment = it)) },
            title = "Alignment",
        )
        SegmentedRow(
            options = VerticalPlacement.entries,
            selected = style.verticalPlacement,
            label = { when (it) { VerticalPlacement.TOP -> "Top"; VerticalPlacement.CENTER -> "Middle"; VerticalPlacement.BOTTOM -> "Bottom" } },
            onSelect = { onChange(style.copy(verticalPlacement = it)) },
            title = "Placement",
        )

        SectionHeader("Readability")
        SegmentedRow(
            options = TextEffect.entries,
            selected = style.textEffect,
            label = { when (it) { TextEffect.NONE -> "None"; TextEffect.SHADOW -> "Shadow"; TextEffect.HIGHLIGHT -> "Highlight"; TextEffect.PANEL -> "Panel" } },
            onSelect = { onChange(style.copy(textEffect = it)) },
            title = "Behind the text",
        )
        if (style.textEffect == TextEffect.HIGHLIGHT || style.textEffect == TextEffect.PANEL) {
            ColorRow(if (style.textEffect == TextEffect.HIGHLIGHT) "Highlight colour" else "Panel colour", style.effectColor, { onChange(style.copy(effectColor = it)) })
        }
        if (style.textEffect == TextEffect.PANEL) {
            SliderRow("Panel opacity", style.panelOpacity, 0.1f..1f, pct(style.panelOpacity), { onChange(style.copy(panelOpacity = it)) })
        }
        SliderRow("Darken background", style.backgroundDim, 0f..0.9f, pct(style.backgroundDim), { onChange(style.copy(backgroundDim = it)) })
        SliderRow("Blur background image", style.backgroundBlur, 0f..1f, pct(style.backgroundBlur), { onChange(style.copy(backgroundBlur = it)) })

        SectionHeader("Text area")
        Text(
            "Margins keep lyrics away from the edges. If text doesn't fit, make the margins smaller or the font size smaller.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SliderRow("Left margin", style.marginLeft, 0f..CardStyle.MAX_MARGIN, pct(style.marginLeft), { onChange(style.copy(marginLeft = it)) })
        SliderRow("Right margin", style.marginRight, 0f..CardStyle.MAX_MARGIN, pct(style.marginRight), { onChange(style.copy(marginRight = it)) })
        SliderRow("Top margin", style.marginTop, 0f..CardStyle.MAX_MARGIN, pct(style.marginTop), { onChange(style.copy(marginTop = it)) })
        SliderRow("Bottom margin", style.marginBottom, 0f..CardStyle.MAX_MARGIN, pct(style.marginBottom), { onChange(style.copy(marginBottom = it)) })

        SectionHeader("Song label")
        SwitchRow("Show song and artist", style.showLabel, { onChange(style.copy(showLabel = it)) }, supporting = "A small label inside the text area")
        if (style.showLabel) {
            SegmentedRow(
                options = LabelPosition.entries,
                selected = style.labelPosition,
                label = { if (it == LabelPosition.TOP) "Above lyrics" else "Below lyrics" },
                onSelect = { onChange(style.copy(labelPosition = it)) },
                title = "Position",
            )
            ColorRow("Label colour", style.labelColor, { onChange(style.copy(labelColor = it)) })
        }
    }
}
