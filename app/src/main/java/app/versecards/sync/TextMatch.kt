package app.versecards.sync

import java.text.Normalizer

object TextMatch {
    internal const val MIN_SIMILARITY = 0.6f
    internal const val PREFIX_SIMILARITY = 0.85f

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

    internal fun normalizedSimilarity(a: String, b: String): Float {
        if (a.isEmpty() || b.isEmpty()) return 0f
        if (a == b) return 1f
        if (a.startsWith(b) || b.startsWith(a)) return PREFIX_SIMILARITY

        val left = a.codePoints().toArray()
        val right = b.codePoints().toArray()
        val length = maxOf(left.size, right.size)
        if (minOf(left.size, right.size).toFloat() / length < MIN_SIMILARITY) return 0f
        val distance = levenshteinDistance(left, right)
        val ratio = (length - distance).toFloat() / length
        return if (ratio >= MIN_SIMILARITY) ratio else 0f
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
