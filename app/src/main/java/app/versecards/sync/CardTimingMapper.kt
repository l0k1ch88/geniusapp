package app.versecards.sync

import app.versecards.lyrics.CardGenerator
import app.versecards.lyrics.LyricsParser
import app.versecards.model.Project
import app.versecards.video.LrcLine

data class LineAlignment(val lineTimes: List<Long?>, val coverage: Float)

data class CardMapping(val timings: Map<String, Long>, val timedCards: Int, val coverage: Float)

object CardTimingMapper {
    private const val MAX_LINE_LENGTH = 500
    private const val GAP_PENALTY = -0.2
    private const val SCORE_TOLERANCE = 1e-9
    private const val SKIP_LRC: Byte = 0
    private const val SKIP_LYRIC: Byte = 1
    private const val MATCH: Byte = 2

    fun alignLines(lyrics: String, lrc: List<LrcLine>): LineAlignment {
        val lyricLines = LyricsParser.parse(lyrics).flatMap { stanza ->
            stanza.lines.map { normalizeForAlignment(it) }
        }
        val timedLines = lrc.mapNotNull { line ->
            val text = LyricsParser.cleanLine(line.text)
            if (LyricsParser.isSectionLabel(text)) return@mapNotNull null
            val normalized = normalizeForAlignment(text)
            if (normalized.isEmpty()) null else line.copy(text = normalized)
        }
        val lineTimes = MutableList<Long?>(lyricLines.size) { null }
        if (lyricLines.isEmpty() || timedLines.isEmpty()) return LineAlignment(lineTimes, 0f)

        // Needleman–Wunsch needs only two score rows and a direction per cell for traceback.
        val directions = Array(lyricLines.size) { ByteArray(timedLines.size) }
        var previous = DoubleArray(timedLines.size + 1) { it * GAP_PENALTY }
        var current = DoubleArray(previous.size)
        for ((lyricIndex, lyric) in lyricLines.withIndex()) {
            current[0] = (lyricIndex + 1) * GAP_PENALTY
            for ((lrcIndex, timed) in timedLines.withIndex()) {
                val column = lrcIndex + 1
                var best = current[column - 1] + GAP_PENALTY
                var direction = SKIP_LRC
                val skipLyric = previous[column] + GAP_PENALTY
                if (skipLyric > best + SCORE_TOLERANCE) {
                    best = skipLyric
                    direction = SKIP_LYRIC
                }
                val similarity = TextMatch.normalizedSimilarity(lyric, timed.text)
                val match = previous[column - 1] + similarity
                // On a tie, keep the alignment already found in an earlier prefix.
                if (similarity >= TextMatch.MIN_SIMILARITY && match > best + SCORE_TOLERANCE) {
                    best = match
                    direction = MATCH
                }
                current[column] = best
                directions[lyricIndex][lrcIndex] = direction
            }
            val completed = current
            current = previous
            previous = completed
        }

        var lyricIndex = lyricLines.lastIndex
        var lrcIndex = timedLines.lastIndex
        var matched = 0
        while (lyricIndex >= 0 && lrcIndex >= 0) {
            when (directions[lyricIndex][lrcIndex]) {
                MATCH -> {
                    lineTimes[lyricIndex--] = timedLines[lrcIndex--].timeMs
                    matched++
                }
                SKIP_LYRIC -> lyricIndex--
                SKIP_LRC -> lrcIndex--
            }
        }
        return LineAlignment(lineTimes, matched.toFloat() / lyricLines.size)
    }

    fun cardLineSpans(project: Project): List<IntRange?> {
        if (project.cards.isEmpty()) return emptyList()
        if (!project.cardsEditedSinceGeneration && project.generatedSignature == project.currentSignature) {
            val generated = CardGenerator.generateWithSourceLines(project.lyrics, project.splitSettings)
            if (project.cards.size == generated.size) {
                return generated.map { card ->
                    if (card.firstLyricLine < 0) null else card.firstLyricLine..card.lastLyricLine
                }
            }
        }

        val lyrics = LyricsParser.parse(project.lyrics).flatMap { stanza -> stanza.lines.map(TextMatch::normalize) }
        var nextLyricLine = 0
        return project.cards.map { card ->
            val lines = card.lines.mapNotNull { rawLine ->
                val line = LyricsParser.cleanLine(rawLine)
                if (line.isEmpty() || LyricsParser.isSectionLabel(line)) null else TextMatch.normalize(line)
            }
            val firstLine = lines.firstOrNull() ?: return@map null
            val first = (nextLyricLine until lyrics.size).firstOrNull { matchesCardLine(firstLine, lyrics[it]) }
                ?: return@map null
            var matched = 1
            while (matched < lines.size && first + matched < lyrics.size &&
                matchesCardLine(lines[matched], lyrics[first + matched])
            ) {
                matched++
            }
            nextLyricLine = first + matched
            first until nextLyricLine
        }
    }

    fun map(project: Project, lineTimes: List<Long?>, leadMs: Long = 0L): CardMapping {
        val spans = cardLineSpans(project)
        val timings = buildMap {
            for ((index, span) in spans.withIndex()) {
                val time = span?.let { lineTimes.getOrNull(it.first) } ?: continue
                put(project.cards[index].id, (time - leadMs).coerceAtLeast(0L))
            }
        }
        val coverage = if (spans.isEmpty()) 0f else timings.size.toFloat() / spans.size
        return CardMapping(timings, timings.size, coverage)
    }

    private fun normalizeForAlignment(line: String): String =
        if (line.codePointCount(0, line.length) > MAX_LINE_LENGTH) "" else TextMatch.normalize(line)

    private fun matchesCardLine(cardLine: String, lyricLine: String): Boolean =
        TextMatch.normalizedSimilarity(cardLine, lyricLine) >= TextMatch.PREFIX_SIMILARITY
}
