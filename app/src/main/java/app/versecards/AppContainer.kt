package app.versecards

import android.app.Application
import android.content.Context
import androidx.annotation.VisibleForTesting
import app.versecards.beat.BeatAnalysisManager
import app.versecards.beat.MediaCodecPcmSource
import app.versecards.data.AudioStore
import app.versecards.data.BackgroundImageStore
import app.versecards.data.FileProjectRepository
import app.versecards.data.ProjectRepository
import app.versecards.data.ProjectSessions
import app.versecards.export.ExportManager
import app.versecards.lyrics.CardOperations
import app.versecards.lyrics.LyricsProvider
import app.versecards.model.Background
import app.versecards.sync.AlignmentClient
import app.versecards.sync.HttpRequest
import app.versecards.sync.HttpTransport
import app.versecards.sync.LrclibClient
import app.versecards.sync.LrclibLyricsProvider
import app.versecards.sync.SyncManager
import app.versecards.sync.SyncRepository
import app.versecards.sync.UrlConnectionTransport
import app.versecards.video.VideoExportManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

/** Manual dependency container for local services and user-initiated network requests. */
class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val repository: ProjectRepository = FileProjectRepository(File(context.filesDir, "projects"))
    val images = BackgroundImageStore(File(context.filesDir, "backgrounds"), context.contentResolver)
    val exportManager = ExportManager(context.applicationContext, images, appScope)
    val audio = AudioStore(File(context.filesDir, "audio"), context.contentResolver)
    val videoExportManager = VideoExportManager(context.applicationContext, images, audio, appScope)
    val sessions = ProjectSessions(repository, appScope)
    val cardOperations = CardOperations { UUID.randomUUID().toString() }

    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    @Volatile
    var httpTransport: HttpTransport = UrlConnectionTransport()
    private val transport = object : HttpTransport {
        override suspend fun execute(request: HttpRequest, maxBodyBytes: Long) =
            httpTransport.execute(request, maxBodyBytes)
    }
    private val lrclib = LrclibClient(transport, BuildConfig.LRCLIB_USER_AGENT)
    val alignmentClient = AlignmentClient(transport, BuildConfig.ALIGN_BASE_URL, BuildConfig.LRCLIB_USER_AGENT)
    val syncRepository = SyncRepository(lrclib, alignmentClient, ::existingAudioFile)
    val syncManager = SyncManager(syncRepository, sessions, appScope)
    val beatAnalysisManager = BeatAnalysisManager(MediaCodecPcmSource(), sessions, ::existingAudioFile, appScope)

    @set:VisibleForTesting
    var lyricsProviders: List<LyricsProvider> = listOf(LrclibLyricsProvider(lrclib))

    private fun existingAudioFile(name: String): File? = audio.fileFor(name).takeIf { it.isFile }

    init {
        appScope.launch {
            repository.refresh()
            // Remove background images that no saved project references any more.
            val referenced = repository.projects.value.mapNotNull { (it.background as? Background.Image)?.fileName }.toSet()
            launch(Dispatchers.IO) { images.deleteUnreferenced(referenced) }
            val referencedAudio = repository.projects.value.mapNotNull { it.video.audioFileName }.toSet()
            launch(Dispatchers.IO) { audio.deleteUnreferenced(referencedAudio) }
        }
    }
}

class VerseCardsApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

val Context.appContainer: AppContainer get() = (applicationContext as VerseCardsApp).container
