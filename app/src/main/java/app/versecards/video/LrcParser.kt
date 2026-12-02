package app.versecards.video

import app.versecards.model.Card

/** A timed lyric line from an .lrc file. */
data class LrcLine(val timeMs: Long, val text: String)

/**
 * Parses LRC timed lyrics ("[01:23.45] text", several stamps per line allowed, metadata tags
 * like [ar:...] ignored) and matches them to cards so the user doesn't have to tap-sync by hand.
 */
object LrcParser {
    private val STAMP = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")

    fun parse(text: String): List<LrcLine> {
        val out = mutableListOf<LrcLine>()
        for (raw in text.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
            val stamps = STAMP.findAll(raw).toList()
            if (stamps.isEmpty()) continue
            val lyric = raw.substring(stamps.last().range.last + 1).trim()
            for (m in stamps) {
                val min = m.groupValues[1].toLong()
                val sec = m.groupValues[2].toLong()
                val frac = m.groupValues[3]
                val ms = when (frac.length) {
                    0 -> 0L
                    1 -> frac.toLong() * 100
                    2 -> frac.toLong() * 10
                    else -> frac.take(3).toLong()
                }
                out += LrcLine(min * 60_000 + sec * 1000 + ms, lyric)
            }
        }
        return out.sortedBy { it.timeMs }
    }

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
