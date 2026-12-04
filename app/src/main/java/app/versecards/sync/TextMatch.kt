package app.versecards.sync

import java.text.Normalizer

object TextMatch {
    internal const val MIN_SIMILARITY = 0.6f
    internal const val PREFIX_SIMILARITY = 0.85f
    private const val MAX_LYRIC_LINE_LENGTH = 500
    private const val MIN_CONTAINED_LENGTH = 4

    fun normalize(text: String): String {
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFKC)
            .lowercase()
            .replace('’', '\'')
            .replace('‘', '\'')
            .replace('ʼ', '\'')
            .replace('´', '\'')
            .replace('`', '\'')
        return buildString(normalized.length) {
            normalized.codePoints().forEach { codePoint ->
                if (Character.isLetterOrDigit(codePoint)) appendCodePoint(codePoint)
            }
        }
    }

    fun similarity(a: String, b: String): Float = normalizedSimilarity(normalize(a), normalize(b))

    internal fun normalizeLyricLine(line: String): String =
        if (line.codePointCount(0, line.length) > MAX_LYRIC_LINE_LENGTH) "" else normalize(line)

    /** Scores a normalized card line against a lyric prepared by [normalizeLyricLine]. */
    internal fun editedCardLineScore(card: String, lyric: String): Float {
        val similarity = normalizedSimilarity(card, lyric, PREFIX_SIMILARITY)
        if (similarity >= PREFIX_SIMILARITY) return similarity
        return if (card.codePointCount(0, card.length) >= MIN_CONTAINED_LENGTH && lyric.contains(card)) {
            PREFIX_SIMILARITY
        } else {
            0f
        }
    }

    internal fun normalizedSimilarity(a: String, b: String): Float = normalizedSimilarity(a, b, MIN_SIMILARITY)

    private fun normalizedSimilarity(a: String, b: String, minimum: Float): Float {
        if (a.isEmpty() || b.isEmpty()) return 0f
        if (a == b) return 1f
        if (a.startsWith(b) || b.startsWith(a)) return PREFIX_SIMILARITY

        val left = a.codePoints().toArray()
        val right = b.codePoints().toArray()
        val length = maxOf(left.size, right.size)
        if (minOf(left.size, right.size).toFloat() / length < minimum) return 0f
        val distance = levenshteinDistance(left, right)
        val ratio = (length - distance).toFloat() / length
        return if (ratio >= minimum) ratio else 0f
    }

    private fun levenshteinDistance(a: IntArray, b: IntArray): Int {
        val row = IntArray(b.size + 1) { it }
        for (i in a.indices) {
            var diagonal = row[0]
            row[0] = i + 1
            for (j in b.indices) {
                val above = row[j + 1]
                val substitution = if (a[i] == b[j]) 0 else 1
                row[j + 1] = minOf(above + 1, row[j] + 1, diagonal + substitution)
                diagonal = above
            }
        }
        return row.last()
    }
}
