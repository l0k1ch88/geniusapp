package app.versecards.lyrics

/**
 * Extension point for importing lyrics from a third-party service.
 *
 * No implementation ships with the app: none of the providers we checked offers a licensed
 * full-lyrics API that a free, backend-less app can use without embedding a secret
 * (see README, "Lyrics providers"). A future implementation must use an official API whose terms
 * allow displaying and storing full lyrics, keep secrets off the device (e.g. via a backend),
 * and only send the user's search query after an explicit user action.
 */
interface LyricsProvider {
    /** Human-readable provider name shown in the UI. */
    val displayName: String

    suspend fun search(query: String): Result<List<SongMatch>>

    suspend fun fetchLyrics(match: SongMatch): Result<ImportedLyrics>
}

data class SongMatch(val providerId: String, val title: String, val artist: String)

data class ImportedLyrics(
    val title: String,
    val artist: String,
    val lyrics: String,
    /** Attribution or copyright text the provider requires to be shown, if any. */
    val attribution: String?,
)

/** Registry the UI consults; empty in this version, so the UI explains manual entry instead. */
object LyricsProviders {
    val available: List<LyricsProvider> = emptyList()

    const val UNAVAILABLE_EXPLANATION =
        "Lyrics import isn't available in this version. Genius's public API doesn't provide full " +
            "lyrics, and the licensed lyrics APIs we checked need a commercial agreement or a secret " +
            "key that can't be shipped safely inside an app. Paste or type lyrics you have the right to use."
}
