package app.versecards.lyrics

/** A run of consecutive lyric lines, optionally introduced by a section label such as "[Chorus]". */
data class Stanza(val label: String?, val lines: List<String>)

/**
 * Turns raw pasted lyrics into stanzas without altering any lyric text:
 *  - a line break ends a lyric line; one or more empty lines form a single stanza boundary;
 *  - leading/trailing whitespace of each line is removed, inner spacing is preserved;
 *  - leading/trailing empty lines are ignored;
 *  - a line consisting only of a bracketed label ("[Verse 1]", "[Chorus: Artist]") starts a new
 *    section; it is kept as [Stanza.label] so the caller decides whether to show it.
 * Order, repeated lines, punctuation, capitalisation, emoji and other Unicode are never changed.
 */
object LyricsParser {
    private val SECTION_LABEL = Regex("""^\[[^\[\]]+]$""")

    /** Characters that are invisible at the edges of a line and should not count as content. */
    private val EDGE_INVISIBLES: Set<Char> = intArrayOf(0x200B, 0x200C, 0x200D, 0x2060, 0xFEFF).map { it.toChar() }.toSet()

    private const val LINE_SEPARATOR = '\u2028'
    private const val PARAGRAPH_SEPARATOR = '\u2029'

    fun normalizeLineEndings(raw: String): String =
        raw.replace("\r\n", "\n").replace('\r', '\n').replace('\u2028', '\n').replace('\u2029', '\n')

    fun cleanLine(line: String): String =
        line.trim { it.isWhitespace() || it in EDGE_INVISIBLES }

    fun isSectionLabel(cleanedLine: String): Boolean = SECTION_LABEL.matches(cleanedLine)

    fun parse(raw: String): List<Stanza> {
        val stanzas = mutableListOf<Stanza>()
        var pendingLabel: String? = null
        var current = mutableListOf<String>()
        var currentLabel: String? = null

        fun closeStanza() {
            if (current.isNotEmpty()) {
                stanzas += Stanza(currentLabel, current.toList())
                current = mutableListOf()
                currentLabel = null
            }
        }

        for (rawLine in normalizeLineEndings(raw).split('\n')) {
            val line = cleanLine(rawLine)
            when {
                line.isEmpty() -> closeStanza()
                isSectionLabel(line) -> {
                    closeStanza()
                    // A label followed directly by another label still has to be represented.
                    pendingLabel?.let { stanzas += Stanza(it, emptyList()) }
                    pendingLabel = line
                }
                else -> {
                    if (current.isEmpty()) {
                        currentLabel = pendingLabel
                        pendingLabel = null
                    }
                    current += line
                }
            }
        }
        closeStanza()
        pendingLabel?.let { stanzas += Stanza(it, emptyList()) }
        return stanzas
    }

    /** Number of lyric lines (labels excluded). */
    fun countLyricLines(raw: String): Int = parse(raw).sumOf { it.lines.size }
}
