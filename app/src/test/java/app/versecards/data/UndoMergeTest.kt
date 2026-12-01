package app.versecards.data

import app.versecards.model.Card
import app.versecards.model.CardStyle
import app.versecards.model.Project
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UndoMergeTest {
    private val a = Card("a", listOf("one", "two"))
    private val b = Card("b", listOf("three"))
    private val base = Project(id = "p", lyrics = "one\ntwo\n\nthree", cards = listOf(a, b))

    @Test fun revertsTheChangedFieldWhenUntouchedSince() {
        val after = base.copy(cards = listOf(a)) // "delete card"
        assertEquals(base.cards, UndoMerge.revert(after, base, after)!!.cards)
    }

    @Test fun keepsUnrelatedLaterEdits() {
        val after = base.copy(cards = listOf(a)) // delete card b
        val current = after.copy(lyrics = "new lyrics typed later", title = "Later title", globalStyle = CardStyle(fontSizePx = 90f))
        val restored = UndoMerge.revert(current, base, after)!!
        assertEquals(base.cards, restored.cards)
        assertEquals("new lyrics typed later", restored.lyrics)
        assertEquals("Later title", restored.title)
        assertEquals(90f, restored.globalStyle.fontSizePx, 0f)
    }

    @Test fun refusesWhenTheChangedFieldWasEditedSince() {
        val after = base.copy(cards = listOf(a))
        val current = after.copy(cards = listOf(a.copy(lines = listOf("one", "two edited"))))
        assertNull("undo must not discard later card edits", UndoMerge.revert(current, base, after))
    }

    @Test fun editedFlagNeverBlocksUndo() {
        val after = base.copy(cards = listOf(a), cardsEditedSinceGeneration = true)
        val current = after.copy(cardsEditedSinceGeneration = false)
        val restored = UndoMerge.revert(current, base, after)!!
        assertEquals(base.cards, restored.cards)
    }
}
