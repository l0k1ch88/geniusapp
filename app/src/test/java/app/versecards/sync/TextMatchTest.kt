package app.versecards.sync

import org.junit.Assert.assertEquals
import org.junit.Test

class TextMatchTest {
    @Test fun normalize_keepsCyrillicAndDigitsAndDropsEmojiAndApostrophes() {
        assertEquals("пять12rocknroll", TextMatch.normalize("Пʼять １２ 👩‍👩‍👧 🇺🇦 ＲＯＣＫ’ｎ‘ｒｏｌｌ!"))
        assertEquals("abcde", TextMatch.normalize("a’b‘cʼd´e`"))
        assertEquals("é𐐨", TextMatch.normalize("E\u0301𐐀"))
    }

    @Test fun similarity_equalAfterNormalizationScoresOne() {
        assertEquals(1f, TextMatch.similarity("Don’t go! 🇺🇦", "DONT GO"), 0f)
    }

    @Test fun similarity_prefixScoresPointEightFiveInEitherDirection() {
        assertEquals(0.85f, TextMatch.similarity("Keep going", "Keep"), 0f)
        assertEquals(0.85f, TextMatch.similarity("Keep", "Keep going"), 0f)
    }

    @Test fun similarity_editsUseLevenshteinRatioThroughThreshold() {
        assertEquals(0.8f, TextMatch.similarity("abcde", "abxde"), 0.0001f)
        assertEquals(0.6f, TextMatch.similarity("abcde", "abxye"), 0.0001f)
        assertEquals(0f, TextMatch.similarity("abcde", "abxyz"), 0f)
    }

    @Test fun similarity_emptyNormalizedTextScoresZero() {
        assertEquals(0f, TextMatch.similarity("👩‍👩‍👧", "!"), 0f)
        assertEquals(0f, TextMatch.similarity("", "lyric"), 0f)
    }
}
