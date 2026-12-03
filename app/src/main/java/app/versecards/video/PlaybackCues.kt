package app.versecards.video

object PlaybackCues {
    fun activeCard(timeline: Timeline, songPositionMs: Long): Int {
        if (songPositionMs < timeline.songStartMs) return -1
        val videoPositionMs = songPositionMs - timeline.songStartMs
        return timeline.segmentAt(videoPositionMs)
            ?.takeIf { videoPositionMs >= it.startMs }
            ?.cardIndex ?: -1
    }

    fun cardSongRange(timeline: Timeline, cardIndex: Int): LongRange? {
        if (cardIndex < 0) return null
        val segment = timeline.segments.firstOrNull { it.cardIndex == cardIndex } ?: return null
        // The cut belongs to the next segment, so this range ends just before it.
        return (timeline.songStartMs + segment.startMs) until (timeline.songStartMs + segment.endMs)
    }
}
