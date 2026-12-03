package app.versecards.sync

import app.versecards.lyrics.SongMatch
import app.versecards.model.LyricsOrigin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class LrclibLyricsProviderTest {
    private val transport = FakeHttpTransport()
    private val provider = LrclibLyricsProvider(LrclibClient(transport, "VerseCards/Test"))

    @Test fun fetchLyrics_usesCachedRecord_withoutRequest() = runTest {
        val record = recordJson(
            duration = "123.75",
            extraFields = """, "plainLyrics": " Привіт 👩‍🚀\nВітаю 🇺🇦 ", "syncedLyrics": "[00:01.00]Привіт 👩‍🚀"""",
        )
        transport.respond(200, "[$record]")

        val match = provider.search("Кіт", "Artist").getOrThrow().single()
        assertEquals(SongMatch("42", "Кіт", "Artist", "Album", 123.75, instrumental = false, hasSynced = true), match)

        val lyrics = provider.fetchLyrics(match).getOrThrow()

        assertEquals(" Привіт 👩‍🚀\nВітаю 🇺🇦 ", lyrics.lyrics)
        assertEquals("[00:01.00]Привіт 👩‍🚀", lyrics.syncedLrc)
        assertEquals(1, transport.requests.size)
    }

    @Test fun attributionAndOriginSet() = runTest {
        transport.respond(200, recordJson("123.75", """, "syncedLyrics": "[00:01.00]Привіт""""))

        val lyrics = provider.fetchLyrics(SongMatch("42", "Search title", "Search artist")).getOrThrow()

        assertEquals("LRCLIB", provider.displayName)
        assertEquals("Кіт", lyrics.title)
        assertEquals("Artist", lyrics.artist)
        assertEquals("", lyrics.lyrics)
        assertEquals("[00:01.00]Привіт", lyrics.syncedLrc)
        assertEquals(
            "Lyrics from LRCLIB (community-submitted). Make sure you have the right to use them.",
            lyrics.attribution,
        )
        assertEquals(LyricsOrigin("lrclib", 42, "Кіт", "Artist", "Album", 123.75), lyrics.origin)
        assertEquals("https://lrclib.net/api/get/42", transport.requests.single().url)
    }
}
