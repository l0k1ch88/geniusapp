package app.versecards.ui.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.versecards.lyrics.SongMatch
import app.versecards.ui.ImportSearchState
import app.versecards.ui.LyricsPickState
import app.versecards.ui.ProjectViewModel
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

@Composable
internal fun LyricsImportDialog(
    initialTitle: String,
    initialArtist: String,
    hasLyrics: Boolean,
    audioDurationMs: Long?,
    vm: ProjectViewModel,
    onDismiss: () -> Unit,
    onImported: (regenerate: Boolean) -> Unit,
) {
    val search by vm.importSearch.collectAsStateWithLifecycle()
    val pick by vm.lyricsPick.collectAsStateWithLifecycle()
    var title by rememberSaveable { mutableStateOf(initialTitle) }
    var artist by rememberSaveable { mutableStateOf(initialArtist) }
    var confirmReplace by rememberSaveable { mutableStateOf(false) }
    val preview = pick as? LyricsPickState.Preview
    val pickError = pick as? LyricsPickState.Error
    val imported = pick as? LyricsPickState.Imported
    val matches = (search as? ImportSearchState.Results)?.matches.orEmpty()
    val sorted = remember(matches, audioDurationMs) {
        matches.sortedWith(compareByDescending<SongMatch> { it.hasSynced }.thenBy {
            if (audioDurationMs == null) 0.0 else abs(it.durationSec * 1000 - audioDurationMs)
        })
    }
    val replacing = confirmReplace && preview != null
    if (imported != null) {
        LaunchedEffect(imported) {
            vm.cancelLyricsSearch()
            onImported(imported.regenerate)
        }
        return
    }

    fun back() {
        when {
            replacing -> confirmReplace = false
            pick != LyricsPickState.Idle -> vm.closeLyricsPreview()
            else -> {
                vm.cancelLyricsSearch()
                onDismiss()
            }
        }
    }

    val heading = when {
        replacing -> "Replace your lyrics?"
        preview != null -> preview.match.title
        else -> "Import lyrics"
    }
    val providerName = vm.lyricsProviders.firstOrNull()?.displayName.orEmpty()
    val attribution = preview?.imported?.attribution ?: if (providerName == "LRCLIB") {
        "Lyrics from LRCLIB (community-submitted). Make sure you have the right to use them."
    } else {
        "Lyrics from $providerName"
    }

    AlertDialog(
        onDismissRequest = ::back,
        title = { Text(heading) },
        text = {
            val focus = LocalFocusManager.current
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                LazyColumn(
                    modifier = Modifier.weight(1f, fill = false).testTag("lyrics-import-list"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when {
                        replacing -> item { Text("You can undo this.") }
                        preview != null -> item { Text(preview.imported.lyrics.lineSequence().take(6).joinToString("\n"), Modifier.testTag("lyrics-preview")) }
                        pickError != null -> item { ImportStatus(pickError.message) }
                        pick == LyricsPickState.Loading -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                        else -> {
                            item {
                                OutlinedTextField(
                                    value = title,
                                    onValueChange = { title = it },
                                    label = { Text("Title") },
                                    singleLine = true,
                                    enabled = search != ImportSearchState.Searching,
                                    modifier = Modifier.fillMaxWidth().testTag("import-title"),
                                )
                            }
                            item {
                                OutlinedTextField(
                                    value = artist,
                                    onValueChange = { artist = it },
                                    label = { Text("Artist") },
                                    singleLine = true,
                                    enabled = search != ImportSearchState.Searching,
                                    modifier = Modifier.fillMaxWidth().testTag("import-artist"),
                                )
                            }
                            when (val state = search) {
                                ImportSearchState.Idle -> Unit
                                ImportSearchState.Searching -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                                ImportSearchState.Empty -> item { ImportStatus("No matches. Check the spelling or try only the title.") }
                                is ImportSearchState.Error -> item { ImportStatus(state.message) }
                                is ImportSearchState.Results -> {
                                    items(sorted) { match ->
                                        LyricsMatchRow(match, audioDurationMs) {
                                            focus.clearFocus()
                                            vm.previewLyrics(match)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Text(attribution, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            val focus = LocalFocusManager.current
            when {
                preview != null -> Button(onClick = {
                    if (hasLyrics && !replacing) confirmReplace = true
                    else {
                        confirmReplace = false
                        vm.importLyrics(preview.match)
                    }
                }) { Text(if (replacing) "Replace lyrics" else "Use these lyrics") }
                pickError != null -> Button(onClick = { vm.previewLyrics(pickError.match) }) { Text("Retry") }
                pick == LyricsPickState.Idle && search != ImportSearchState.Searching -> Button(
                    enabled = title.isNotBlank() || artist.isNotBlank(),
                    onClick = {
                        focus.clearFocus()
                        vm.searchLyrics(title, artist)
                    },
                ) { Text(if (search is ImportSearchState.Error) "Retry" else "Search") }
            }
        },
        dismissButton = {
            val label = when {
                preview != null || pickError != null -> "Back"
                else -> "Cancel"
            }
            TextButton(onClick = ::back) { Text(label) }
        },
    )
}

@Composable
private fun ImportStatus(message: String) {
    Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

@Composable
private fun LyricsMatchRow(match: SongMatch, audioDurationMs: Long?, onClick: () -> Unit) {
    val duration = match.durationSec.roundToLong()
    val summary = buildList {
        add("${match.title} — ${match.artist}")
        if (match.album.isNotBlank()) add(match.album)
        add(String.format(Locale.ROOT, "%d:%02d", duration / 60, duration % 60))
    }.joinToString(" · ")
    val status = when {
        match.instrumental -> "Instrumental"
        match.hasSynced -> "Synced"
        else -> "Plain only"
    }
    val lengthDiffers = audioDurationMs != null && abs(match.durationSec * 1000 - audioDurationMs) > 2_000

    Row(
        modifier = Modifier.fillMaxWidth()
            .testTag("lyrics-match-${match.providerId}")
            .clickable(enabled = !match.instrumental, role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                summary,
                color = if (match.instrumental) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyMedium,
            )
            Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceVariant) {
                Text(status, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall)
            }
        }
        if (lengthDiffers) Icon(Icons.Filled.Warning, contentDescription = "Length differs from your song")
    }
}
