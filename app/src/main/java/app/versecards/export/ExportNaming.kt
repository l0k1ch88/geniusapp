package app.versecards.export

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** File and folder naming for exported card sequences. */
object ExportNaming {
    private const val MIN_DIGITS = 3

    /** Number of digits needed so every name in a [total]-card export sorts in playback order. */
    fun digitsFor(total: Int): Int = maxOf(MIN_DIGITS, total.coerceAtLeast(1).toString().length)

    /** 1-based, zero-padded file name for the card at 0-based [index]: 0 -> "001.png". */
    fun fileName(index: Int, total: Int, extension: String = "png"): String {
        require(index in 0 until total) { "index $index out of range for $total cards" }
        return (index + 1).toString().padStart(digitsFor(total), '0') + "." + extension
    }

    fun allFileNames(total: Int, extension: String = "png"): List<String> = List(total) { fileName(it, total, extension) }

    /** Removes characters that are invalid in file names on common file systems; keeps Unicode letters and emoji. */
    fun sanitize(name: String): String =
        name.replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trim('.')
            .take(80)

    /** Base name for an export folder or ZIP, e.g. "Song - Artist - 2026-12-01 1530". */
    fun baseName(title: String, artist: String, now: LocalDateTime = LocalDateTime.now()): String {
        val parts = listOf(title, artist).map(::sanitize).filter { it.isNotEmpty() }
        val head = if (parts.isEmpty()) "Lyric cards" else parts.joinToString(" - ")
        return "$head - ${now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HHmmss"))}"
    }
}
