package app.versecards.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectSignatureTest {
    private val base = SplitSettings()
    private fun sig(l: String = "a\nb", s: SplitSettings = base) = Project.signatureOf(l, s)

    @Test fun stableForEqualInputs() {
        assertEquals(sig(), sig())
        assertEquals(
            sig(s = SplitSettings(manualBreaks = listOf(1, 2))),
            sig(s = SplitSettings(manualBreaks = listOf(1, 2))),
        )
        assertEquals(64, sig().length)
    }

    @Test fun changesWithLyrics() {
        assertNotEquals(sig("a\nb"), sig("a\nc"))
        assertNotEquals(sig("a"), sig("a "))
    }

    @Test fun changesWithEachSplitSetting() {
        val s = sig()
        assertNotEquals(s, sig(s = base.copy(mode = SplitMode.STANZA)))
        assertNotEquals(s, sig(s = base.copy(linesPerCard = 3)))
        assertNotEquals(s, sig(s = base.copy(includeSectionLabels = true)))
        assertNotEquals(s, sig(s = base.copy(manualBreaks = listOf(0))))
    }

    @Test fun linesPerCardOutOfRangeEquivalentToClamped() {
        assertEquals(sig(s = base.copy(linesPerCard = 4)), sig(s = base.copy(linesPerCard = 40)))
    }

    private fun project(
        cards: List<Card> = listOf(Card("c", listOf("a"))),
        generated: String? = null,
        lyrics: String = "a",
        settings: SplitSettings = base,
    ) = Project(id = "p", lyrics = lyrics, splitSettings = settings, cards = cards, generatedSignature = generated)

    @Test fun notChangedWhenSignatureMatches() {
        assertFalse(project(generated = Project.signatureOf("a", base)).sourceChangedSinceGeneration)
    }

    @Test fun changedWhenLyricsEditedAfterGeneration() {
        val p = project(generated = Project.signatureOf("a", base), lyrics = "a edited")
        assertTrue(p.sourceChangedSinceGeneration)
    }

    @Test fun changedWhenSettingsEditedAfterGeneration() {
        val p = project(generated = Project.signatureOf("a", base), settings = base.copy(linesPerCard = 4))
        assertTrue(p.sourceChangedSinceGeneration)
    }

    @Test fun notChangedWithoutCardsOrWithoutGeneratedSignature() {
        assertFalse(project(cards = emptyList(), generated = "stale").sourceChangedSinceGeneration)
        assertFalse(project(generated = null, lyrics = "whatever").sourceChangedSinceGeneration)
    }

    @Test fun currentSignatureMatchesSignatureOf() {
        assertEquals(Project.signatureOf("a", base), project().currentSignature)
    }

    @Test fun labelText() {
        assertNull(Project(id = "p", title = " ", artist = "").labelText)
        assertEquals("T", Project(id = "p", title = " T ").labelText)
        assertEquals("A", Project(id = "p", artist = "A").labelText)
        assertEquals("T, A", Project(id = "p", title = "T", artist = "A").labelText)
    }

    @Test fun styleForPrefersOverride() {
        val o = CardStyle(fontSizePx = 100f)
        val p = Project(id = "p")
        assertEquals(p.globalStyle, p.styleFor(Card("x", listOf("a"))))
        assertEquals(o, p.styleFor(Card("x", listOf("a"), o)))
    }
}
