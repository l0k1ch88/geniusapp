package app.versecards.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.versecards.ui.LoadState
import app.versecards.ui.ProjectViewModel
import app.versecards.ui.components.NoticeCard
import app.versecards.ui.playback.EditorPlaybackBar
import app.versecards.ui.playback.LocalEditorPlayback
import app.versecards.ui.playback.rememberEditorPlayback
import app.versecards.ui.playback.rememberPlaybackController
import app.versecards.video.VideoTimeline

enum class EditorTab(val label: String) { SONG("Song"), CARDS("Cards"), DESIGN("Design"), VIDEO("Video"), EXPORT("Export") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectEditorScreen(
    vm: ProjectViewModel,
    onBack: () -> Unit,
    onOpenCard: (String) -> Unit,
    onPreview: (Int) -> Unit,
    onVideoPlayer: (Boolean) -> Unit,
    onEditBreaks: () -> Unit,
) {
    val project by vm.project.collectAsStateWithLifecycle()
    val loadState by vm.loadState.collectAsStateWithLifecycle()
    val issues by vm.issues.collectAsStateWithLifecycle()
    val undoLabel by vm.undoLabel.collectAsStateWithLifecycle()
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    val tab = EditorTab.entries[tabIndex]
    val snackbar = remember { SnackbarHostState() }
    val p = project
    val timeline = p?.let { remember(it.cards, it.video) { VideoTimeline.build(it.cards, it.video) } }
    val range = timeline?.let { it.songStartMs..(it.songStartMs + it.durationMs) } ?: 0L..0L
    val audioFile = remember(vm, p?.video?.audioFileName) { vm.audioFile() }
    val controller = timeline?.let { rememberPlaybackController(audioFile, range) }
    val playback = if (controller != null) rememberEditorPlayback(controller, timeline) else null
    val goBack = {
        controller?.pause()
        onBack()
    }
    val openCard: (String) -> Unit = {
        controller?.pause()
        onOpenCard(it)
    }
    val preview: (Int) -> Unit = {
        controller?.pause()
        onPreview(it)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        controller?.pause()
        vm.flush()
    }
    LaunchedEffect(vm) {
        vm.messages.collect { msg ->
            val result = snackbar.showSnackbar(msg.text, actionLabel = if (msg.undoable) "Undo" else null, duration = SnackbarDuration.Short, withDismissAction = !msg.undoable)
            if (result == SnackbarResult.ActionPerformed) vm.undo()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(p?.title?.ifBlank { null } ?: "New song", maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    IconButton(onClick = goBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to projects") }
                },
                actions = {
                    if (undoLabel != null) {
                        IconButton(onClick = vm::undo) { Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo $undoLabel") }
                    }
                    if (p?.cards?.isNotEmpty() == true) {
                        IconButton(onClick = { preview(0) }) { Icon(Icons.Filled.PlayArrow, contentDescription = "Preview all cards in order") }
                    }
                },
            )
        },
        bottomBar = {
            Column {
                if (controller != null && playback != null && p.cards.isNotEmpty() &&
                    (tab == EditorTab.SONG || tab == EditorTab.VIDEO || tab == EditorTab.EXPORT)
                ) {
                    EditorPlaybackBar(
                        controller, playback, range, p.cards.size, p.video,
                        songFileMissing = p.video.audioFileName != null && audioFile == null,
                    )
                }
                NavigationBar {
                    EditorTab.entries.forEachIndexed { i, t ->
                        val problemCount = if (t == EditorTab.CARDS) issues.values.count { it.overflow } else 0
                        NavigationBarItem(
                            selected = i == tabIndex,
                            onClick = { tabIndex = i },
                            icon = {
                                BadgedBox(badge = { if (problemCount > 0) Badge { Text("$problemCount") } }) {
                                    Icon(
                                        when (t) {
                                            EditorTab.SONG -> Icons.Filled.Lyrics
                                            EditorTab.CARDS -> Icons.Filled.ViewAgenda
                                            EditorTab.DESIGN -> Icons.Filled.Palette
                                            EditorTab.VIDEO -> Icons.Filled.PlayArrow
                                            EditorTab.EXPORT -> Icons.Filled.FileUpload
                                        },
                                        contentDescription = if (problemCount > 0) "$problemCount cards need attention" else null,
                                    )
                                }
                            },
                            label = { Text(t.label) },
                        )
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                loadState == LoadState.NotFound -> NoticeCard("This project couldn't be found. It may have been deleted.", isError = true, actionLabel = "Back", onAction = goBack)
                p == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                else -> CompositionLocalProvider(LocalEditorPlayback provides playback) {
                    when (tab) {
                        EditorTab.SONG -> SongTab(p, vm, onGenerated = { tabIndex = EditorTab.CARDS.ordinal }, onEditBreaks = {
                            controller?.pause()
                            onEditBreaks()
                        })
                        EditorTab.CARDS -> CardsTab(p, issues, vm, onOpenCard = openCard, onPreview = preview, onGoToSong = { tabIndex = EditorTab.SONG.ordinal }, onGoToDesign = { tabIndex = EditorTab.DESIGN.ordinal })
                        EditorTab.DESIGN -> DesignTab(p, vm)
                        EditorTab.VIDEO -> VideoTab(p, vm, onPlayer = {
                            controller?.pause()
                            onVideoPlayer(it)
                        })
                        EditorTab.EXPORT -> ExportTab(p, issues, vm, onOpenCard = openCard, onGoToDesign = { tabIndex = EditorTab.DESIGN.ordinal })
                    }
                }
            }
        }
    }
}
