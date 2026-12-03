package app.versecards.video

import app.versecards.model.Card
import app.versecards.model.VideoSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackCuesTest {
    private val cards = listOf("a", "b", "c").map { Card(it, listOf(it)) }
    private val settings = VideoSettings(
        startMs = 2_000,
        endMs = 8_000,
        cardTimings = mapOf("a" to 3_000L, "b" to 5_000L, "c" to 8_000L),
    )
    private val timeline = VideoTimeline.build(cards, settings)

    @Test fun intro_isMinusOne() {
        assertEquals(-1, PlaybackCues.activeCard(timeline, 1_999))
        assertEquals(-1, PlaybackCues.activeCard(timeline, 2_999))
        val noIntro = VideoTimeline.build(cards, settings.copy(startMs = 3_000))
        assertEquals(-1, PlaybackCues.activeCard(noIntro, 2_999))
    }

    @Test fun boundary_isLaterCard() {
        assertEquals(0, PlaybackCues.activeCard(timeline, 3_000))
        assertEquals(0, PlaybackCues.activeCard(timeline, 4_999))
        assertEquals(1, PlaybackCues.activeCard(timeline, 5_000))
    }

    @Test fun pastEnd_isLastCard() {
        assertEquals(1, PlaybackCues.activeCard(timeline, 8_000))
        assertEquals(1, PlaybackCues.activeCard(timeline, 12_000))
    }

    @Test fun emptyTimeline() {
        val empty = VideoTimeline.build(emptyList(), settings)
        assertEquals(-1, PlaybackCues.activeCard(empty, 5_000))
        assertNull(PlaybackCues.cardSongRange(empty, 0))
    }

    @Test fun cardSongRange_outsideExcerpt_null() {
        val excerpt = VideoTimeline.build(cards, settings.copy(startMs = 5_200))
        assertNull(PlaybackCues.cardSongRange(excerpt, -1))
        assertNull(PlaybackCues.cardSongRange(excerpt, 0))
        assertNull(PlaybackCues.cardSongRange(excerpt, 2))
        assertEquals(5_200L until 8_000L, PlaybackCues.cardSongRange(excerpt, 1))
        assertEquals(3_000L until 5_000L, PlaybackCues.cardSongRange(timeline, 0))
    }
}
