package app.versecards.export

import app.versecards.model.Project
import app.versecards.video.VideoTimeline
import java.math.BigDecimal
import java.util.Locale

object TimingSheet {
    data class Row(val fileName: String, val startMs: Long, val endMs: Long, val songStartMs: Long, val text: String)

    fun rows(project: Project): List<Row> {
        val fps = project.video.fps
        if (fps <= 0 || project.cards.none { it.id in project.video.cardTimings }) return emptyList()
        val timeline = VideoTimeline.build(project.cards, project.video)
        return timeline.segments
            .filter { it.cardIndex >= 0 && it.containsVideoFrame(fps) }
            .map { segment ->
                Row(
                    fileName = ExportNaming.fileName(segment.cardIndex, project.cards.size),
                    startMs = segment.startMs,
                    endMs = segment.endMs,
                    songStartMs = timeline.songStartMs + segment.startMs,
                    text = project.cards[segment.cardIndex].lines.joinToString(" / "),
                )
            }
    }

    fun csv(rows: List<Row>): String = buildString {
        appendLine("file,start,end,song_start,text")
        for (row in rows) {
            appendLine(
                listOf(csvField(row.fileName), seconds(row.startMs), seconds(row.endMs), seconds(row.songStartMs), csvField(row.text))
                    .joinToString(","),
            )
        }
    }

    fun lrc(rows: List<Row>, project: Project): String = buildString {
        appendLine("[ti:${project.title}]")
        appendLine("[ar:${project.artist}]")
        for (row in rows) {
            val minutes = row.startMs / 60_000
            val seconds = row.startMs / 1_000 % 60
            val hundredths = row.startMs / 10 % 100
            appendLine(String.format(Locale.ROOT, "[%02d:%02d.%02d]%s", minutes, seconds, hundredths, row.text))
        }
    }

    private fun seconds(ms: Long): String = BigDecimal.valueOf(ms, 3).toPlainString()

    private fun csvField(value: String): String =
        if (value.any { it == ',' || it == '"' || it == '\r' || it == '\n' }) {
            "\"${value.replace("\"", "\"\"")}\""
        } else {
            value
        }
}
