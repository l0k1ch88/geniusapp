package app.versecards.sync

import app.versecards.lyrics.LyricsParser

object LyricsHighlight {
    /** UTF-16 character ranges (with exclusive ends) for the given zero-based lyric lines. */
    fun charRanges(lyrics: String, lineSpan: IntRange): List<IntRange> = buildList {
        var offset = 0
        var lineIndex = 0
        // Splitting CRLF yields an extra empty piece, which counts for offsets but not lyric lines.
        for (rawLine in lyrics.splitToSequence('\r', '\n', '\u2028', '\u2029')) {
            if (lineIndex > lineSpan.last || lineSpan.isEmpty()) break
            val line = LyricsParser.cleanLine(rawLine)
            if (line.isNotEmpty() && !LyricsParser.isSectionLabel(line)) {
                if (lineIndex in lineSpan) {
                    val start = offset + rawLine.indexOf(line)
                    add(start until (start + line.length))
                }
                lineIndex++
            }
            offset += rawLine.length + 1
        }
    }
}
