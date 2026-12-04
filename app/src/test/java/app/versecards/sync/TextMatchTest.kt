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

    @Test fun editedCardLineScore_equalScoresOne() {
        assertEquals(1f, score("Come home!", "COME HOME"), 0f)
    }

    @Test fun editedCardLineScore_prefixScoresPointEightFive() {
        assertEquals(0.85f, score("Hold on", "Hold on a little longer"), 0f)
    }

    @Test fun editedCardLineScore_closeSpellingKeepsSimilarity() {
        assertEquals(0.9f, score("Bright skys", "Bright skis"), 0f)
    }

    @Test fun editedCardLineScore_containedFourCodePointsScorePointEightFive() {
        assertEquals(0.85f, score("home", "Come home again"), 0f)
        assertEquals(0.85f, score("𐐨𐐨𐐨𐐨", "Go 𐐀𐐀𐐀𐐀 now"), 0f)
    }

    @Test fun editedCardLineScore_shortContainedFragmentScoresZero() {
        assertEquals(0f, score("on a", "Hold on a little longer"), 0f)
        assertEquals(0f, score("𐐨𐐨𐐨", "Go 𐐀𐐀𐐀 now"), 0f)
    }

    @Test fun editedCardLineScore_unrelatedLineScoresZero() {
        assertEquals(0f, score("Bright sky", "Come home"), 0f)
    }

    @Test fun editedCardLineScore_lyricOverFiveHundredCodePointsScoresZero() {
        val lyric = "Home" + "🎵".repeat(496)
        assertEquals(1f, score("Home", lyric), 0f)
        assertEquals(0f, score("Home", lyric + "🎵"), 0f)
    }

    private fun score(card: String, lyric: String): Float =
        TextMatch.editedCardLineScore(TextMatch.normalize(card), TextMatch.normalizeLyricLine(lyric))
}
