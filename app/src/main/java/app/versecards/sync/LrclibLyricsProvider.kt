package app.versecards.sync

import app.versecards.lyrics.ImportedLyrics
import app.versecards.lyrics.LyricsProvider
import app.versecards.lyrics.SongMatch
import app.versecards.model.LyricsOrigin

class LrclibLyricsProvider(private val client: LrclibClient) : LyricsProvider {
    override val displayName: String = "LRCLIB"

    @Volatile private var cachedRecords: Map<Long, LrclibRecord> = emptyMap()

    override suspend fun search(title: String, artist: String): Result<List<SongMatch>> =
        client.search(title, artist).map { records ->
            cachedRecords = records.associateBy { it.id }
            records.map { record ->
                SongMatch(
                    providerId = record.id.toString(),
                    title = record.trackName,
                    artist = record.artistName,
                    album = record.albumName,
                    durationSec = record.durationSec,
                    instrumental = record.instrumental,
                    hasSynced = record.syncedLyrics != null,
                )
            }
        }

    override suspend fun fetchLyrics(match: SongMatch): Result<ImportedLyrics> {
        val id = match.providerId.toLongOrNull()
            ?: return Result.failure(LrclibError.BadResponse("Invalid LRCLIB record ID"))
        val record = cachedRecords[id]?.let { Result.success(it) } ?: client.getById(id)
        return record.map {
            ImportedLyrics(
                title = it.trackName,
                artist = it.artistName,
                lyrics = it.plainLyrics.orEmpty(),
                attribution = "Lyrics from LRCLIB (community-submitted). Make sure you have the right to use them.",
                syncedLrc = it.syncedLyrics,
                origin = LyricsOrigin(
                    provider = "lrclib",
                    recordId = it.id,
                    trackName = it.trackName,
                    artistName = it.artistName,
                    albumName = it.albumName,
                    durationSec = it.durationSec,
                    instrumental = it.instrumental,
                ),
            )
        }
    }
}
