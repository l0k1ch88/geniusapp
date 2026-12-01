package app.versecards

import android.app.Application
import android.content.Context
import app.versecards.data.BackgroundImageStore
import app.versecards.data.FileProjectRepository
import app.versecards.data.ProjectRepository
import app.versecards.data.ProjectSessions
import app.versecards.export.ExportManager
import app.versecards.lyrics.CardOperations
import app.versecards.model.Background
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

/** Manual dependency container; everything is local to the device. */
class AppContainer(context: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val repository: ProjectRepository = FileProjectRepository(File(context.filesDir, "projects"))
    val images = BackgroundImageStore(File(context.filesDir, "backgrounds"), context.contentResolver)
    val exportManager = ExportManager(context.applicationContext, images, appScope)
    val sessions = ProjectSessions(repository, appScope)
    val cardOperations = CardOperations { UUID.randomUUID().toString() }

    init {
        appScope.launch {
            repository.refresh()
            // Remove background images that no saved project references any more.
            val referenced = repository.projects.value.mapNotNull { (it.background as? Background.Image)?.fileName }.toSet()
            launch(Dispatchers.IO) { images.deleteUnreferenced(referenced) }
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
