package app.versecards.video

import app.versecards.lyrics.SelectionPlacement
import app.versecards.model.Card
import app.versecards.model.VideoSettings
import org.junit.Assert.*
import org.junit.Test

class LyricVideoTest {
    private val cards = listOf("One", "Two", "Three", "Four").map { Card(it, listOf(it)) }

    @Test fun interpolatesBetweenStampsAndAddsIntroAndTail() {
        val settings = VideoSettings(startMs = 1000, defaultCardMs = 1000, cardTimings = mapOf("One" to 2000L, "Three" to 4000L))
        val timeline = VideoTimeline.build(cards, settings)
        assertEquals(listOf(2000L, 3000L, 4000L, 5000L), VideoTimeline.resolveCardTimes(cards, settings).first)
        assertEquals(-1, timeline.segmentAt(999)?.cardIndex)
        assertEquals(0, timeline.segmentAt(1000)?.cardIndex)
        assertEquals(5000L, timeline.durationMs)
    }

    @Test fun cropsEarlierLyricsAtExcerptStartAndNeverExtendsIntroPastEnd() {
        val settings = VideoSettings(startMs = 4000, endMs = 4500, cardTimings = mapOf("One" to 1000L, "Two" to 2000L, "Three" to 5000L))
        val clip = VideoTimeline.build(cards, settings)
        assertEquals(listOf(TimelineSegment(1, 0, 500)), clip.segments)
        val intro = VideoTimeline.build(cards, settings.copy(cardTimings = mapOf("One" to 6000L)))
        assertEquals(listOf(TimelineSegment(-1, 0, 500)), intro.segments)
    }

    @Test fun warnsAndKeepsOrderForBackwardsStamps() {
        val (times, conflicts) = VideoTimeline.resolveCardTimes(cards, VideoSettings(cardTimings = mapOf("One" to 1000L, "Two" to 750L)))
        assertEquals(listOf(1), conflicts)
        assertEquals(1300L, times[1])
    }

    @Test fun findsWhichCardsHaveAFrameInTheExcerpt() {
        val settings = VideoSettings(endMs = 5000, cardTimings = mapOf("One" to 0L, "Two" to 4966L, "Three" to 5266L))
        val clip = VideoTimeline.build(cards, settings)
        assertTrue(clip.segments.last().containsVideoFrame(30))
        assertFalse(TimelineSegment(1, 4995, 5000).containsVideoFrame(30))
    }

    @Test fun evenlySpacedCardsFillSilentClip() {
        val settings = VideoSettings(defaultCardMs = 1200)
        val clip = VideoTimeline.build(cards, settings)
        assertEquals(4800L, clip.durationMs)
        assertEquals(listOf(0L, 1200L, 2400L, 3600L), VideoTimeline.spaceEvenly(cards, 0, clip.durationMs).values.toList())
    }

    @Test fun matchesRepeatedLyricsInOrderAndIgnoresMetadata() {
        val stamped = LrcParser.parse("[ar:artist]\n[00:01.5][00:02.55] Two!\n[01:00.003] Four\n[02:00] End")
        assertEquals(listOf(1500L, 2550L, 60003L, 120000L), stamped.map { it.timeMs })
        val repeated = listOf(Card("a", listOf("two")), Card("b", listOf("TWO.")), cards.last())
        assertEquals(mapOf("a" to 1500L, "b" to 2550L, "Four" to 60003L), LrcParser.matchToCards(stamped, repeated))
    }

    @Test fun selectionIgnoresLabelsBlankLinesAndPartialWords() {
        val lyrics = "[Verse]\r\nOne\r\n\r\nTwo"
        assertEquals(1, SelectionPlacement.insertIndex(lyrics, lyrics.indexOf("Two") + 1, cards))
        assertEquals(0, SelectionPlacement.insertIndex(lyrics, lyrics.indexOf("One") + 2, cards))
    }
}
