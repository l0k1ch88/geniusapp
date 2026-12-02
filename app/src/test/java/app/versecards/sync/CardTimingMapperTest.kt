package app.versecards.sync

import app.versecards.lyrics.CardGenerator
import app.versecards.model.Card
import app.versecards.model.Project
import app.versecards.model.SplitMode
import app.versecards.model.SplitSettings
import app.versecards.video.LrcLine
import org.junit.Assert.assertEquals
import org.junit.Test

class CardTimingMapperTest {
    @Test fun byLines_1_2_4() {
        val lyrics = "Sunrise\nFeather\nTonight\n\nMorning\nDancing"
        val times = listOf(100L, 200L, 300L, 400L, 500L)
        val cases = mapOf(
            1 to listOf(0..0, 1..1, 2..2, 3..3, 4..4),
            2 to listOf(0..1, 2..2, 3..4),
            4 to listOf(0..2, 3..4),
        )
        for ((size, spans) in cases) {
            val project = generatedProject(lyrics, SplitSettings(linesPerCard = size))
            assertEquals(spans, CardTimingMapper.cardLineSpans(project))
            val expected = spans.mapIndexed { index, span -> "card-$index" to times[span.first] }.toMap()
            assertEquals(expected, CardTimingMapper.map(project, times).timings)
        }
    }

    @Test fun byStanza_withoutSectionTags_usesBlankLineBlocks() {
        val project = generatedProject("Sunrise\nFeather\n\n\nMorning\nDancing", SplitSettings(SplitMode.STANZA))
        assertEquals(listOf(0..1, 2..3), CardTimingMapper.cardLineSpans(project))
        assertEquals(mapOf("card-0" to 100L, "card-1" to 300L), CardTimingMapper.map(project, times).timings)
    }

    @Test fun byStanza_withLabelsShown() {
        val project = generatedProject(
            "[Intro]\n[Verse]\nSunrise\nFeather\n[Chorus]\nMorning\nDancing\n[Outro]",
            SplitSettings(SplitMode.STANZA, includeSectionLabels = true),
        )
        assertEquals(listOf(0..0, 0..1, 2..3, null), CardTimingMapper.cardLineSpans(project))
        assertEquals(
            mapOf("card-0" to 100L, "card-1" to 100L, "card-2" to 300L),
            CardTimingMapper.map(project, times).timings,
        )
    }

    @Test fun manual_breaksAndLabels() {
        val project = generatedProject(
            "[Verse]\nSunrise\nFeather\n[Chorus]\nMorning\nDancing",
            SplitSettings(SplitMode.MANUAL, includeSectionLabels = true, manualBreaks = listOf(1, 3)),
        )
        assertEquals(listOf(0..0, 1..1, 2..3), CardTimingMapper.cardLineSpans(project))
        assertEquals(
            mapOf("card-0" to 100L, "card-1" to 200L, "card-2" to 300L),
            CardTimingMapper.map(project, times).timings,
        )
    }

    @Test fun repeatedChorus_getsEachOccurrence() {
        val lyrics = "[Chorus]\nHold on\nCome home\n\n[Verse]\nBright sky\n\n[Chorus]\nHold on\nCome home"
        val alignment = CardTimingMapper.alignLines(
            lyrics,
            timed("[Chorus]", "Hold on", "Come home", " \t", "Bright sky", "[Chorus]", "Hold on", "Come home"),
        )
        assertEquals(LineAlignment(listOf(200L, 300L, 500L, 700L, 800L), 1f), alignment)
        val project = generatedProject(lyrics, SplitSettings(SplitMode.STANZA))
        assertEquals(
            mapOf("card-0" to 200L, "card-1" to 500L, "card-2" to 700L),
            CardTimingMapper.map(project, alignment.lineTimes).timings,
        )
    }

    @Test fun plainSyncedWordingDrift_stillMatches() {
        val alignment = CardTimingMapper.alignLines(
            "We dance through thunder\nWait for the sunrise\nLet it go!",
            timed("Instrumental", "We danced through thunder", "Wait for the morning sunrise", "Let it go"),
        )
        assertEquals(LineAlignment(listOf(200L, 300L, 400L), 1f), alignment)
    }

    @Test fun alignment_prefersGlobalMatchOverFirstPrefix() {
        val alignment = CardTimingMapper.alignLines(
            "Keep going\nStay here",
            timed("Keep", "Keep going", "Stay here"),
        )
        assertEquals(LineAlignment(listOf(200L, 300L), 1f), alignment)
    }

    @Test fun alignment_neverMatchesLinesLongerThan500Characters() {
        val longest = "z".repeat(499) + "🎵"
        val lyrics = "${"x".repeat(501)}\n$longest\nA short line\nFinal lyric"
        val alignment = CardTimingMapper.alignLines(
            lyrics,
            timed("x", longest, "A short line ${"y".repeat(501)}", "Final lyric"),
        )
        assertEquals(LineAlignment(listOf(null, 200L, null, 400L), 0.5f), alignment)
    }

