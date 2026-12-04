package app.versecards.lyrics

import app.versecards.model.LyricsOrigin

/**
 * Extension point for importing lyrics from a third-party service.
 *
 * Providers send queries only after an explicit user action, such as searching or choosing a result.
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
