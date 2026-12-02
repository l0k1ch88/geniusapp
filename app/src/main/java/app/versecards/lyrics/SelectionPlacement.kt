package app.versecards.lyrics

import app.versecards.model.Card

/** Decides where a card made from a lyrics selection goes in the card sequence. */
object SelectionPlacement {
    /**
     * Index at which to insert a card for a selection starting at [selectionStart] in [lyrics].
     * Counts the lyric lines (labels and blank lines excluded) before the selection, then walks
     * the cards accumulating their line counts and inserts before the first card that would
     * contain later lyrics. Falls back to the end of the list.
     */
    fun insertIndex(lyrics: String, selectionStart: Int, cards: List<Card>): Int {
        val before = lyrics.substring(0, selectionStart.coerceIn(0, lyrics.length))
        val linesBefore = LyricsParser.normalizeLineEndings(before).split('\n')
            .dropLast(1) // the partial line the selection starts in doesn't count as "before"
            .map(LyricsParser::cleanLine)
            .count { it.isNotEmpty() && !LyricsParser.isSectionLabel(it) }
        var seen = 0
        for ((i, card) in cards.withIndex()) {
            if (seen >= linesBefore) return i
            seen += card.lines.count { it.isNotBlank() && !LyricsParser.isSectionLabel(LyricsParser.cleanLine(it)) }
        }
        return cards.size
    }
}
