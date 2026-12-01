package app.versecards.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDateTime

class ExportNamingTest {
    @Test fun firstFileName() {
        assertEquals("001.png", ExportNaming.fileName(0, 5))
    }

    @Test fun customExtension() {
        assertEquals("002.jpg", ExportNaming.fileName(1, 5, "jpg"))
    }

    @Test fun thousandMinusOneCardsUseThreeDigits() {
        assertEquals("999.png", ExportNaming.fileName(998, 999))
        assertEquals("001.png", ExportNaming.fileName(0, 999))
    }

    @Test fun thousandCardsUseFourDigits() {
        val names = ExportNaming.allFileNames(1000)
        assertEquals("0001.png", names.first())
        assertEquals("1000.png", names.last())
        assertEquals(1000, names.size)
    }

    @Test fun namesSortLexicographicallyInPlaybackOrder() {
        for (total in listOf(1, 9, 10, 99, 100, 999, 1000, 1001)) {
            val names = ExportNaming.allFileNames(total)
            assertEquals("total=$total", names, names.sorted())
            assertEquals("total=$total", total, names.toSet().size)
        }
    }

    @Test fun outOfRangeIndexThrows() {
        for ((i, t) in listOf(5 to 5, -1 to 5, 0 to 0, 10 to 3)) {
            try {
                ExportNaming.fileName(i, t)
                fail("expected exception for index=$i total=$t")
            } catch (e: IllegalArgumentException) {
                // expected
            }
        }
    }

    @Test fun sanitizeRemovesInvalidCharacters() {
        val s = ExportNaming.sanitize("a/b\\c:d*e?f\"g<h>i|j\u0000k\u001Fl")
        for (ch in "/\\:*?\"<>|") assertFalse("contains $ch", s.contains(ch))
        assertTrue(s.none { it.code < 0x20 })
        for (letter in "abcdefghijkl") assertTrue(s.contains(letter))
    }

    @Test fun sanitizeKeepsUkrainianAndEmoji() {
        val name = "Ще не вмерла 🇺🇦 👩‍👩‍👧"
        assertEquals(name, ExportNaming.sanitize(name))
    }

    @Test fun sanitizeTrimsAndCollapsesWhitespace() {
        assertEquals("a b", ExportNaming.sanitize("  a    b  "))
        assertEquals("", ExportNaming.sanitize("  ...  "))
    }

    @Test fun sanitizeLimitsLength() {
        assertTrue(ExportNaming.sanitize("x".repeat(500)).length <= 80)
    }

    private val now = LocalDateTime.of(2026, 12, 1, 15, 30, 45)

    @Test fun baseNameFallsBackWhenBlank() {
        assertTrue(ExportNaming.baseName("", "", now).startsWith("Lyric cards"))
        assertTrue(ExportNaming.baseName("  ", " / ", now).startsWith("Lyric cards"))
    }

    @Test fun baseNameJoinsTitleAndArtist() {
        val n = ExportNaming.baseName("Song", "Artist", now)
        assertTrue(n, n.startsWith("Song - Artist - "))
        assertTrue(n, n.contains("2026-12-01"))
        assertEquals("Song - 2026-12-01 153045", ExportNaming.baseName("Song", "", now))
    }

    @Test fun baseNameContainsNoInvalidCharacters() {
        val n = ExportNaming.baseName("a/b:c", "d*e", now)
        for (ch in "/\\:*?\"<>|") assertFalse(n.contains(ch))
    }
}
