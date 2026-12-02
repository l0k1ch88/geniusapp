package app.versecards

import android.app.Application
import android.content.Context
import app.versecards.data.AudioStore
import app.versecards.data.BackgroundImageStore
import app.versecards.data.FileProjectRepository
import app.versecards.data.ProjectRepository
import app.versecards.data.ProjectSessions
import app.versecards.export.ExportManager
import app.versecards.lyrics.CardOperations
import app.versecards.model.Background
import app.versecards.video.VideoExportManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

/** Manual dependency container; everything is local to the device. */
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