    @Test fun coverage_reported() {
        val lyrics = "Sunrise\nFeather\nMorning\nDancing"
        val alignment = CardTimingMapper.alignLines(lyrics, timed("Sunrise", "Feather"))
        assertEquals(LineAlignment(listOf(100L, 200L, null, null), 0.5f), alignment)
        val project = generatedProject(lyrics, SplitSettings(SplitMode.MANUAL, manualBreaks = listOf(0, 1)))
        val mapping = CardTimingMapper.map(project, alignment.lineTimes)
        assertEquals(2, mapping.timedCards)
        assertEquals(2f / 3, mapping.coverage, 0.0001f)
        assertEquals(LineAlignment(emptyList(), 0f), CardTimingMapper.alignLines("[Intro]", timed("Sunrise")))
        assertEquals(CardMapping(emptyMap(), 0, 0f), CardTimingMapper.map(Project(id = "empty"), times))
    }

    @Test fun editedCards_fallBackToText() {
        val original = generatedProject("Sunrise\nFeather\nMorning\nDancing", SplitSettings(linesPerCard = 1))
        val project = original.copy(
            cards = listOf(
                Card("a", listOf("[Verse]", "Feather", "Morning", "Different ending")),
                Card("b", listOf("Dancing")),
            ),
            cardsEditedSinceGeneration = true,
        )
        assertEquals(listOf(1..2, 3..3), CardTimingMapper.cardLineSpans(project))
        assertEquals(mapOf("a" to 200L, "b" to 400L), CardTimingMapper.map(project, times).timings)
        val sameCount = original.copy(
            cards = original.cards.drop(1) + Card("custom", listOf("Different ending")),
            cardsEditedSinceGeneration = true,
        )
        assertEquals(listOf(1..1, 2..2, 3..3, null), CardTimingMapper.cardLineSpans(sameCount))
    }

    @Test fun staleSignatureOrUnexpectedCardCount_fallsBackToText() {
        val original = generatedProject("Sunrise\nFeather\nMorning", SplitSettings(linesPerCard = 1))
        val stale = original.copy(lyrics = "Feather\nMorning\nDancing")
        assertEquals(listOf(null, 0..0, 1..1), CardTimingMapper.cardLineSpans(stale))
        val fewerCards = original.copy(cards = original.cards.drop(1))
        assertEquals(listOf(1..1, 2..2), CardTimingMapper.cardLineSpans(fewerCards))
    }

    @Test fun cardFromSelection_matchesByPrefix() {
        val project = Project(
            id = "song",
            lyrics = "Sunrise\nHold on a little longer\nDancing",
            cards = listOf(Card("selection", listOf("Hold on"))),
            cardsEditedSinceGeneration = true,
        )
        assertEquals(listOf(1..1), CardTimingMapper.cardLineSpans(project))
        assertEquals(mapOf("selection" to 200L), CardTimingMapper.map(project, times).timings)
    }

    @Test fun unmatchedCard_isAbsent() {
        val project = Project(
            id = "song",
            lyrics = "Sunrise\nFeather",
            cards = listOf(
                Card("custom", listOf("[Verse]", "Unrelated")),
                Card("label", listOf("[Chorus]")),
                Card("matched", listOf("Sunrise")),
            ),
        )
        assertEquals(listOf(null, null, 0..0), CardTimingMapper.cardLineSpans(project))
        assertEquals(mapOf("matched" to 100L), CardTimingMapper.map(project, times).timings)
    }

    @Test fun leadMs_appliedAndClamped() {
        val project = generatedProject("Sunrise\nFeather", SplitSettings(linesPerCard = 1))
        assertEquals(
            mapOf("card-0" to 0L, "card-1" to 50L),
            CardTimingMapper.map(project, times, leadMs = 150L).timings,
        )
    }

    @Test fun alignmentResult_mapsByIndex_withNullLines() {
        val project = generatedProject("Stars\nSky\n\nMoon\n\nDusk", SplitSettings(SplitMode.STANZA))
        assertEquals(
            mapOf("card-1" to 300L),
            CardTimingMapper.map(project, listOf(null, 200L, 300L)).timings,
        )
    }

    @Test fun cyrillicLyrics_match() {
        val lyrics = "[Куплет]\nПʼять хвилин 🇺🇦\nЩе не згасло сонце"
        val alignment = CardTimingMapper.alignLines(lyrics, timed("п’ять хвилин", "ЩЕ НЕ ЗГАСЛО СОНЦЕ!"))
        assertEquals(LineAlignment(listOf(100L, 200L), 1f), alignment)
    }

    private val times = listOf(100L, 200L, 300L, 400L)

    private fun timed(vararg lines: String): List<LrcLine> =
        lines.mapIndexed { index, line -> LrcLine((index + 1) * 100L, line) }

    private fun generatedProject(lyrics: String, settings: SplitSettings): Project = Project(
        id = "song",
        lyrics = lyrics,
        splitSettings = settings,
        cards = CardGenerator.generate(lyrics, settings).mapIndexed { index, lines -> Card("card-$index", lines) },
        generatedSignature = Project.signatureOf(lyrics, settings),
    )
}
