package app.versecards.sync

import app.versecards.lyrics.CardGenerator
import app.versecards.lyrics.LyricsParser
import app.versecards.model.Project
import app.versecards.video.LrcLine
import kotlin.math.abs

data class LineAlignment(val lineTimes: List<Long?>, val coverage: Float)

data class CardMapping(val timings: Map<String, Long>, val timedCards: Int, val coverage: Float)

object CardTimingMapper {
    private const val GAP_PENALTY = -0.2
    private const val OVERLAP_PENALTY = 0.5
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

    fun cardLineSpans(project: Project): List<IntRange?> =
        generatedCardLineSpans(project) ?: editedCardLineSpans(project)

    private fun generatedCardLineSpans(project: Project): List<IntRange?>? {
        if (project.cards.isEmpty()) return emptyList()
        if (!project.cardsEditedSinceGeneration && project.generatedSignature == project.currentSignature) {
            val generated = CardGenerator.generateWithSourceLines(project.lyrics, project.splitSettings)
            if (project.cards.size == generated.size) {
                return generated.map { card ->
                    if (card.firstLyricLine < 0) null else card.firstLyricLine..card.lastLyricLine
                }
            }
        }
        return null
    }

    private data class Placement(val span: IntRange, val score: Double)

    private class PlacementPath(
        val cardIndex: Int,
        val span: IntRange,
        val score: Double,
        val next: PlacementPath?,
    )

    private fun editedCardLineSpans(project: Project): List<IntRange?> {
        val lyrics = LyricsParser.parse(project.lyrics).flatMap { stanza ->
            stanza.lines.map(TextMatch::normalizeLyricLine)
        }
        val scoresByCardLine = mutableMapOf<String, FloatArray>()
        val placements = project.cards.map { card ->
            val lineScores = card.lines.mapNotNull { rawLine ->
                val line = LyricsParser.cleanLine(rawLine)
                if (line.isEmpty() || LyricsParser.isSectionLabel(line)) return@mapNotNull null
                val normalized = TextMatch.normalize(line)
                scoresByCardLine.getOrPut(normalized) {
                    FloatArray(lyrics.size) { TextMatch.editedCardLineScore(normalized, lyrics[it]) }
                }
            }
            if (lineScores.isEmpty()) emptyList() else cardPlacements(lineScores, lyrics.size)
        }
        return choosePlacements(placements, lyrics.size)
    }

    private fun cardPlacements(lineScores: List<FloatArray>, lyricCount: Int): List<Placement> = buildList {
        for (start in 0 until lyricCount) {
            var matched = 0
            var score = 0.0
            while (matched < lineScores.size && start + matched < lyricCount) {
                val lineScore = lineScores[matched][start + matched]
                if (lineScore == 0f) break
                score += lineScore
                matched++
            }
            if (matched > 0) add(Placement(start until start + matched, score))
        }
    }

    private fun choosePlacements(placements: List<List<Placement>>, lyricCount: Int): List<IntRange?> {
        val previousSpans = placements.flatMap { options -> options.map { it.span } }.distinct() + listOf(null)
        val stateBySpan = previousSpans.withIndex().associate { (index, span) -> span to index }
        val bestScores = DoubleArray(previousSpans.size)
        val bestPaths = arrayOfNulls<PlacementPath>(previousSpans.size)

        // Work backwards so each state can compare complete suffixes on a tie. The whole previous
        // span matters because two placements with the same start can overlap by different amounts.
        for (cardIndex in placements.indices.reversed()) {
            if (placements[cardIndex].isEmpty()) continue
            val candidates = arrayOfNulls<PlacementPath>(lyricCount)
            for (placement in placements[cardIndex]) {
                val state = stateBySpan.getValue(placement.span)
                candidates[placement.span.first] =
                    PlacementPath(cardIndex, placement.span, placement.score + bestScores[state], bestPaths[state])
            }

            // Cache the best choice at or after each start so disjoint spans need one lookup.
            val bestAtOrAfter = arrayOfNulls<PlacementPath>(lyricCount + 1)
            for (start in candidates.indices.reversed()) {
                val candidate = candidates[start]
                val later = bestAtOrAfter[start + 1]
                bestAtOrAfter[start] = if (candidate != null &&
                    (later == null || candidate.score >= later.score - SCORE_TOLERANCE)
                ) candidate else later
            }

            // Keeping the previous row's answer skips this card. All candidate tails came from that row.
            for ((state, previous) in previousSpans.withIndex()) {
                val disjoint = bestAtOrAfter[(previous?.last ?: -1) + 1]
                if (disjoint != null && isBetter(disjoint, disjoint.score, bestPaths[state], bestScores[state])) {
                    bestScores[state] = disjoint.score
                    bestPaths[state] = disjoint
                }

                if (previous == null) continue
                for (start in previous) {
                    val candidate = candidates[start] ?: continue
                    val overlap = minOf(previous.last, candidate.span.last) - start + 1
                    val score = candidate.score - OVERLAP_PENALTY * overlap
                    if (isBetter(candidate, score, bestPaths[state], bestScores[state])) {
                        bestScores[state] = score
                        bestPaths[state] = candidate
                    }
                }
            }
        }

        val spans = MutableList<IntRange?>(placements.size) { null }
        var path = bestPaths.last()
        while (path != null) {
            spans[path.cardIndex] = path.span
            path = path.next
        }
        return spans
    }

    private fun isBetter(candidate: PlacementPath, score: Double, best: PlacementPath?, bestScore: Double): Boolean {
        val difference = score - bestScore
        return difference > SCORE_TOLERANCE ||
            (abs(difference) <= SCORE_TOLERANCE && startsBeforeOrEqual(candidate, best))
    }

    private fun startsBeforeOrEqual(left: PlacementPath, right: PlacementPath?): Boolean {
        var a: PlacementPath? = left
        var b = right
        while (a !== b && a != null && b != null) {
            if (a.span.first != b.span.first) return a.span.first < b.span.first
            a = a.next
            b = b.next
        }
        return a == null || a === b
    }

    fun map(project: Project, lineTimes: List<Long?>, leadMs: Long = 0L): CardMapping {
        val generatedSpans = generatedCardLineSpans(project)
        val spans = generatedSpans ?: editedCardLineSpans(project)
        val timings = buildMap {
            var previousStart = -1
            for ((index, span) in spans.withIndex()) {
                val start = span?.first ?: continue
                if (generatedSpans == null && start == previousStart) continue
                previousStart = start
                val time = lineTimes.getOrNull(start) ?: continue
                put(project.cards[index].id, (time - leadMs).coerceAtLeast(0L))
            }
        }
        val coverage = if (spans.isEmpty()) 0f else timings.size.toFloat() / spans.size
        return CardMapping(timings, timings.size, coverage)
    }

    private fun normalizeForAlignment(line: String): String = TextMatch.normalizeLyricLine(line)
}
