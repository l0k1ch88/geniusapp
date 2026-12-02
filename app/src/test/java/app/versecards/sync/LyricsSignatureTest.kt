package app.versecards.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class LyricsSignatureTest {
    @Test fun same_whenOnlyLabelsOrBlankLinesChange() {
        val original = "Привіт  👩\u200D🚀\nВітаю 🇺🇦"
        val formatted = "\uFEFF[Verse: Artist]\r\n  Привіт  👩\u200D🚀 \t\r\r[Chorus]\u2028\u2029Вітаю 🇺🇦\u200B\n"

        assertEquals(LyricsSignature.of(original), LyricsSignature.of(formatted))
    }

    @Test fun differs_whenAWordChanges() {
        assertNotEquals(LyricsSignature.of("Hello world"), LyricsSignature.of("Hello moon"))
    }

    @Test fun differs_whenAnInteriorCharacterChanges() {
        val original = LyricsSignature.of("Привіт  👩\u200D🚀 🇺🇦")

        assertNotEquals(original, LyricsSignature.of("Привіт 👩\u200D🚀 🇺🇦"))
        assertNotEquals(original, LyricsSignature.of("Привіт  👩🚀 🇺🇦"))
    }

    @Test fun of_returnsSha256HexOfNewlineJoinedLyricLines() {
        assertEquals(
            "26c60a61d01db5836ca70fefd44a6a016620413c8ef5f259a6c5612d4f79d3b8",
            LyricsSignature.of("hello\n\n[Chorus]\nworld\n"),
        )
    }
}
