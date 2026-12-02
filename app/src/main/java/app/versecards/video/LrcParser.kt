package app.versecards.video

import app.versecards.model.Card
import app.versecards.sync.LrcDocument

/** A timed lyric line from an .lrc file. */
data class LrcLine(val timeMs: Long, val text: String)

/**
 * Parses LRC timed lyrics and matches them to cards so the user doesn't have to tap-sync by hand.
 */
object LrcParser {
    fun parse(text: String): List<LrcLine> = LrcDocument.parse(text).lyricLines

    /** Case-, punctuation- and space-insensitive form used for matching. */
    fun normalize(s: String): String =
        s.lowercase().filter { it.isLetterOrDigit() }

    /**
     * Assigns each card the time of the first not-yet-used LRC line (in order) whose text matches
     * the card's first non-blank line. Cards that don't match are left untimed (interpolated).
     */
    fun matchToCards(lrc: List<LrcLine>, cards: List<Card>): Map<String, Long> {
        val result = mutableMapOf<String, Long>()
        var from = 0
        for (card in cards) {
            val key = normalize(card.lines.firstOrNull { it.isNotBlank() } ?: continue)
            if (key.isEmpty()) continue
            val hit = (from until lrc.size).firstOrNull { i ->
                val n = normalize(lrc[i].text)
                n.isNotEmpty() && (n == key || n.startsWith(key) || key.startsWith(n))
            } ?: continue
            result[card.id] = lrc[hit].timeMs
            from = hit + 1
        }
        return result
    }
}
