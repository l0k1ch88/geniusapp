package app.versecards.ui

import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.versecards.AppContainer
import app.versecards.MainActivity
import app.versecards.appContainer
import app.versecards.model.BeatGrid
import app.versecards.model.BeatSnapMode
import app.versecards.model.Card
import app.versecards.model.Project
import app.versecards.model.TimingSource
import app.versecards.model.VideoSettings
import app.versecards.sync.AlignmentClient
import app.versecards.sync.HttpRequest
import app.versecards.sync.HttpResponse
import app.versecards.sync.HttpTransport
import app.versecards.sync.LrclibClient
import app.versecards.sync.LrclibRecord
import app.versecards.sync.SyncManager
import app.versecards.sync.SyncRepository
import app.versecards.sync.SyncState
import app.versecards.ui.editor.ProjectEditorScreen
import app.versecards.ui.theme.VerseCardsTheme
import java.io.RandomAccessFile
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VideoSyncUiTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val id = UUID.randomUUID().toString()
    private val title = "Video sync ${id.take(8)}"
    private val artist = "Test artist"
    private val audioName = "$id.wav"
    private val cards = listOf("Перший рядок 🧑‍🎤", "Sing it again", "Through the night", "We are home 🇺🇦")
        .mapIndexed { index, line -> Card("card-$index", listOf(line)) }
    private val lyrics = cards.joinToString("\n") { it.text }
    private val lrc = cards.zip(listOf("01.20", "05.00", "09.00", "13.00"))
        .joinToString("\n") { (card, time) -> "[00:$time] ${card.text}" }
    private val recordedTimings = cards.map { it.id }.zip(listOf(1_200L, 5_000L, 9_000L, 13_000L)).toMap()
    private val grid = BeatGrid(audioName, 92.0, listOf(1_000L, 4_800L, 9_000L, 13_000L), confidence = 0.8f)
    private val list get() = rule.onNodeWithTag("video-timing-list")
    private val requests = CopyOnWriteArrayList<HttpRequest>()
    private lateinit var container: AppContainer
    private lateinit var originalTransport: HttpTransport
    private lateinit var syncManager: SyncManager
    private var syncedResponse: String? = lrc
    private val fakeTransport = object : HttpTransport {
        override suspend fun execute(request: HttpRequest, maxBodyBytes: Long): HttpResponse {
            requests += request
            val uri = URI(request.url)
            assertEquals("GET", request.method)
            assertEquals("lrclib.net", uri.host)
            assertEquals("/api/get", uri.path)
            val record = LrclibRecord(7L, title, artist, "", 30.0, false, lyrics, syncedResponse)
            return HttpResponse(200, emptyMap(), Json.encodeToString(record).encodeToByteArray())
        }
    }

    @Before
    fun installTransport() {
        container = rule.activity.appContainer
        originalTransport = container.httpTransport
        container.httpTransport = fakeTransport
        syncManager = container.syncManager
    }

    @After
    fun removeFixture() {
        rule.runOnIdle { syncManager.reset(id) }
        container.httpTransport = originalTransport
        runBlocking { container.repository.delete(id) }
        container.audio.fileFor(audioName).delete()
    }

    @Test
    fun syncAutomatically_lrclibHit_timesAllCards_andShowsSource() {
        openVideo()
        sync()

        show("Synced from LRCLIB").assertIsDisplayed()
        show("4 of 4 cards").assertIsDisplayed()
        val video = awaitSaved { it.timingSource == TimingSource.LRCLIB }
        assertEquals(recordedTimings, video.cardTimings)
        assertEquals(1, requests.size)
    }

    @Test
    fun syncAutomatically_noSynced_asksConsent_notNow_showsDeclined() {
        syncedResponse = null
        val host = "alignment.example.test"
        openVideoWithAlignment(host)
        sync()

        rule.waitUntil(5_000) { syncManager.status.value[id] is SyncState.AwaitingConsent }
        rule.onNodeWithText("Upload Test song.wav (1.32 MB) and the lyrics to $host for alignment? The server deletes them when it's done.")
            .assertIsDisplayed()
        rule.onNodeWithText("Upload").assertHasClickAction()
        rule.onNodeWithText("Not now").performClick()
        show("Couldn't sync: Upload declined. Retry to align the song, or tap to sync.").assertIsDisplayed()
        show("Retry").assertHasClickAction()
        assertEquals(SyncState.Idle, syncManager.status.value[id])
        assertTrue(savedVideo().cardTimings.isEmpty())
        assertEquals(1, requests.size)
    }

    @Test
    fun manualTimings_askBeforeReplace() {
        val manual = recordedTimings.mapValues { (_, time) -> time + 300L }
        openVideo(VideoSettings(cardTimings = manual, timingSource = TimingSource.MANUAL))
        show("Sync automatically").performClick()
        rule.onNodeWithText("Replace your tapped timings?").assertIsDisplayed()
        rule.onNodeWithText("You can undo this.").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        assertTrue(requests.isEmpty())
        assertEquals(manual, savedVideo().cardTimings)

        show("Sync automatically").performClick()
        rule.onNodeWithText("Replace timings").performClick()
        rule.waitUntil(5_000) { syncManager.status.value[id] is SyncState.Synced }
        assertEquals(recordedTimings, awaitSaved { it.timingSource == TimingSource.LRCLIB }.cardTimings)
        rule.onNodeWithContentDescription("Undo sync timings").performClick()
        assertEquals(manual, awaitSaved { it.timingSource == TimingSource.MANUAL }.cardTimings)
    }

    @Test
    fun leadTime_shiftsTimes() {
        openVideo()
        sync()
        list.performScrollToNode(hasContentDescription("Show cards early"))
        rule.onNodeWithContentDescription("Show cards early")
            .performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(150f)) }
        show("0.15 s early").assertIsDisplayed()
        show("0:01.05").assertIsDisplayed()
        val video = awaitSaved { it.syncLeadMs == 150L }
        assertEquals(recordedTimings.mapValues { (_, time) -> time - 150L }, video.cardTimings)
        rule.onNodeWithContentDescription("Undo change lead time").performClick()
        assertEquals(recordedTimings, awaitSaved { it.syncLeadMs == 0L }.cardTimings)
    }

    @Test
    fun beatSnap_changesShownTimes_andNudgeHolds() {
        openVideo(VideoSettings(cardTimings = recordedTimings, timingSource = TimingSource.LRCLIB, beatGrid = grid))
        show("0:01.20").assertIsDisplayed()
        show("Beat").performClick()
        show("≈ 92 BPM").assertIsDisplayed()
        show("0:01.00 ♪").assertIsDisplayed()
        list.performScrollToNode(hasContentDescription("Move card 1 0.1 seconds later"))
        rule.onNodeWithContentDescription("Move card 1 0.1 seconds later").performClick()
        show("0:01.10").assertIsDisplayed()

        val video = awaitSaved { cards.first().id in it.unsnappedCardIds }
        assertEquals(BeatSnapMode.BEAT, video.beatSnap)
        assertEquals(TimingSource.LRCLIB, video.timingSource)
        assertEquals(1_100L, video.cardTimings[cards.first().id])
        assertEquals(setOf(cards.first().id), video.unsnappedCardIds)
    }

    @Test
    fun tapTime_seeksSharedPlayer() {
        openVideo(VideoSettings(cardTimings = recordedTimings, beatGrid = grid, beatSnap = BeatSnapMode.BEAT))
        show("0:04.80 ♪").performClick()

        val slider = rule.onNodeWithContentDescription("Song position")
        assertEquals(4_800f, slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, 0f)
        rule.onNodeWithText("Card 2 of 4").assertIsDisplayed()
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Active card")).assertIsDisplayed()
        selectTab("Song")
        assertEquals(4_800f, slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, 0f)
        rule.onNodeWithText("Card 2 of 4").assertIsDisplayed()
    }

    @Test
    fun clearTimings_resetsSource() {
        openVideo(VideoSettings(
            cardTimings = recordedTimings,
            timingSource = TimingSource.MANUAL,
            unsnappedCardIds = setOf(cards.first().id),
        ))
        show("Clear timings").performClick()
        show("Clear timings").assertIsNotEnabled()
        val video = awaitSaved { it.cardTimings.isEmpty() }
        assertEquals(TimingSource.NONE, video.timingSource)
        assertTrue(video.unsnappedCardIds.isEmpty())
    }

    private fun openVideo(video: VideoSettings = VideoSettings()) {
        saveFixture(video)
        val projectsList = hasScrollAction()
        rule.waitUntil(10_000) { rule.onAllNodes(projectsList).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(projectsList).performScrollToNode(hasText(title))
        rule.onNodeWithText(title).assertIsDisplayed().performClick()
        selectTab("Video")
    }

    private fun openVideoWithAlignment(host: String) {
        saveFixture(VideoSettings())
        val userAgent = "VerseCards instrumentation"
        val repository = SyncRepository(
            LrclibClient(fakeTransport, userAgent),
            AlignmentClient(fakeTransport, "https://$host", userAgent),
            { container.audio.fileFor(it).takeIf { file -> file.isFile } },
        )
        syncManager = SyncManager(repository, container.sessions, container.appScope)
        val activity = rule.activity
        rule.runOnUiThread {
            activity.setContent {
                VerseCardsTheme {
                    ProjectEditorScreen(
                        vm = viewModel(factory = viewModelFactory {
                            initializer { ProjectViewModel(id, container, syncManager) }
                        }),
                        onBack = {},
                        onOpenCard = {},
                        onPreview = {},
                        onVideoPlayer = {},
                        onEditBreaks = {},
                    )
                }
            }
        }
        selectTab("Video")
    }

    private fun saveFixture(video: VideoSettings) {
        val now = System.currentTimeMillis()
        val project = Project(
            id = id, title = title, artist = artist, lyrics = lyrics, cards = cards, createdAt = now, updatedAt = now,
            video = video.copy(audioFileName = audioName, audioDisplayName = "Test song.wav", audioDurationMs = 30_000L),
        )
        writeSong()
        runBlocking { container.repository.save(project) }
    }

    private fun selectTab(text: String) {
        val tab = hasText(text) and hasClickAction()
        rule.waitUntil(5_000) { rule.onAllNodes(tab).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(tab).performClick()
    }

    private fun sync() {
        show("Sync automatically").performClick()
        rule.waitUntil(5_000) {
            val state = syncManager.status.value[id]
            state is SyncState.Synced || state is SyncState.AwaitingConsent || state is SyncState.Unavailable
        }
    }

    private fun show(text: String) = list.performScrollToNode(hasText(text)).let { rule.onNodeWithText(text) }

    private fun savedVideo(): VideoSettings = requireNotNull(runBlocking { container.repository.load(id) }).video

    private fun awaitSaved(condition: (VideoSettings) -> Boolean): VideoSettings {
        var saved = savedVideo()
        rule.waitUntil(5_000) {
            saved = savedVideo()
            condition(saved)
        }
        return saved
    }

    private fun writeSong() {
        val sampleRate = 22_050
        val pcmBytes = sampleRate * 2 * 30
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".encodeToByteArray()).putInt(36 + pcmBytes).put("WAVEfmt ".encodeToByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(sampleRate).putInt(sampleRate * 2)
            .putShort(2).putShort(16).put("data".encodeToByteArray()).putInt(pcmBytes)
        val song = container.audio.fileFor(audioName)
        song.parentFile?.mkdirs()
        RandomAccessFile(song, "rw").use {
            it.write(header.array())
            it.setLength(44L + pcmBytes)
        }
    }
}
