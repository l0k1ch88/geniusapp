package app.versecards.video

import app.versecards.model.BeatGrid
import app.versecards.model.BeatSnapMode
import app.versecards.model.Card
import app.versecards.model.VideoSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoTimelineBeatSnapTest {
    private val cards = listOf("a", "b", "c").map { Card(it, listOf(it)) }
    private val grid = BeatGrid("song.wav", 120.0, listOf(1000L, 2000L, 3000L), listOf(1000L, 3000L))
    private val settings = VideoSettings(
        audioFileName = grid.audioFileName,
        audioDurationMs = 4000,
        startMs = 500,
        cardTimings = mapOf("a" to 1100L, "b" to 2050L, "c" to 3040L),
        beatGrid = grid,
        beatSnap = BeatSnapMode.BEAT,
    )
    private val resolved = listOf(1100L, 2050L, 3040L)
    private val snapped = listOf(1000L, 2000L, 3000L)

    @Test fun snapOff_equalsCurrentBehaviour() {
        val off = settings.copy(beatSnap = BeatSnapMode.OFF)
        assertEquals(resolved, VideoTimeline.effectiveCardTimes(cards, off))
        assertEquals(VideoTimeline.build(cards, settings.copy(beatGrid = null)), VideoTimeline.build(cards, off))
    }

    @Test fun snapBeat_movesCutsOntoBeats() {
        assertEquals(snapped, VideoTimeline.effectiveCardTimes(cards, settings))
        assertEquals(resolved, VideoTimeline.resolveCardTimes(cards, settings).first)
    }

    @Test fun snapBar_usesDownbeats_fallsBackToBeats() {
        val bar = settings.copy(beatSnap = BeatSnapMode.BAR)
        assertEquals(listOf(1000L, 2050L, 3000L), VideoTimeline.effectiveCardTimes(cards, bar))
        assertEquals(snapped, VideoTimeline.effectiveCardTimes(cards, bar.copy(beatGrid = grid.copy(downbeatsMs = emptyList()))))
    }

    @Test fun gridForOtherAudio_ignored() {
        assertEquals(resolved, VideoTimeline.effectiveCardTimes(cards, settings.copy(audioFileName = "replacement.wav")))
    }

    @Test fun emptyGrid_ignored() {
        val empty = grid.copy(beatsMs = emptyList(), downbeatsMs = emptyList())
        assertEquals(resolved, VideoTimeline.effectiveCardTimes(cards, settings.copy(beatGrid = empty)))
    }

    @Test fun unsnappedCards_keepTime() {
        val locked = settings.copy(unsnappedCardIds = setOf("b"))
        assertEquals(listOf(1000L, 2050L, 3000L), VideoTimeline.effectiveCardTimes(cards, locked))
    }

    @Test fun build_usesEffectiveTimes() {
        val segments = VideoTimeline.build(cards, settings).segments
        assertEquals(
            listOf(TimelineSegment(-1, 0, 500), TimelineSegment(0, 500, 1500),
                TimelineSegment(1, 1500, 2500), TimelineSegment(2, 2500, 3500)),
            segments,
        )
    }

    @Test fun build_reportsOutOfOrderFromResolvedTimings() {
        val backwards = settings.copy(cardTimings = settings.cardTimings + ("b" to 900L))
        val timeline = VideoTimeline.build(cards, backwards)
        assertEquals(listOf(1), timeline.outOfOrder)
        assertEquals(listOf(1000L, 1400L, 3000L), VideoTimeline.effectiveCardTimes(cards, backwards))
    }

    @Test fun isSnapped_flags() {
        val mixed = settings.copy(
            cardTimings = settings.cardTimings + ("a" to 1000L),
            unsnappedCardIds = setOf("b"),
        )
        assertEquals(listOf(false, false, true), VideoTimeline.isSnapped(cards, mixed))
    }
}
