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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.versecards.lyrics.CardGenerator
import app.versecards.model.Card as LyricCard
import app.versecards.model.Project
import app.versecards.render.CardIssues
import app.versecards.ui.ProjectViewModel
import app.versecards.ui.components.BackgroundState
import app.versecards.ui.components.CardCanvas
import app.versecards.ui.components.ConfirmDialog
import app.versecards.ui.components.NoticeCard
import app.versecards.ui.components.bitmap
import app.versecards.ui.components.rememberBackgroundState

@Composable
fun CardsTab(
    project: Project,
    issues: Map<String, CardIssues>,
    vm: ProjectViewModel,
    onOpenCard: (String) -> Unit,
    onPreview: (Int) -> Unit,
    onGoToSong: () -> Unit,
    onGoToDesign: () -> Unit,
) {
    val bg by rememberBackgroundState(project.background)
    var confirmRegenerate by rememberSaveable { mutableStateOf(false) }
    val overflowCount = project.cards.count { issues[it.id]?.overflow == true }

    if (project.cards.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("No cards yet", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            Text(
                "Add the lyrics on the Song tab and generate cards, or start with an empty card and type.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            OutlinedButton(onClick = onGoToSong) { Text("Go to lyrics") }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { vm.addCardAfter(null)?.let(onOpenCard) }) { Text("Add an empty card") }
        }
        return
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "header") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${project.cards.size} cards", style = MaterialTheme.typography.titleMedium)
                        if (overflowCount > 0) {
                            Text("$overflowCount need fixing before export", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    IconButton(onClick = { onPreview(0) }) { Icon(Icons.Filled.PlayArrow, contentDescription = "Preview the sequence") }
                    IconButton(onClick = { vm.addCardAfter(null)?.let(onOpenCard) }) { Icon(Icons.Filled.Add, contentDescription = "Add a card at the end") }
                }
                if (bg == BackgroundState.Missing) {
                    NoticeCard("The background image can't be found on this device. Choose it again in Design.", isError = true, actionLabel = "Design", onAction = onGoToDesign)
                }
                if (project.sourceChangedSinceGeneration) {
                    NoticeCard(
                        "Lyrics or split settings changed since these cards were made.",
                        actionLabel = "Regenerate…",
                        onAction = { confirmRegenerate = true },
                    )
                }
                if (overflowCount > 0) {
                    NoticeCard(
                        "$overflowCount cards have text that doesn't fit. Open a card to reduce the font, enlarge the text area, move or split lines.",
                        isError = true,
                    )
                }
            }
        }
        itemsIndexed(project.cards, key = { _, c -> c.id }) { index, card ->
            CardRow(
                project = project,
                card = card,
                index = index,
                total = project.cards.size,
                issues = issues[card.id],
                background = bg,
                onOpen = { onOpenCard(card.id) },
                vm = vm,
            )
        }
    }

    if (confirmRegenerate) {
        val count = remember(project.lyrics, project.splitSettings) { CardGenerator.generate(project.lyrics, project.splitSettings).size }
        ConfirmDialog(
            title = "Regenerate cards?",
            text = "This replaces all ${project.cards.size} cards with $count new cards made from the lyrics." +
                (if (project.cardsEditedSinceGeneration) " Your manual card edits will be lost." else "") +
                (if (project.video.cardTimings.isNotEmpty()) " Video timings will be cleared." else "") + " You can undo this right afterwards.",
            confirmLabel = "Replace cards",
            onConfirm = { confirmRegenerate = false; vm.generateCards() },
            onDismiss = { confirmRegenerate = false },
        )
    }
}

@Composable
private fun CardRow(
    project: Project,
    card: LyricCard,
    index: Int,
    total: Int,
    issues: CardIssues?,
    background: BackgroundState,
    onOpen: () -> Unit,
    vm: ProjectViewModel,
) {
    var menu by remember { mutableStateOf(false) }
    val overflow = issues?.overflow == true
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onOpen),
        colors = if (overflow) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)) else CardDefaults.cardColors(),
    ) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(if (project.aspectRatio.ratio > 1f) 120.dp else 72.dp).clip(RoundedCornerShape(6.dp))) {
                CardCanvas(
                    project = project,
                    card = card,
                    background = background.bitmap,
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Card ${index + 1} thumbnail" },
                    showOverflowOutline = overflow,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${index + 1}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (card.styleOverride != null) {
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Filled.Tune, contentDescription = "Custom style", modifier = Modifier.padding(0.dp).width(16.dp))
                    }
                }
                Text(
                    card.lines.joinToString(" / ").ifBlank { "(empty card)" },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                when {
                    overflow -> IssueChip("Text doesn't fit")
                    issues?.isBlank == true -> IssueChip("Empty card")
                    issues?.outsideGuides == true -> Text("Outside safe-area guides", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Column {
                IconButton(onClick = { vm.moveCard(card.id, -1) }, enabled = index > 0) {
                    Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Move card ${index + 1} up")
                }
                IconButton(onClick = { vm.moveCard(card.id, 1) }, enabled = index < total - 1) {
                    Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Move card ${index + 1} down")
                }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More actions for card ${index + 1}") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Edit") }, onClick = { menu = false; onOpen() })
                    DropdownMenuItem(text = { Text("Duplicate") }, onClick = { menu = false; vm.duplicateCard(card.id) })
                    DropdownMenuItem(text = { Text("Add empty card after") }, onClick = { menu = false; vm.addCardAfter(card.id) })
                    if (index < total - 1) {
                        DropdownMenuItem(text = { Text("Merge with next card") }, onClick = { menu = false; vm.mergeWithNext(card.id) })
                        DropdownMenuItem(text = { Text("Move last line to next card") }, onClick = { menu = false; vm.moveLastLineToNext(card.id) })
                    }
                    if (index > 0) {
                        DropdownMenuItem(text = { Text("Move first line to previous card") }, onClick = { menu = false; vm.moveFirstLineToPrevious(card.id) })
                    }
                    DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; vm.deleteCard(card.id) })
                }
            }
        }
    }
}

@Composable
private fun IssueChip(text: String) {
    AssistChip(
        onClick = {},
        label = { Text(text) },
        leadingIcon = { Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
    )
}
