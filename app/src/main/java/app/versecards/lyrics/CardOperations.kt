package app.versecards.lyrics

import app.versecards.model.Card

/**
 * Pure, order-preserving edits on a card list. Every function returns a new list and never
 * drops or reorders lyric lines except where the operation explicitly says so.
 * Invalid requests (out-of-range index, nothing to move) return the input unchanged.
 */
class CardOperations(private val newId: () -> String) {

    fun fromLines(cardTexts: List<List<String>>): List<Card> = cardTexts.map { Card(id = newId(), lines = it) }

    /** Replaces the card's text; each '\n' starts a new lyric line. */
    fun setText(cards: List<Card>, index: Int, text: String): List<Card> {
        if (index !in cards.indices) return cards
        return cards.replaceAt(index, cards[index].copy(lines = text.split('\n')))
    }

    /** Splits before [lineIndex]: lines [0, lineIndex) stay, the rest form a new card after it. */
    fun splitAtLine(cards: List<Card>, index: Int, lineIndex: Int): List<Card> {
        val card = cards.getOrNull(index) ?: return cards
        if (lineIndex <= 0 || lineIndex >= card.lines.size) return cards
        val first = card.copy(lines = card.lines.subList(0, lineIndex).toList())
        val second = Card(id = newId(), lines = card.lines.subList(lineIndex, card.lines.size).toList(), styleOverride = card.styleOverride)
        return cards.toMutableList().apply { set(index, first); add(index + 1, second) }
    }

    /**
     * Splits the card's [text] at a cursor [offset]. If the cursor is inside a line, that line is
     * divided — this is only ever done because the user explicitly asked for it.
     * Returns null when either side would be empty.
     */
    fun splitAtOffset(cards: List<Card>, index: Int, text: String, offset: Int): List<Card>? {
        val card = cards.getOrNull(index) ?: return null
        val cut = offset.coerceIn(0, text.length)
        // Only the whitespace at the cut itself is removed ("Hello| world" -> "Hello" / "world").
        val before = text.substring(0, cut).trimEnd()
        val after = text.substring(cut).trimStart()
        if (before.isBlank() || after.isBlank()) return null
        val first = card.copy(lines = before.split('\n'))
        val second = Card(id = newId(), lines = after.split('\n'), styleOverride = card.styleOverride)
        return cards.toMutableList().apply { set(index, first); add(index + 1, second) }
    }

    /** Appends the next card's lines to this card. The first card's style is kept. */
    fun mergeWithNext(cards: List<Card>, index: Int): List<Card> {
        if (index !in 0 until cards.size - 1) return cards
        val merged = cards[index].copy(lines = cards[index].lines + cards[index + 1].lines)
        return cards.toMutableList().apply { set(index, merged); removeAt(index + 1) }
    }

    /** Moves the last line of card [index] to the start of the next card. Removes the card if it becomes empty. */
    fun moveLastLineToNext(cards: List<Card>, index: Int): List<Card> {
        if (index !in 0 until cards.size - 1) return cards
        val source = cards[index]
        if (source.lines.isEmpty()) return cards
        val moved = source.lines.last()
        val target = cards[index + 1].copy(lines = listOf(moved) + cards[index + 1].lines)
        val remaining = source.lines.dropLast(1)
        return cards.toMutableList().apply {
            set(index + 1, target)
            if (remaining.isEmpty()) removeAt(index) else set(index, source.copy(lines = remaining))
        }
    }

    /** Moves the first line of card [index] to the end of the previous card. Removes the card if it becomes empty. */
    fun moveFirstLineToPrevious(cards: List<Card>, index: Int): List<Card> {
        if (index !in 1 until cards.size) return cards
        val source = cards[index]
        if (source.lines.isEmpty()) return cards
        val moved = source.lines.first()
        val target = cards[index - 1].copy(lines = cards[index - 1].lines + moved)
        val remaining = source.lines.drop(1)
        return cards.toMutableList().apply {
            set(index - 1, target)
            if (remaining.isEmpty()) removeAt(index) else set(index, source.copy(lines = remaining))
        }
    }

    /** Inserts an empty card after [index] (or at the start when [index] is -1). */
    fun insertBlankAfter(cards: List<Card>, index: Int): List<Card> {
        val at = (index + 1).coerceIn(0, cards.size)
        return cards.toMutableList().apply { add(at, Card(id = newId(), lines = listOf(""))) }
    }

    fun delete(cards: List<Card>, index: Int): List<Card> {
        if (index !in cards.indices) return cards
        return cards.toMutableList().apply { removeAt(index) }
    }

    fun duplicate(cards: List<Card>, index: Int): List<Card> {
        val card = cards.getOrNull(index) ?: return cards
        return cards.toMutableList().apply { add(index + 1, card.copy(id = newId())) }
    }

    /** Moves the card at [from] to position [to] (both in the current list). */
    fun move(cards: List<Card>, from: Int, to: Int): List<Card> {
        if (from !in cards.indices || to !in cards.indices || from == to) return cards
        return cards.toMutableList().apply { add(to, removeAt(from)) }
    }

    private fun List<Card>.replaceAt(index: Int, card: Card): List<Card> = toMutableList().apply { set(index, card) }
}
