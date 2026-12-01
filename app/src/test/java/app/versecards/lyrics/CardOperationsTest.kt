package app.versecards.lyrics

import app.versecards.model.Card
import app.versecards.model.CardStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CardOperationsTest {
    private var counter = 0
    private val ops = CardOperations { "n${++counter}" }
    private val style = CardStyle(fontSizePx = 90f)

    private fun cards() = listOf(
        Card("a", listOf("a1", "a2", "a3")),
        Card("b", listOf("b1"), styleOverride = style),
        Card("c", listOf("c1", "c2")),
    )

    private fun flat(c: List<Card>) = c.flatMap { it.lines }

    @Test fun fromLinesAssignsUniqueIds() {
        val r = ops.fromLines(listOf(listOf("x"), listOf("y", "z")))
        assertEquals(2, r.map { it.id }.toSet().size)
        assertEquals(listOf("x", "y", "z"), flat(r))
    }

    @Test fun setTextSplitsOnNewlines() {
        val r = ops.setText(cards(), 1, "new1\nnew2")
        assertEquals(listOf("new1", "new2"), r[1].lines)
        assertEquals("b", r[1].id)
        assertEquals(style, r[1].styleOverride)
    }

    @Test fun setTextEmptyKeepsOneEmptyLine() {
        assertEquals(listOf(""), ops.setText(cards(), 0, "")[0].lines)
    }

    @Test fun setTextInvalidIndexUnchanged() {
        val c = cards()
        assertSame(c, ops.setText(c, 5, "x"))
        assertSame(c, ops.setText(c, -1, "x"))
    }

    @Test fun splitAtLine() {
        val c = cards()
        val r = ops.splitAtLine(c, 0, 1)
        assertEquals(4, r.size)
        assertEquals(listOf("a1"), r[0].lines)
        assertEquals(listOf("a2", "a3"), r[1].lines)
        assertNotEquals(r[0].id, r[1].id)
        assertEquals(flat(c), flat(r))
    }

    @Test fun splitAtLineKeepsStyleOverrideOnBothHalves() {
        val c = listOf(Card("x", listOf("1", "2"), style))
        val r = ops.splitAtLine(c, 0, 1)
        assertEquals(style, r[0].styleOverride)
        assertEquals(style, r[1].styleOverride)
    }

    @Test fun splitAtLineInvalidUnchanged() {
        val c = cards()
        assertSame(c, ops.splitAtLine(c, 0, 0))
        assertSame(c, ops.splitAtLine(c, 0, 3))
        assertSame(c, ops.splitAtLine(c, 1, 1))
        assertSame(c, ops.splitAtLine(c, 9, 1))
    }

    @Test fun splitAtOffsetBetweenLines() {
        val c = cards()
        val r = ops.splitAtOffset(c, 0, "a1\na2\na3", 3)!!
        assertEquals(listOf("a1"), r[0].lines)
        assertEquals(listOf("a2", "a3"), r[1].lines)
        assertEquals(4, r.size)
    }

    @Test fun splitAtOffsetMidLineDividesLine() {
        val r = ops.splitAtOffset(cards(), 0, "Hello world\nnext", 5)!!
        assertEquals(listOf("Hello"), r[0].lines)
        // Whitespace at the cut point is tolerated; the words themselves must be intact and in order.
        assertEquals(listOf("world", "next"), r[1].lines.map { it.trim() })
    }

    @Test fun splitAtOffsetBlankSideReturnsNull() {
        val c = cards()
        assertNull(ops.splitAtOffset(c, 0, "abc\ndef", 0))
        assertNull(ops.splitAtOffset(c, 0, "abc\ndef", 7))
        assertNull(ops.splitAtOffset(c, 0, "abc\n   ", 4))
        assertNull(ops.splitAtOffset(c, 99, "abc", 1))
    }

    @Test fun splitAtOffsetOutOfRangeOffsetClamped() {
        assertNull(ops.splitAtOffset(cards(), 0, "abc", 500))
    }

    @Test fun mergeWithNextConcatenatesAndKeepsFirstStyle() {
        val c = cards()
        val r = ops.mergeWithNext(c, 1)
        assertEquals(2, r.size)
        assertEquals(listOf("b1", "c1", "c2"), r[1].lines)
        assertEquals("b", r[1].id)
        assertEquals(style, r[1].styleOverride)
        assertEquals(flat(c), flat(r))
    }

    @Test fun mergeWithNextInvalidUnchanged() {
        val c = cards()
        assertSame(c, ops.mergeWithNext(c, 2))
        assertSame(c, ops.mergeWithNext(c, -1))
        val empty = emptyList<app.versecards.model.Card>()
        assertSame(empty, ops.mergeWithNext(empty, 0))
    }

    @Test fun splitThenMergeRoundTripsLines() {
        val c = cards()
        val r = ops.mergeWithNext(ops.splitAtLine(c, 0, 2), 0)
        assertEquals(c.map { it.lines }, r.map { it.lines })
    }

    @Test fun moveLastLineToNext() {
        val c = cards()
        val r = ops.moveLastLineToNext(c, 0)
        assertEquals(listOf("a1", "a2"), r[0].lines)
        assertEquals(listOf("a3", "b1"), r[1].lines)
        assertEquals(flat(c), flat(r))
    }

    @Test fun moveLastLineToNextRemovesEmptiedCard() {
        val c = cards()
        val r = ops.moveLastLineToNext(c, 1)
        assertEquals(2, r.size)
        assertEquals(listOf("b1", "c1", "c2"), r[1].lines)
        assertEquals(flat(c), flat(r))
    }

    @Test fun moveLastLineToNextOnLastCardUnchanged() {
        val c = cards()
        assertSame(c, ops.moveLastLineToNext(c, 2))
        assertSame(c, ops.moveLastLineToNext(c, 10))
    }

    @Test fun moveFirstLineToPrevious() {
        val c = cards()
        val r = ops.moveFirstLineToPrevious(c, 2)
        assertEquals(listOf("b1", "c1"), r[1].lines)
        assertEquals(listOf("c2"), r[2].lines)
        assertEquals(flat(c), flat(r))
    }

    @Test fun moveFirstLineToPreviousRemovesEmptiedCard() {
        val c = cards()
        val r = ops.moveFirstLineToPrevious(c, 1)
        assertEquals(2, r.size)
        assertEquals(listOf("a1", "a2", "a3", "b1"), r[0].lines)
        assertEquals(flat(c), flat(r))
    }

    @Test fun moveFirstLineToPreviousOnFirstCardUnchanged() {
        val c = cards()
        assertSame(c, ops.moveFirstLineToPrevious(c, 0))
        assertSame(c, ops.moveFirstLineToPrevious(c, -2))
    }

    @Test fun insertBlankAfter() {
        val c = cards()
        val r = ops.insertBlankAfter(c, 0)
        assertEquals(4, r.size)
        assertTrue(r[1].isBlank)
        assertEquals("a", r[0].id)
        assertEquals("b", r[2].id)
    }

    @Test fun insertBlankAtStartAndEnd() {
        val c = cards()
        assertTrue(ops.insertBlankAfter(c, -1).first().isBlank)
        assertTrue(ops.insertBlankAfter(c, 2).last().isBlank)
        assertEquals(1, ops.insertBlankAfter(emptyList(), -1).size)
    }

    @Test fun delete() {
        val r = ops.delete(cards(), 1)
        assertEquals(listOf("a", "c"), r.map { it.id })
    }

    @Test fun deleteInvalidUnchanged() {
        val c = cards()
        assertSame(c, ops.delete(c, 3))
        assertSame(c, ops.delete(c, -1))
    }

    @Test fun duplicateGetsNewIdSameContent() {
        val r = ops.duplicate(cards(), 1)
        assertEquals(4, r.size)
        assertEquals(r[1].lines, r[2].lines)
        assertEquals(style, r[2].styleOverride)
        assertNotEquals(r[1].id, r[2].id)
        assertEquals(r.size, r.map { it.id }.toSet().size)
    }

    @Test fun duplicateInvalidUnchanged() {
        val c = cards()
        assertSame(c, ops.duplicate(c, 3))
    }

    @Test fun moveReordersAsPermutation() {
        val c = cards()
        val r = ops.move(c, 0, 2)
        assertEquals(listOf("b", "c", "a"), r.map { it.id })
        assertEquals(flat(c).sorted(), flat(r).sorted())
        assertEquals(listOf("a", "b", "c"), ops.move(r, 2, 0).map { it.id })
    }

    @Test fun moveInvalidOrNoopUnchanged() {
        val c = cards()
        assertSame(c, ops.move(c, 1, 1))
        assertSame(c, ops.move(c, -1, 1))
        assertSame(c, ops.move(c, 0, 3))
    }

    @Test fun inputListIsNotMutated() {
        val c = cards()
        val snapshot = c.toList()
        ops.splitAtLine(c, 0, 1); ops.mergeWithNext(c, 0); ops.delete(c, 0); ops.move(c, 0, 2)
        ops.moveLastLineToNext(c, 0); ops.insertBlankAfter(c, 0); ops.duplicate(c, 0)
        assertEquals(snapshot, c)
    }
}
