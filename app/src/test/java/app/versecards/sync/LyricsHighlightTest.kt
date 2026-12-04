package app.versecards.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsHighlightTest {
    @Test fun labelsAndBlankLines_skipped() {
        val lyrics = "[Verse]\n\nfirst\n\n[Chorus]\nsecond\u2029third"
        val ranges = LyricsHighlight.charRanges(lyrics, 1..2)
        assertEquals(listOf("second", "third"), ranges.map { lyrics.substring(it) })
    }

    @Test fun crlfOffsets_correct() {
        val lyrics = "on\r\n  two\u2028last"
        assertEquals(listOf(6 until 9, 10 until 14), LyricsHighlight.charRanges(lyrics, 1..2))
    }

    @Test fun emojiZwj_notSplit() {
        val emoji = "👩‍👩‍👧 🇺🇦"
        val lyrics = "🎵\n $emoji \nДалі"
        val range = LyricsHighlight.charRanges(lyrics, 1..1).single()
        assertEquals(4 until (4 + emoji.length), range)
        assertEquals(emoji, lyrics.substring(range))
    }

    @Test fun edgeWhitespace_excluded() {
        val lyrics = "\t\u200B  a  b\u00a0\uFEFF "
        assertEquals(listOf(4 until 8), LyricsHighlight.charRanges(lyrics, 0..0))
    }

    @Test fun outOfRangeSpan_empty() {
        val lyrics = "a\n[Verse]\nb"
        assertTrue(LyricsHighlight.charRanges(lyrics, 3..5).isEmpty())
        assertTrue(LyricsHighlight.charRanges(lyrics, 2..1).isEmpty())
        assertTrue(LyricsHighlight.charRanges(lyrics, -3..-1).isEmpty())
        assertEquals(listOf(10..10), LyricsHighlight.charRanges(lyrics, 1..5))
    }
}
