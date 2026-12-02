package app.versecards.beat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class BeatSnapTest {
    @Test fun prefersBeatAtOrBefore() {
        assertEquals(listOf(900L), snap(listOf(1000L), listOf(1010L, 880L, 900L)))
        assertEquals(listOf(1000L), snap(listOf(1000L), listOf(1000L)))
    }

    @Test fun fallsBackToLaterWithinHalfWindow() {
        assertEquals(listOf(1060L), snap(listOf(1000L), listOf(879L, 1060L, 1070L)))
    }

    @Test fun outsideWindow_unchanged() {
        assertEquals(listOf(1000L), snap(listOf(1000L), listOf(879L, 1061L)))
    }

    @Test fun lockedIndices_unchanged() {
        val times = listOf(1000L, 1400L)
        assertEquals(listOf(1000L, 1360L), snap(times, listOf(900L, 1360L), locked = setOf(0)))
        assertEquals(listOf(1000L, 1400L), times)
    }

    @Test fun neverReordersOrBreaksMinGap() {
        assertEquals(listOf(1000L, 1120L), snap(listOf(1000L, 1120L), listOf(1020L), minGapMs = 100L))
        assertEquals(listOf(1000L, 1100L), snap(listOf(1000L, 1150L), listOf(1100L), minGapMs = 100L))
        assertEquals(listOf(1000L, 1150L), snap(listOf(1000L, 1150L), listOf(1099L), minGapMs = 100L))
    }

    @Test fun collisionOnSameBeat_laterKeepsTime() {
        assertEquals(listOf(1000L, 1110L), snap(listOf(1030L, 1110L), listOf(1000L), minGapMs = 80L))
    }

    @Test fun emptyGrid_identity() {
        val times = listOf(1000L, 1400L)
        assertSame(times, snap(times, emptyList()))
    }

    private fun snap(
        times: List<Long>,
        grid: List<Long>,
        minGapMs: Long = 50L,
        locked: Set<Int> = emptySet(),
    ): List<Long> = BeatSnap.apply(times, grid, windowMs = 120L, minGapMs = minGapMs, locked = locked)
}
