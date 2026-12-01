package app.versecards.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsParserTest {
    private fun lines(raw: String) = LyricsParser.parse(raw).map { it.lines }

    @Test fun emptyInputYieldsNoStanzas() {
        assertTrue(LyricsParser.parse("").isEmpty())
        assertTrue(LyricsParser.parse("   \n\t\n  ").isEmpty())
    }

    @Test fun singleLine() {
        assertEquals(listOf(listOf("Hello")), lines("Hello"))
    }

    @Test fun emptyLineSeparatesStanzas() {
        assertEquals(listOf(listOf("a", "b"), listOf("c")), lines("a\nb\n\nc"))
    }

    @Test fun consecutiveEmptyLinesAreOneBoundary() {
        assertEquals(listOf(listOf("a"), listOf("b")), lines("a\n\n\n\n\nb"))
    }

    @Test fun leadingAndTrailingEmptyLinesIgnored() {
        assertEquals(listOf(listOf("a", "b")), lines("\n\n  \na\nb\n\n\n"))
    }

    @Test fun whitespaceOnlyLineIsBoundary() {
        assertEquals(listOf(listOf("a"), listOf("b")), lines("a\n   \t \nb"))
    }

    @Test fun crlfAndCrLineEndings() {
        assertEquals(listOf(listOf("a", "b"), listOf("c", "d")), lines("a\r\nb\r\n\r\nc\rd"))
    }

    @Test fun linesTrimmedButInnerSpacingKept() {
        assertEquals(listOf(listOf("a   b", "c \t d")), lines("   a   b  \n\tc \t d\t"))
    }

    @Test fun sectionLabelsAreCapturedNotInLines() {
        val s = LyricsParser.parse("[Verse 1]\nl1\nl2\n\n[Chorus]\nl3")
        assertEquals(2, s.size)
        assertEquals("[Verse 1]", s[0].label)
        assertEquals(listOf("l1", "l2"), s[0].lines)
        assertEquals("[Chorus]", s[1].label)
        assertEquals(listOf("l3"), s[1].lines)
    }

    @Test fun labelWithArtistAndIndentedLabel() {
        val s = LyricsParser.parse("  [Chorus: Artist]  \nline")
        assertEquals("[Chorus: Artist]", s[0].label)
        assertEquals(listOf("line"), s[0].lines)
    }

    @Test fun labelDirectlyFollowedByLyricsWithoutBlankLine() {
        val s = LyricsParser.parse("intro line\n[Bridge]\nbridge line")
        assertEquals(2, s.size)
        assertNull(s[0].label)
        assertEquals("[Bridge]", s[1].label)
    }

    @Test fun labelsOnlyHasNoLyricLines() {
        assertEquals(0, LyricsParser.countLyricLines("[Verse]\n\n[Chorus]"))
    }

    @Test fun lineWithTextAfterBracketIsNotALabel() {
        val s = LyricsParser.parse("[Verse] la la")
        assertNull(s[0].label)
        assertEquals(listOf("[Verse] la la"), s[0].lines)
    }

    @Test fun repeatedLinesKept() {
        assertEquals(listOf(listOf("la", "la", "la")), lines("la\nla\nla"))
    }

    @Test fun unicodeAndEmojiPreserved() {
        val raw = "Ще не вмерла України і слава, і воля\n👩‍👩‍👧 family 🇺🇦\nこんにちは"
        assertEquals(listOf(raw.split("\n")), lines(raw))
    }
}
