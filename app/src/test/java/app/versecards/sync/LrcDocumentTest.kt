package app.versecards.sync

import app.versecards.video.LrcLine
import app.versecards.video.LrcParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LrcDocumentTest {
    @Test fun parse_stampsSupportWholeSecondsAndFractionSeparators() {
        val document = LrcDocument.parse("[1:02] A\n[01:03.4] B\n[01:04.05] C\n[01:05:06] D")

        assertEquals(listOf(62_000L, 63_400L, 64_050L, 65_060L), document.lines.map { it.timeMs })
    }

    @Test fun parse_threeDigitFraction_isMilliseconds() {
        assertEquals(listOf(LrcLine(2_003L, "Line")), LrcDocument.parse("[00:02.003] Line").lines)
    }

    @Test fun parse_minutesOver99() {
        assertEquals(listOf(LrcLine(7_203_450L, "Long track")), LrcDocument.parse("[120:03.45] Long track").lines)
    }

    @Test fun parse_multiStamp_expandsInOrder() {
        val document = LrcDocument.parse("[00:03] [00:01] Again\n[00:01] Another lyric")

        assertEquals(
            listOf(LrcLine(1_000L, "Again"), LrcLine(1_000L, "Another lyric"), LrcLine(3_000L, "Again")),
            document.lines,
        )
        assertEquals("Again\nAnother lyric\nAgain", document.toPlainLyrics())
    }

    @Test fun parse_positiveOffset_makesLinesEarlier_andClampsAtZero() {
        for (tag in listOf("+500", "500")) {
            val document = LrcDocument.parse("[00:00.10] First\n[00:01] Second\n[offset:$tag]")

            assertEquals(500L, document.offsetMs)
            assertEquals(listOf(LrcLine(0L, "First"), LrcLine(500L, "Second")), document.lines)
        }
    }

    @Test fun parse_negativeOffset_makesLinesLater() {
        val document = LrcDocument.parse("[offset:-250]\n[00:01] Line")

        assertEquals(-250L, document.offsetMs)
        assertEquals(listOf(LrcLine(1_250L, "Line")), document.lines)
    }

    @Test fun parse_absentOffset_defaultsToZero() {
        assertEquals(0L, LrcDocument.parse("[00:01] Line").offsetMs)
    }

    @Test fun parse_metadataKeepsUnknownKeysAndNormalizesCase() {
        val document = LrcDocument.parse("[AR: Artist ][x-Credit:Name]\n[Ti:Track: Live]\n[by:]\n[12:bad]")

        assertEquals(mapOf("ar" to "Artist", "x-credit" to "Name", "ti" to "Track: Live", "by" to ""), document.metadata)
        assertEquals(emptyList<LrcLine>(), document.lines)
    }

    @Test fun lengthMs_readsMetadataWithoutApplyingOffset() {
        assertEquals(182_050L, LrcDocument.parse("[length:3:02.05]\n[offset:500]").lengthMs())
        assertEquals(182_000L, LrcDocument.parse("[length:3:02]").lengthMs())
        assertNull(LrcDocument.parse("[length:unknown]").lengthMs())
        assertNull(LrcDocument.parse("").lengthMs())
    }

    @Test fun parse_wordTags_areStripped() {
        val document = LrcDocument.parse("[00:01] <00:01.00>Still   here \t<00:01.50><00:01.75>\u00A0with<00:02.00>you")

        assertEquals(listOf(LrcLine(1_000L, "Still   here with you")), document.lines)
    }

    @Test fun parse_manyAdjacentWordTags_collapseToOneSpace() {
        val tags = "<00:01.00>".repeat(4_000)

        assertEquals(listOf(LrcLine(1_000L, "One line")), LrcDocument.parse("[00:01] One $tags line").lines)
    }

    @Test fun parse_stampedEmptyLine_isGap() {
        val input = "[00:01] \t\n[00:02] Line\n[00:03]<00:03.50>"
        val document = LrcDocument.parse(input)

        assertEquals(listOf(LrcLine(1_000L, ""), LrcLine(2_000L, "Line"), LrcLine(3_000L, "")), document.lines)
        assertEquals(listOf(LrcLine(2_000L, "Line")), document.lyricLines)
        assertEquals(document.lyricLines, LrcParser.parse(input))
    }

    @Test fun parse_sectionHeaderLine_isDropped() {
        val document = LrcDocument.parse("[00:01] [Chorus]\n[00:02] [Verse: Artist]\n[00:03] Line")

        assertEquals(listOf(LrcLine(3_000L, "Line")), document.lines)
        assertEquals(emptyMap<String, String>(), document.metadata)
    }

    @Test fun parse_bomAndCrlf() {
        val document = LrcDocument.parse("\uFEFF[00:01] A\r\n[00:02] B\r[00:03] C\u2028[00:04] D\u2029[00:05] E")

        assertEquals(listOf("A", "B", "C", "D", "E"), document.lyricLines.map { it.text })
    }

    @Test fun parse_cyrillicAndZwjEmoji_preserved() {
        val lyric = "Привіт  👩\u200D🚀 🇺🇦 [00:02]!"
        val document = LrcDocument.parse("[00:01] \u200B$lyric\u2060 ")

        assertEquals(listOf(LrcLine(1_000L, lyric)), document.lines)
    }

    @Test fun parse_unstampedLinesAreIgnored() {
        val document = LrcDocument.parse("Lyrics without timing\nAlso untimed [00:03]\n[00:02] Timed")

        assertEquals(listOf(LrcLine(2_000L, "Timed")), document.lines)
    }

    @Test fun toPlainLyrics_gapsBecomeSingleStanzaBreaks() {
        val document = LrcDocument.parse(
            "[00:00][00:01]\n[00:02][00:02][00:04] Chorus line\n[00:03][00:03.50]\n[00:05][00:06]",
        )

        assertEquals("Chorus line\n\nChorus line", document.toPlainLyrics())
        assertEquals("", LrcDocument.parse("[00:00][00:01]").toPlainLyrics())
    }
}
