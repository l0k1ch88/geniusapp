package app.versecards.ui.card

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.GridOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.versecards.model.CardStyle
import app.versecards.ui.ProjectViewModel
import app.versecards.ui.components.CardCanvas
import app.versecards.ui.components.NoticeCard
import app.versecards.ui.components.SectionHeader
import app.versecards.ui.components.StyleControls
import app.versecards.ui.components.SwitchRow
import app.versecards.ui.components.bitmap
import app.versecards.ui.components.rememberBackgroundState
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CardEditorScreen(vm: ProjectViewModel, initialCardId: String, onBack: () -> Unit, onPreview: (Int) -> Unit) {
    val project by vm.project.collectAsStateWithLifecycle()
    val issues by vm.issues.collectAsStateWithLifecycle()
    val undoLabel by vm.undoLabel.collectAsStateWithLifecycle()
    var cardId by rememberSaveable { mutableStateOf(initialCardId) }
    var showGuides by rememberSaveable { mutableStateOf(true) }
    val snackbar = remember { SnackbarHostState() }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.flush() }
    LaunchedEffect(vm) {
        vm.messages.collect { msg ->
            val r = snackbar.showSnackbar(msg.text, actionLabel = if (msg.undoable) "Undo" else null, duration = SnackbarDuration.Short, withDismissAction = !msg.undoable)
            if (r == SnackbarResult.ActionPerformed) vm.undo()
        }
    }

    val p = project
    if (p == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val index = p.cards.indexOfFirst { it.id == cardId }
    // The card can disappear (deleted, merged away, undo); fall back to a neighbour or leave.
    LaunchedEffect(index, p.cards.size) {
        if (index < 0) {
            if (p.cards.isEmpty()) onBack() else cardId = p.cards[0].id
        }
    }
    if (index < 0) return
    val card = p.cards[index]
    val cardIssues = issues[card.id]
    val style = p.styleFor(card)
    val bg by rememberBackgroundState(p.background)

    var field by remember(card.id) { mutableStateOf(TextFieldValue(card.text, TextRange(card.text.length))) }
    // Texts this field sent recently. A card text not in this list came from outside (move line, undo...)
    // and replaces the field; echoes of our own typing never reset the cursor.
    val sentTexts = remember(card.id) { ArrayDeque<String>().apply { add(card.text) } }
    LaunchedEffect(card.text) {
        if (card.text !in sentTexts) {
            sentTexts.clear(); sentTexts.add(card.text)
            field = TextFieldValue(card.text, TextRange(card.text.length))
        }
    }

    fun select(i: Int) { p.cards.getOrNull(i)?.let { cardId = it.id } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Card ${index + 1} of ${p.cards.size}") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to card list") } },
                actions = {
                    IconButton(onClick = { select(index - 1) }, enabled = index > 0) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous card") }
                    IconButton(onClick = { select(index + 1) }, enabled = index < p.cards.lastIndex) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next card") }
                    if (undoLabel != null) IconButton(onClick = vm::undo) { Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo $undoLabel") }
                    IconButton(onClick = { onPreview(index) }) { Icon(Icons.Filled.PlayArrow, contentDescription = "Preview sequence from this card") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            val landscape = maxWidth > maxHeight
            val previewHeight = if (landscape) maxHeight else maxHeight * 0.45f
            val preview = @Composable { mod: Modifier ->
                Box(mod.padding(8.dp), contentAlignment = Alignment.Center) {
                    CardCanvas(
                        project = p,
                        card = card,
                        background = bg.bitmap,
                        showGuides = showGuides,
                        showOverflowOutline = true,
                        modifier = Modifier
                            .aspectRatio(p.aspectRatio.ratio, matchHeightConstraintsFirst = p.aspectRatio.ratio < 1.5f)
                            .semantics { contentDescription = "Card ${index + 1} preview" },
                    )
                    IconButton(onClick = { showGuides = !showGuides }, modifier = Modifier.align(Alignment.TopEnd)) {
                        Icon(if (showGuides) Icons.Filled.GridOff else Icons.Filled.GridOn, contentDescription = if (showGuides) "Hide safe-area guides" else "Show safe-area guides")
                    }
                }
            }
            val editor = @Composable { mod: Modifier ->
                Column(mod.verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 16.dp)) {
                    if (cardIssues?.overflow == true) {
                        OverflowHelp(
                            required = cardIssues.layout.requiredHeight,
                            available = cardIssues.layout.availableHeight,
                            canMoveNext = index < p.cards.lastIndex,
                            canSplit = card.lines.size > 1,
                            // Creates a custom style for this card if it doesn't have one yet.
                            onSmallerFont = { vm.updateCardStyle(card.id) { s -> s.copy(fontSizePx = (s.fontSizePx - 4f).coerceAtLeast(CardStyle.MIN_FONT_SIZE)) } },
                            onMoveLast = { vm.moveLastLineToNext(card.id) },
                            onSplitHalf = { vm.splitCardAtLine(card.id, (card.lines.size + 1) / 2) },
                        )
                        Spacer(Modifier.height(8.dp))
                    } else if (cardIssues?.outsideGuides == true) {
                        Text(
                            "Text extends outside the safe-area guides. That's fine if the video app won't cover it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedTextField(
                        value = field,
                        onValueChange = {
                            val textChanged = it.text != field.text
                            field = it
                            if (textChanged) {
                                sentTexts.addLast(it.text)
                                while (sentTexts.size > 32) sentTexts.removeFirst()
                                vm.setCardText(card.id, it.text)
                            }
                        },
                        label = { Text("Card text") },
                        supportingText = { Text("Each line is one lyric line. Long lines wrap on the card but stay one line.") },
                        minLines = 3,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier.fillMaxWidth().testTag("card_text"),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AssistChip(onClick = { vm.splitCardAt(card.id, field.text, field.selection.start) }, label = { Text("Split at cursor") })
                        if (index < p.cards.lastIndex) {
                            AssistChip(onClick = { vm.mergeWithNext(card.id) }, label = { Text("Merge with next") })
                            AssistChip(onClick = { vm.moveLastLineToNext(card.id) }, label = { Text("Last line → next card") })
                        }
                        if (index > 0) {
                            AssistChip(onClick = { val prev = p.cards[index - 1].id; vm.mergeWithPrevious(card.id); cardId = prev }, label = { Text("Merge with previous") })
                            AssistChip(onClick = { vm.moveFirstLineToPrevious(card.id) }, label = { Text("First line → previous card") })
                        }
                        AssistChip(onClick = { vm.addCardAfter(card.id)?.let { cardId = it } }, label = { Text("Add card after") })
                        AssistChip(onClick = { vm.duplicateCard(card.id) }, label = { Text("Duplicate") })
                        AssistChip(onClick = {
                            val neighbour = p.cards.getOrNull(index + 1)?.id ?: p.cards.getOrNull(index - 1)?.id
                            vm.deleteCard(card.id)
                            if (neighbour != null) cardId = neighbour else onBack()
                        }, label = { Text("Delete card") })
                    }

                    SectionHeader("Card style")
                    SwitchRow(
                        "Custom style for this card",
                        card.styleOverride != null,
                        { vm.setCustomStyle(card.id, it) },
                        supporting = if (card.styleOverride != null) "Changes below affect only this card." else "This card follows the project style from the Design tab.",
                    )
                    if (card.styleOverride != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { vm.resetCardStyle(card.id) }) { Text("Reset to project style") }
                            OutlinedButton(onClick = { vm.applyCardStyleToAll(card.id) }) { Text("Use for all cards") }
                        }
                        StyleControls(style, { s -> vm.updateCardStyle(card.id) { s } })
                    }
                    Spacer(Modifier.height(32.dp))
                }
            }
            if (landscape) {
                Row(Modifier.fillMaxSize()) {
                    preview(Modifier.weight(1f).fillMaxHeight())
                    editor(Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    preview(Modifier.fillMaxWidth().height(previewHeight))
                    editor(Modifier.weight(1f).fillMaxWidth())
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OverflowHelp(
    required: Float,
    available: Float,
    canMoveNext: Boolean,
    canSplit: Boolean,
    onSmallerFont: () -> Unit,
    onMoveLast: () -> Unit,
    onSplitHalf: () -> Unit,
) {
    val detail = if (required == Float.MAX_VALUE) "The text area is too narrow for this font size." else
        "The text needs ${required.roundToInt()} px of height but the text area has ${available.roundToInt()} px."
    NoticeCard("This card's text doesn't fit. $detail Nothing is shrunk automatically.", isError = true)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AssistChip(onClick = onSmallerFont, label = { Text("Smaller font (this card)") })
        if (canMoveNext) AssistChip(onClick = onMoveLast, label = { Text("Move last line to next card") })
        if (canSplit) AssistChip(onClick = onSplitHalf, label = { Text("Split card in two") })
    }
    Text(
        "You can also shrink the margins in the card style below, or in Design for all cards.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
