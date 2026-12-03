package app.versecards.lyrics

import app.versecards.model.LyricsOrigin

/**
 * Extension point for importing lyrics from a third-party service.
 *
 * Only send the user's search query after an explicit user action.
 */
interface LyricsProvider {
    /** Human-readable provider name shown in the UI. */
    val displayName: String

    suspend fun search(title: String, artist: String): Result<List<SongMatch>>

    suspend fun fetchLyrics(match: SongMatch): Result<ImportedLyrics>
}

data class SongMatch(
    val providerId: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationSec: Double = 0.0,
    val instrumental: Boolean = false,
    val hasSynced: Boolean = false,
)

data class ImportedLyrics(
    val title: String,
    val artist: String,
    val lyrics: String,
    /** Attribution or copyright text the provider requires to be shown, if any. */
    val attribution: String?,
    val syncedLrc: String? = null,
    val origin: LyricsOrigin? = null,
)

/** Registry the UI consults; empty in this version, so the UI explains manual entry instead. */
object LyricsProviders {
    val available: List<LyricsProvider> = emptyList()

    const val UNAVAILABLE_EXPLANATION =
        "Lyrics import isn't available in this version. Genius's public API doesn't provide full " +
            "lyrics, and the licensed lyrics APIs we checked need a commercial agreement or a secret " +
            "key that can't be shipped safely inside an app. Paste or type lyrics you have the right to use."
}
