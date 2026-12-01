package app.versecards.lyrics

import app.versecards.model.SplitMode
import app.versecards.model.SplitSettings

/**
 * Splits lyrics into ordered card texts (each card is a list of lyric lines).
 *
 * LINES mode (default): within each stanza, consecutive lines are grouped up to
 * [SplitSettings.linesPerCard]; a shorter remainder becomes its own card; lines from different
 * stanzas are never combined. When section labels are included, the label is placed as an extra
 * header line on the first card of its section and does not count towards the line limit.
 *
 * STANZA mode: one card per stanza (label on top when included).
 *
 * MANUAL mode: all lines in order, cut only where the user placed a break.
 */
object CardGenerator {

    fun generate(lyrics: String, settings: SplitSettings): List<List<String>> {
        val stanzas = LyricsParser.parse(lyrics)
        return when (settings.mode) {
            SplitMode.LINES -> byLines(stanzas, settings)
            SplitMode.STANZA -> byStanza(stanzas, settings.includeSectionLabels)
            SplitMode.MANUAL -> manual(flattenLines(lyrics, settings.includeSectionLabels), settings.manualBreaks)
        }
    }

    /** True when the lyrics contain at least one lyric line (labels alone do not count). */
    fun hasLyricLines(lyrics: String): Boolean = LyricsParser.parse(lyrics).any { it.lines.isNotEmpty() }

    /** Lines in playback order as used by MANUAL mode (labels included as lines when enabled). */
    fun flattenLines(lyrics: String, includeLabels: Boolean): List<String> =
        LyricsParser.parse(lyrics).flatMap { stanza ->
            if (includeLabels && stanza.label != null) listOf(stanza.label) + stanza.lines else stanza.lines
        }

    /**
     * Break positions (indices into [flattenLines]) that reproduce what LINES mode would produce.
     * Used to seed MANUAL mode so the user starts from a sensible layout.
     */
    fun suggestedBreaks(lyrics: String, linesPerCard: Int, includeLabels: Boolean): List<Int> {
        val cards = byLines(LyricsParser.parse(lyrics), SplitSettings(linesPerCard = linesPerCard, includeSectionLabels = includeLabels))
        val breaks = mutableListOf<Int>()
        var index = -1
        for (card in cards.dropLast(1)) {
            index += card.size
            breaks += index
        }
        return breaks
    }

    private fun byLines(stanzas: List<Stanza>, settings: SplitSettings): List<List<String>> {
        val n = settings.linesPerCard.coerceIn(SplitSettings.MIN_LINES_PER_CARD, SplitSettings.MAX_LINES_PER_CARD)
        val cards = mutableListOf<List<String>>()
        for (stanza in stanzas) {
            val label = stanza.label?.takeIf { settings.includeSectionLabels }
            if (stanza.lines.isEmpty()) {
                if (label != null) cards += listOf(label)
                continue
            }
            stanza.lines.chunked(n).forEachIndexed { i, chunk ->
                cards += if (i == 0 && label != null) listOf(label) + chunk else chunk
            }
        }
        return cards
    }

    private fun byStanza(stanzas: List<Stanza>, includeLabels: Boolean): List<List<String>> =
        stanzas.mapNotNull { stanza ->
            val lines = if (includeLabels && stanza.label != null) listOf(stanza.label) + stanza.lines else stanza.lines
            lines.takeIf { it.isNotEmpty() }
        }

    private fun manual(lines: List<String>, breaks: List<Int>): List<List<String>> {
        if (lines.isEmpty()) return emptyList()
        val validBreaks = breaks.filter { it in 0 until lines.size - 1 }.toSortedSet()
        val cards = mutableListOf<List<String>>()
        var start = 0
        for (b in validBreaks) {
            cards += lines.subList(start, b + 1).toList()
            start = b + 1
        }
        cards += lines.subList(start, lines.size).toList()
        return cards
    }
}
