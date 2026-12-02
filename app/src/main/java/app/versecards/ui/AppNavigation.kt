package app.versecards.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import app.versecards.appContainer
import app.versecards.ui.card.CardEditorScreen
import app.versecards.ui.editor.BreaksScreen
import app.versecards.ui.editor.ProjectEditorScreen
import app.versecards.ui.preview.SequencePreviewScreen
import app.versecards.ui.projects.ProjectsScreen
import app.versecards.ui.video.VideoPlayerScreen
import kotlinx.serialization.Serializable

@Serializable object ProjectsRoute
@Serializable data class EditorRoute(val projectId: String)
@Serializable data class CardRoute(val projectId: String, val cardId: String)
@Serializable data class PreviewRoute(val projectId: String, val startIndex: Int)
@Serializable data class VideoRoute(val projectId: String, val sync: Boolean)
@Serializable data class BreaksRoute(val projectId: String)

@Composable
fun projectViewModel(projectId: String): ProjectViewModel {
    val container = LocalContext.current.appContainer
    return viewModel(key = "project-$projectId", factory = viewModelFactory { initializer { ProjectViewModel(projectId, container) } })
}

@Composable
fun AppNavigation() {
    val nav = rememberNavController()
    NavHost(navController = nav, startDestination = ProjectsRoute) {
        composable<ProjectsRoute> {
            ProjectsScreen(onOpenProject = { id -> nav.navigate(EditorRoute(id)) })
        }
        composable<EditorRoute> { entry ->
            val route = entry.toRoute<EditorRoute>()
            ProjectEditorScreen(
                vm = projectViewModel(route.projectId),
                onBack = dropUnlessResumed { nav.popBackStack() },
                onOpenCard = { cardId -> nav.navigate(CardRoute(route.projectId, cardId)) },
                onPreview = { start -> nav.navigate(PreviewRoute(route.projectId, start)) },
                onVideoPlayer = { sync -> nav.navigate(VideoRoute(route.projectId, sync)) },
                onEditBreaks = { nav.navigate(BreaksRoute(route.projectId)) },
            )
        }
        composable<VideoRoute> { entry ->
            val route = entry.toRoute<VideoRoute>()
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                VideoPlayerScreen(projectViewModel(route.projectId), route.sync, dropUnlessResumed { nav.popBackStack() })
            }
        }
        composable<CardRoute> { entry ->
            val route = entry.toRoute<CardRoute>()
            CardEditorScreen(
                vm = projectViewModel(route.projectId),
                initialCardId = route.cardId,
                onBack = dropUnlessResumed { nav.popBackStack() },
                onPreview = { start -> nav.navigate(PreviewRoute(route.projectId, start)) },
            )
        }
        composable<PreviewRoute> { entry ->
            val route = entry.toRoute<PreviewRoute>()
            SequencePreviewScreen(vm = projectViewModel(route.projectId), startIndex = route.startIndex, onClose = dropUnlessResumed { nav.popBackStack() })
        }
        composable<BreaksRoute> { entry ->
            val route = entry.toRoute<BreaksRoute>()
            BreaksScreen(vm = projectViewModel(route.projectId), onBack = dropUnlessResumed { nav.popBackStack() })
        }
    }
}
