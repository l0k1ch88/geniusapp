package app.versecards.sync

import app.versecards.lyrics.LyricsParser
import app.versecards.video.LrcLine
import java.util.Locale

data class LrcDocument(
    val lines: List<LrcLine>,
    val offsetMs: Long,
    val metadata: Map<String, String>,
) {
    val lyricLines: List<LrcLine>
        get() = lines.filter { it.text.isNotEmpty() }

    fun lengthMs(): Long? = metadata["length"]?.let { LENGTH.matchEntire(it)?.timeMs() }

    fun toPlainLyrics(): String = buildString {
        val emitted = mutableSetOf<LrcLine>()
        var stanzaBreak = false
        for (line in lines) {
            if (line.text.isEmpty()) {
                stanzaBreak = true
            } else if (emitted.add(line)) {
                if (isNotEmpty()) {
                    append('\n')
                    if (stanzaBreak) append('\n')
                }
                append(line.text)
                stanzaBreak = false
            }
        }
    }

    companion object {
        private const val TIME = """([0-9]{1,3}):([0-9]{1,2})(?:[.:]([0-9]{1,3}))?"""
        private const val SPACE = """[\s\p{Zs}]"""
        private val STAMP = Regex("""$SPACE*\[$TIME]""")
        // Match each tag run with its surrounding whitespace, scanning each whitespace run once.
        private val WORD_TAG = Regex("""(?<!$SPACE)$SPACE*+(?:<$TIME>$SPACE*+)++""")
        private val METADATA_TAG = Regex("""$SPACE*\[([^:\[\]]+):([^\[\]]*)]""")
        private val LENGTH = Regex(TIME)

        fun parse(text: String): LrcDocument {
            val lines = mutableListOf<LrcLine>()
            val metadata = mutableMapOf<String, String>()
            for (rawLine in LyricsParser.normalizeLineEndings(text).lineSequence()) {
                val line = LyricsParser.cleanLine(rawLine)
                val times = mutableListOf<Long>()
                var index = 0
                while (true) {
                    val stamp = STAMP.matchAt(line, index) ?: break
                    times += stamp.timeMs()
                    index = stamp.range.last + 1
                }
                if (times.isEmpty()) {
                    while (true) {
                        val tag = METADATA_TAG.matchAt(line, index) ?: break
                        val key = tag.groupValues[1].trim().lowercase(Locale.ROOT)
                        if (key.isNotEmpty() && !key.all(Char::isDigit)) {
                            metadata[key] = tag.groupValues[2].trim()
                        }
                        index = tag.range.last + 1
                    }
                    continue
                }
                val lyric = LyricsParser.cleanLine(WORD_TAG.replace(line.substring(index), " "))
                if (LyricsParser.isSectionLabel(lyric)) continue
                for (time in times) lines += LrcLine(time, lyric)
            }
            val offset = metadata["offset"]?.toLongOrNull() ?: 0L
            val sorted = lines.map { line ->
                // Keep very large negative offsets within the representable range.
                val safeOffset = offset.coerceAtLeast(line.timeMs - Long.MAX_VALUE)
                line.copy(timeMs = (line.timeMs - safeOffset).coerceAtLeast(0L))
            }.sortedBy { it.timeMs }
            return LrcDocument(sorted, offset, metadata)
        }

        private fun MatchResult.timeMs(): Long =
            groupValues[1].toLong() * 60_000 +
                groupValues[2].toLong() * 1_000 +
                groupValues[3].padEnd(3, '0').toLong()
    }
}
