package app.versecards.ui.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.versecards.lyrics.CardGenerator
import app.versecards.ui.ProjectViewModel

/** MANUAL split mode: the user taps between lyric lines to choose every card boundary. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BreaksScreen(vm: ProjectViewModel, onBack: () -> Unit) {
    val project by vm.project.collectAsStateWithLifecycle()
    val p = project
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Card breaks") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Done") } },
                actions = { TextButton(onClick = vm::resetManualBreaks) { Text("Reset") } },
            )
        },
    ) { padding ->
        if (p == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        val lines = remember(p.lyrics, p.splitSettings.includeSectionLabels) { CardGenerator.flattenLines(p.lyrics, p.splitSettings.includeSectionLabels) }
        val breaks = p.splitSettings.manualBreaks.toSet()
        val cardStarts = remember(breaks, lines.size) {
            buildMap { var n = 1; put(0, n); breaks.filter { it in 0 until lines.size - 1 }.sorted().forEach { put(it + 1, ++n) } }
        }
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp)) {
            item {
                Text(
                    "Tap between two lines to start a new card there; tap again to remove the break. ${cardStarts.size} cards. " +
                        "Press Regenerate on the Song tab to apply these breaks.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
            }
            itemsIndexed(lines) { i, line ->
                Column {
                    cardStarts[i]?.let { n ->
                        Text("Card $n", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                    }
                    Text(line, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 4.dp))
                    if (i < lines.lastIndex) {
                        val isBreak = i in breaks
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable(role = Role.Switch) { vm.toggleManualBreak(i) }
                                .padding(vertical = 6.dp)
                                .semantics {
                                    contentDescription = "Card break after line ${i + 1}"
                                    stateDescription = if (isBreak) "New card starts here" else "No break"
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            if (isBreak) {
                                HorizontalDivider(Modifier.weight(1f), thickness = 2.dp, color = MaterialTheme.colorScheme.primary)
                                Icon(Icons.Filled.ContentCut, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 8.dp))
                                HorizontalDivider(Modifier.weight(1f), thickness = 2.dp, color = MaterialTheme.colorScheme.primary)
                            } else {
                                HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                                Spacer(Modifier.width(1.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
