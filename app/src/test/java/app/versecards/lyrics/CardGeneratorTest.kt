package app.versecards.lyrics

import app.versecards.model.SplitMode
import app.versecards.model.SplitSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CardGeneratorTest {
    private val canonical = "First line\nSecond line\nThird line\n\nFourth line\nFifth line\nSixth line"
    private val family = "👩‍👩‍👧"
    private val flag = "🇺🇦"

    private fun lines(n: Int = 2, labels: Boolean = false) =
        SplitSettings(SplitMode.LINES, linesPerCard = n, includeSectionLabels = labels)

    @Test fun canonicalExample() {
        assertEquals(
            listOf(
                listOf("First line", "Second line"),
                listOf("Third line"),
                listOf("Fourth line", "Fifth line"),
                listOf("Sixth line"),
            ),
            CardGenerator.generate(canonical, SplitSettings()),
        )
    }

    @Test fun defaultIsTwoLinesPerCardInLinesMode() {
        assertEquals(SplitMode.LINES, SplitSettings().mode)
        assertEquals(2, SplitSettings().linesPerCard)
    }

    @Test fun oneLinePerCard() {
        assertEquals(listOf(listOf("a"), listOf("b"), listOf("c")), CardGenerator.generate("a\nb\nc", lines(1)))
    }

    @Test fun fourLinesPerCardWithRemainder() {
        val r = CardGenerator.generate("1\n2\n3\n4\n5\n6", lines(4))
        assertEquals(listOf(listOf("1", "2", "3", "4"), listOf("5", "6")), r)
    }

    @Test fun linesPerCardClamped() {
        val text = "1\n2\n3\n4\n5\n6"
        assertEquals(CardGenerator.generate(text, lines(4)), CardGenerator.generate(text, lines(99)))
        assertEquals(CardGenerator.generate(text, lines(1)), CardGenerator.generate(text, lines(0)))
        assertEquals(CardGenerator.generate(text, lines(1)), CardGenerator.generate(text, lines(-3)))
    }

    @Test fun neverCombinesAcrossStanzas() {
        val r = CardGenerator.generate("a\n\nb\n\nc", lines(4))
        assertEquals(listOf(listOf("a"), listOf("b"), listOf("c")), r)
    }

    @Test fun repeatedLinesNotRemoved() {
        val r = CardGenerator.generate("la\nla\nla\nla\nla", lines(2))
        assertEquals(listOf(listOf("la", "la"), listOf("la", "la"), listOf("la")), r)
    }

    @Test fun lineOrderAndTextPreserved() {
        val text = "Zebra, Zebra!\napple\n\nÄpfel $flag\nHELLO   world"
        val flat = CardGenerator.generate(text, lines(3)).flatten()
        assertEquals(listOf("Zebra, Zebra!", "apple", "Äpfel $flag", "HELLO   world"), flat)
    }

    @Test fun longLineNeverSplit() {
        val long = "word ".repeat(200).trim()
        val r = CardGenerator.generate("$long\nshort", lines(2))
        assertEquals(listOf(listOf(long, "short")), r)
    }

    @Test fun ukrainianAndEmojiSurvive() {
        val first = "Ще не вмерла України і слава, і воля"
        val text = "$first\n$family\n$flag"
        assertEquals(listOf(listOf(first, family), listOf(flag)), CardGenerator.generate(text, lines(2)))
    }

    @Test fun emptyWhitespaceAndLabelsOnlyHaveNoLyricLines() {
        assertFalse(CardGenerator.hasLyricLines(""))
        assertFalse(CardGenerator.hasLyricLines("  \n\n \t"))
        assertFalse(CardGenerator.hasLyricLines("[Verse]\n[Chorus]"))
        assertTrue(CardGenerator.hasLyricLines("[Verse]\nhi"))
        assertTrue(CardGenerator.generate("", lines()).isEmpty())
        assertTrue(CardGenerator.generate("  \n ", lines()).isEmpty())
        assertTrue(CardGenerator.generate("[Verse]\n[Chorus]", lines()).isEmpty())
    }

    @Test fun labelsOnlyWithLabelsIncludedMayYieldLabelCardsButNoLyrics() {
        val text = "[Verse]\n\n[Chorus]"
        assertFalse(CardGenerator.hasLyricLines(text))
        assertEquals(listOf(listOf("[Verse]"), listOf("[Chorus]")), CardGenerator.generate(text, lines(2, labels = true)))
    }

    @Test fun labelsHiddenByDefault() {
        val r = CardGenerator.generate("[Verse 1]\na\nb\n\n[Chorus]\nc", lines(2))
        assertEquals(listOf(listOf("a", "b"), listOf("c")), r)
    }

    @Test fun labelIsExtraFirstLineOnFirstCardOnly() {
        val r = CardGenerator.generate("[Verse 1]\na\nb\nc\nd\ne", lines(2, labels = true))
        assertEquals(listOf(listOf("[Verse 1]", "a", "b"), listOf("c", "d"), listOf("e")), r)
    }

    @Test fun labelDoesNotCountTowardsLinesPerCard() {
        val r = CardGenerator.generate("[Chorus]\na", lines(1, labels = true))
        assertEquals(listOf(listOf("[Chorus]", "a")), r)
    }

    @Test fun labelWithoutLyricsMakesLabelOnlyCardWhenIncluded() {
        val text = "a\n\n[Outro]"
        assertEquals(listOf(listOf("a")), CardGenerator.generate(text, lines(2)))
        assertEquals(listOf(listOf("a"), listOf("[Outro]")), CardGenerator.generate(text, lines(2, labels = true)))
    }

    @Test fun stanzaModeOneCardPerStanza() {
        val r = CardGenerator.generate(canonical, SplitSettings(mode = SplitMode.STANZA))
        assertEquals(
            listOf(listOf("First line", "Second line", "Third line"), listOf("Fourth line", "Fifth line", "Sixth line")),
            r,
        )
    }

    @Test fun stanzaModeWithLabels() {
        val r = CardGenerator.generate("[A]\nx\ny\n\n[B]\nz", SplitSettings(mode = SplitMode.STANZA, includeSectionLabels = true))
        assertEquals(listOf(listOf("[A]", "x", "y"), listOf("[B]", "z")), r)
    }

    @Test fun manualCutsAfterIndices() {
        val s = SplitSettings(mode = SplitMode.MANUAL, manualBreaks = listOf(0, 3))
        val r = CardGenerator.generate("a\nb\nc\nd\ne", s)
        assertEquals(listOf(listOf("a"), listOf("b", "c", "d"), listOf("e")), r)
    }

    @Test fun manualInvalidBreaksIgnored() {
        val s = SplitSettings(mode = SplitMode.MANUAL, manualBreaks = listOf(-1, 4, 99, 1, 1))
        val r = CardGenerator.generate("a\nb\nc\nd\ne", s)
        assertEquals(listOf(listOf("a", "b"), listOf("c", "d", "e")), r)
    }

    @Test fun manualNoBreaksIsOneCardAndEmptyIsNone() {
        val s = SplitSettings(mode = SplitMode.MANUAL)
        assertEquals(listOf(listOf("a", "b")), CardGenerator.generate("a\n\nb", s))
        assertTrue(CardGenerator.generate("", s).isEmpty())
    }

    @Test fun flattenLinesWithAndWithoutLabels() {
        val text = "[V]\na\nb\n\nc"
        assertEquals(listOf("a", "b", "c"), CardGenerator.flattenLines(text, false))
        assertEquals(listOf("[V]", "a", "b", "c"), CardGenerator.flattenLines(text, true))
    }

    @Test fun suggestedBreaksReproduceLinesMode() {
        val texts = listOf(canonical, "[V]\na\nb\nc\n\n[C]\nd\ne\n\n[Outro]", "a\nb\nc\nd\ne\nf\ng\n\nh")
        for (text in texts) for (n in 1..4) for (labels in listOf(false, true)) {
            val expected = CardGenerator.generate(text, lines(n, labels))
            val breaks = CardGenerator.suggestedBreaks(text, n, labels)
            val actual = CardGenerator.generate(text, SplitSettings(SplitMode.MANUAL, n, labels, breaks))
            assertEquals("n=$n labels=$labels text=$text", expected, actual)
        }
    }

    @Test fun generateWithSourceLines_matchesGenerate_forAllModes() {
        val text = "[Intro]\n[Verse]\nЗнову $family\nla\nla\n\n[Chorus]\n$flag\n[Outro]"
        for (mode in SplitMode.entries) for (labels in listOf(false, true)) {
            val settings = SplitSettings(mode, includeSectionLabels = labels, manualBreaks = listOf(0, 2, 4))
            assertEquals(
                "mode=$mode labels=$labels",
                CardGenerator.generate(text, settings),
                CardGenerator.generateWithSourceLines(text, settings).map { it.lines },
            )
        }
    }

    @Test fun generateWithSourceLines_manualWithLabels_skipsLabelIndices() {
        val text = "[Intro]\n[Verse]\na\nb\n[Chorus]\nc\n[Outro]"
        val settings = SplitSettings(
            mode = SplitMode.MANUAL,
            includeSectionLabels = true,
            manualBreaks = listOf(0, 2, 5),
        )
        assertEquals(
            listOf(
                GeneratedCard(listOf("[Intro]"), 0, 0),
                GeneratedCard(listOf("[Verse]", "a"), 0, 0),
                GeneratedCard(listOf("b", "[Chorus]", "c"), 1, 2),
                GeneratedCard(listOf("[Outro]"), -1, -1),
            ),
            CardGenerator.generateWithSourceLines(text, settings),
        )
    }
}
