package app.versecards

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.versecards.model.Project
import app.versecards.model.TimingSource
import app.versecards.sync.HttpRequest
import app.versecards.sync.HttpResponse
import app.versecards.sync.HttpTransport
import app.versecards.sync.LrcDocument
import app.versecards.sync.LyricsSignature
import app.versecards.sync.LrclibRecord
import java.io.IOException
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LyricsImportUiTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private lateinit var container: AppContainer
    private lateinit var originalTransport: HttpTransport
    private val plain = "First line 🎸\nSecond line\nThird line"
    private val synced = "[00:01.00] First line 🎸\n[00:03.00] Second line\n[00:05.00] Third line"
    private val record = LrclibRecord(18L, "Example song", "Test artist", "Test album", 186.0, false, plain, synced)
    private val transport = FakeLyricsTransport(listOf(record))

    @Before
    fun installFake() {
        container = rule.activity.appContainer
        originalTransport = container.httpTransport
        container.httpTransport = transport
    }

    @After
    fun restoreTransport() {
        container.httpTransport = originalTransport
    }

    @Test
    fun import_intoEmptyProject_fillsField_generatesAndTimesCards() {
        val id = createProject()
        openPicker()
        rule.onNodeWithText("Search").assertIsNotEnabled()
        rule.onNodeWithTag("import-title").performTextInput("Example song")
        assertTrue(transport.requests.isEmpty())
        searchAndPreview()
        rule.onNodeWithTag("lyrics-preview").assert(hasText(plain))
        rule.onNodeWithText("Use these lyrics").performClick()
        assertField("lyrics", plain)
        assertField("title", record.trackName)
        assertField("artist", record.artistName)

        val project = awaitSaved(id) { it.video.cardTimings.size == 2 }
        assertEquals(listOf(1_000L, 5_000L), project.cards.map { project.video.cardTimings[it.id] })
        assertEquals(TimingSource.LRCLIB, project.video.timingSource)
        assertEquals(record.id, project.lyricsOrigin?.recordId)
        assertEquals(synced, project.syncedLyrics?.lrc)
        assertEquals(LyricsSignature.of(plain), project.syncedLyrics?.lyricsSignature)
    }

    @Test
    fun import_plainOnly_noTimings() {
        transport.records = listOf(record.copy(syncedLyrics = null))
        val id = createProject()
        openPicker()
        rule.onNodeWithTag("import-artist").performTextInput("Test artist")
        searchAndPreview()
        rule.onNodeWithText("Use these lyrics").performClick()

        val project = awaitSaved(id) { it.cards.isNotEmpty() }
        assertEquals(plain, project.lyrics)
        assertTrue(project.video.cardTimings.isEmpty())
        assertEquals(TimingSource.NONE, project.video.timingSource)
        assertNull(project.syncedLyrics)
    }

    @Test
    fun import_syncedOnly_usesStrippedLyrics() {
        val lrc = "[ar:Test artist]\n$synced"
        transport.records = listOf(record.copy(plainLyrics = null, syncedLyrics = lrc))
        val id = createProject()
        openPicker("Example song")
        searchAndPreview()
        rule.onNodeWithTag("lyrics-preview").assert(hasText(plain))
        rule.onNodeWithText("Use these lyrics").performClick()
        assertField("lyrics", plain)
        val project = awaitSaved(id) { it.video.cardTimings.isNotEmpty() }
        assertEquals(LrcDocument.parse(lrc).toPlainLyrics(), project.lyrics)
    }

    @Test
    fun import_overExistingLyrics_asksFirst_andUndoRestoresField() {
        val id = createProject()
        val original = "Original lyrics\nWith a second line"
        rule.onNodeWithTag("title").performTextInput("My own title")
        rule.onNodeWithTag("lyrics").performTextInput(original)
        rule.onNodeWithTag("generate").performScrollTo().performClick()
        val generated = awaitSaved(id) { it.cards.isNotEmpty() }
        rule.onNodeWithText("Song").performClick()

        openPicker()
        rule.onNodeWithTag("import-title").assert(hasText("My own title"))
        searchAndPreview()
        rule.onNodeWithText("Use these lyrics").performClick()
        rule.onNodeWithText("Replace your lyrics?").assertIsDisplayed()
        rule.onNodeWithText("You can undo this.").assertIsDisplayed()
        assertEquals(original, runBlocking { container.repository.load(id) }?.lyrics)
        rule.onNodeWithText("Replace lyrics").performClick()
        rule.onNodeWithText("Regenerate cards?").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        assertField("lyrics", plain)
        assertField("title", "My own title")
        assertField("artist", record.artistName)
        assertEquals(generated.cards, awaitSaved(id) { it.lyrics == plain }.cards)

        rule.onNodeWithContentDescription("Undo import lyrics").performClick()
        assertField("lyrics", original)
        assertField("title", "My own title")
        assertField("artist", "")
        assertEquals(generated.cards, awaitSaved(id) { it.lyrics == original }.cards)
    }

    @Test
    fun instrumentalRow_disabled() {
        transport.records = listOf(record.copy(instrumental = true, plainLyrics = null, syncedLyrics = null))
        createProject()
        openPicker("Example song")
        rule.onNodeWithText("Search").performClick()
        rule.onNodeWithTag("lyrics-match-18").assertIsDisplayed().assertIsNotEnabled()
        rule.onNodeWithText("Instrumental").assertIsDisplayed()
    }

    @Test
    fun resultWithoutLyrics_showsMessageAndKeepsProjectBlank() {
        transport.records = listOf(record.copy(plainLyrics = null, syncedLyrics = null))
        val id = createProject()
        openPicker("Example song")
        searchAndPreview()
        rule.onNodeWithText("This result has no lyrics.").assertIsDisplayed()
        rule.onNodeWithText("Use these lyrics").assertDoesNotExist()
        assertEquals("", runBlocking { container.repository.load(id) }?.lyrics)
    }

    @Test
    fun offline_showsOfflineState() {
        transport.offline = true
        createProject()
        openPicker("Example song")
        rule.onNodeWithText("Search").performClick()
        rule.onNodeWithText("You're offline. Lyrics search needs a connection.").assertIsDisplayed()
        transport.offline = false
        rule.onNodeWithText("Retry").performClick()
        rule.onNodeWithTag("lyrics-match-18").assertIsDisplayed().assertIsEnabled()
    }

    @Test
    fun cyrillicTitle_roundTrips() {
        val title = "Пісня 🌻"
        val artist = "Гурт 🎸"
        val lyrics = "Перший рядок 🧑‍🎤\nДругий рядок 🇺🇦"
        transport.records = listOf(record.copy(trackName = title, artistName = artist, plainLyrics = lyrics, syncedLyrics = null))
        val id = createProject()
        openPicker(title)
        searchAndPreview()
        rule.onNodeWithText(title).assertIsDisplayed()
        rule.onNodeWithTag("lyrics-preview").assert(hasText(lyrics))
        rule.onNodeWithText("Use these lyrics").performClick()

        val project = awaitSaved(id) { it.cards.isNotEmpty() }
        assertEquals("q=$title", URI(transport.requests.single().url).query)
        assertEquals(title, project.title)
        assertEquals(artist, project.artist)
        assertEquals(lyrics, project.lyrics)
        assertEquals(lyrics.lines(), project.cards.single().lines)
    }

    @Test
    fun search_cancelAndReopen_thenShowsEmptyResults() {
        transport.holdSearch = true
        transport.records = emptyList()
        createProject()
        openPicker("Example song")
        rule.onNodeWithText("Search").performClick()
        rule.waitUntil(5_000) { transport.requests.isNotEmpty() }
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithTag("import-title").assertDoesNotExist()

        transport.holdSearch = false
        openPicker("Example song")
        rule.onNodeWithText("Search").performClick()
        rule.onNodeWithText("No matches. Check the spelling or try only the title.").assertIsDisplayed()
    }

    @Test
    fun search_ordersBySyncedThenDuration_andWarnsOnMismatch() {
        val closest = record.copy(id = 19L, trackName = "Edit", durationSec = 179.0)
        val plainOnly = record.copy(id = 20L, trackName = "Plain", durationSec = 180.0, syncedLyrics = null)
        transport.records = listOf(plainOnly, record, closest)
        val id = createProject()
        val session = requireNotNull(runBlocking { container.sessions.open(id) })
        rule.runOnIdle {
            session.update { it.copy(video = it.video.copy(audioFileName = "test-song.wav", audioDurationMs = 180_000L)) }
        }
        openPicker("Example song")
        rule.onNodeWithText("Search").performClick()
        rule.onNodeWithTag("lyrics-import-list").performScrollToIndex(2)

        val ordered = listOf(19L, 18L, 20L).map { id ->
            rule.onNodeWithTag("lyrics-match-$id").assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        }
        assertEquals(ordered.sorted(), ordered)
        rule.onNodeWithContentDescription("Length differs from your song", useUnmergedTree = true).assertIsDisplayed()
    }

    private fun createProject(): String {
        val before = container.repository.projects.value.map { it.id }.toSet()
        rule.onNodeWithContentDescription("New project").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("title").fetchSemanticsNodes().isNotEmpty() }
        return container.repository.projects.value.single { it.id !in before }.id
    }

    private fun openPicker(query: String = "") {
        rule.onNodeWithText("Import lyrics from a service…").performScrollTo().performClick()
        if (query.isNotEmpty()) rule.onNodeWithTag("import-title").performTextInput(query)
    }

    private fun searchAndPreview() {
        rule.onNodeWithText("Search").performClick()
        rule.onNodeWithTag("lyrics-match-18").assertIsDisplayed().performClick()
    }

    private fun assertField(tag: String, value: String) {
        rule.onNodeWithTag(tag).performScrollTo().assert(hasText(value))
    }

    private fun awaitSaved(id: String, ready: (Project) -> Boolean): Project {
        var saved: Project? = null
        rule.waitUntil(5_000) {
            saved = runBlocking { container.repository.load(id) }
            saved?.let(ready) == true
        }
        return requireNotNull(saved)
    }

    private class FakeLyricsTransport(initialRecords: List<LrclibRecord>) : HttpTransport {
        @Volatile var records = initialRecords
        @Volatile var offline = false
        @Volatile var holdSearch = false
        val requests = CopyOnWriteArrayList<HttpRequest>()

        override suspend fun execute(request: HttpRequest, maxBodyBytes: Long): HttpResponse {
            requests += request
            if (offline) throw IOException("Offline")
            val uri = URI(request.url)
            assertEquals("lrclib.net", uri.host)
            val body = when {
                uri.path == "/api/search" -> {
                    if (holdSearch) awaitCancellation()
                    Json.encodeToString(records)
                }
                uri.path.startsWith("/api/get/") -> Json.encodeToString(records.single { it.id.toString() == uri.path.substringAfterLast('/') })
                else -> error("Unexpected LRCLIB endpoint ${uri.path}")
            }
            return HttpResponse(200, emptyMap(), body.encodeToByteArray())
        }
    }
}
