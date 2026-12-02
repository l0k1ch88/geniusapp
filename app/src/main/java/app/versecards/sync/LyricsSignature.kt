package app.versecards.sync

import app.versecards.lyrics.LyricsParser
import java.security.MessageDigest

object LyricsSignature {
    fun of(lyrics: String): String {
        val lyricLines = LyricsParser.parse(lyrics).flatMap { it.lines }.joinToString("\n")
        return MessageDigest.getInstance("SHA-256").digest(lyricLines.encodeToByteArray()).toHexString()
    }
}
