package app.versecards.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.versecards.lyrics.CardGenerator
import app.versecards.lyrics.LyricsParser
import app.versecards.model.Project
import app.versecards.model.SplitMode
import app.versecards.model.SplitSettings
import app.versecards.model.TimingSource
import app.versecards.sync.CardTimingMapper
import app.versecards.sync.LyricsHighlight
import app.versecards.sync.LyricsSignature
import app.versecards.sync.SyncState
import app.versecards.ui.ProjectViewModel
import app.versecards.ui.components.ConfirmDialog
import app.versecards.ui.components.NoticeCard
import app.versecards.ui.components.SectionHeader
import app.versecards.ui.components.SegmentedRow
import app.versecards.ui.components.SwitchRow
import app.versecards.ui.playback.LocalEditorPlayback

@Composable
fun SongTab(project: Project, vm: ProjectViewModel, onGenerated: () -> Unit, onEditBreaks: () -> Unit) {
    var confirmRegenerate by rememberSaveable { mutableStateOf(false) }
    var showImport by rememberSaveable(project.id) { mutableStateOf(false) }
    val lyricsRevision by vm.lyricsFieldRevision.collectAsStateWithLifecycle()
    val syncState by vm.syncState.collectAsStateWithLifecycle()
    val stanzas = remember(project.lyrics) { LyricsParser.parse(project.lyrics) }
    val lineCount = stanzas.sumOf { it.lines.size }
    val stanzaCount = stanzas.count { it.lines.isNotEmpty() }
    val labelCount = stanzas.count { it.label != null }
    val previewCount = remember(project.lyrics, project.splitSettings) { CardGenerator.generate(project.lyrics, project.splitSettings).size }
    val settings = project.splitSettings
    // Keep selection and typing local. Import and undo advance the revision to refresh the fields.
    var title by rememberSaveable(project.id, lyricsRevision, stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(project.title)) }
    var artist by rememberSaveable(project.id, lyricsRevision, stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(project.artist)) }
    var lyrics by rememberSaveable(project.id, lyricsRevision, stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(project.lyrics)) }
    var lyricsFocused by remember { mutableStateOf(false) }
    val playback = LocalEditorPlayback.current
    val activeIndex = playback?.takeIf { it.hasPosition.value }?.activeCardIndex?.value ?: -1
    val activeSpan = if (activeIndex >= 0) {
        remember(project.lyrics, project.cards, settings, project.generatedSignature, project.cardsEditedSinceGeneration) {
            CardTimingMapper.cardLineSpans(project)
        }.getOrNull(activeIndex)
    } else {
        null
    }
    val highlightColor = MaterialTheme.colorScheme.primaryContainer
    val lyricTransformation = remember(lyricsFocused, lyrics.text, project.lyrics, activeSpan, highlightColor) {
        if (lyricsFocused || activeSpan == null || lyrics.text != project.lyrics) {
            VisualTransformation.None
        } else {
            val ranges = LyricsHighlight.charRanges(lyrics.text, activeSpan)
            VisualTransformation { text ->
                val highlighted = AnnotatedString.Builder(text).apply {
                    for (range in ranges) addStyle(SpanStyle(background = highlightColor), range.first, range.last + 1)
                }
                TransformedText(highlighted.toAnnotatedString(), OffsetMapping.Identity)
            }
        }
    }

    fun generate() {
        if (vm.generateCards()) onGenerated()
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        OutlinedTextField(
            value = title,
            onValueChange = { title = it; vm.setTitle(it.text) },
            label = { Text("Song title") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth().testTag("title"),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = artist,
            onValueChange = { artist = it; vm.setArtist(it.text) },
            label = { Text("Artist") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth().testTag("artist"),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = lyrics,
            onValueChange = { lyrics = it; vm.setLyrics(it.text) },
            label = { Text("Lyrics") },
            placeholder = { Text("Paste or type the lyrics. One lyric line per line; leave an empty line between verses.") },
            minLines = 8,
            supportingText = {
                Text(
                    if (lineCount == 0) "No lyric lines yet" else
                        "$lineCount lyric lines in $stanzaCount stanzas" + if (labelCount > 0) ", $labelCount section labels" else "",
                )
            },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            visualTransformation = lyricTransformation,
            modifier = Modifier.fillMaxWidth().onFocusChanged { lyricsFocused = it.isFocused }.testTag("lyrics"),
        )
        OutlinedButton(
            onClick = { vm.addCardFromSelection(lyrics.text.substring(lyrics.selection.min, lyrics.selection.max), lyrics.selection.min) },
            enabled = !lyrics.selection.collapsed,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Make card from selection") }
        if (vm.lyricsProviders.isNotEmpty()) {
            TextButton(onClick = { showImport = true }) {
                Icon(Icons.Filled.CloudDownload, contentDescription = null)
                Spacer(Modifier.padding(4.dp))
                Text("Import lyrics from a service…")
            }
        }
        SongTimingStatus(project, syncState)

        SectionHeader("Cards")
        SegmentedRow(
            options = SplitMode.entries,
            selected = settings.mode,
            label = { when (it) { SplitMode.LINES -> "By lines"; SplitMode.STANZA -> "By stanza"; SplitMode.MANUAL -> "Manual" } },
            onSelect = vm::setSplitMode,
            title = "How to split",
        )
        Spacer(Modifier.height(8.dp))
        when (settings.mode) {
            SplitMode.LINES -> SegmentedRow(
                options = (SplitSettings.MIN_LINES_PER_CARD..SplitSettings.MAX_LINES_PER_CARD).toList(),
                selected = settings.linesPerCard,
                label = { "$it" },
                onSelect = vm::setLinesPerCard,
                title = "Lyric lines per card",
            )
            SplitMode.STANZA -> Text(
                "Each stanza becomes one card. Long stanzas may not fit — they will be marked so you can fix them.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SplitMode.MANUAL -> OutlinedButton(onClick = onEditBreaks, modifier = Modifier.fillMaxWidth(), enabled = lineCount > 0) {
                Text("Choose where each card starts ($previewCount cards)")
            }
        }
        SwitchRow(
            "Show section labels on cards",
            settings.includeSectionLabels,
            vm::setIncludeSectionLabels,
            supporting = "Labels like [Verse 1] or [Chorus] on their own line always start a new card. When shown, they appear above the first lines of their section.",
        )

        if (project.sourceChangedSinceGeneration) {
            Spacer(Modifier.height(8.dp))
            NoticeCard("The lyrics or split settings changed after the cards were made. Your current cards are kept until you regenerate them.")
        }

        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { if (project.cards.isEmpty()) generate() else confirmRegenerate = true },
                modifier = Modifier.weight(1f).testTag("generate"),
            ) {
                Icon(Icons.Filled.AutoAwesome, contentDescription = null)
                Spacer(Modifier.padding(4.dp))
                Text(if (project.cards.isEmpty()) "Generate $previewCount cards" else "Regenerate cards…")
            }
        }
        if (lineCount == 0) {
            Text(
                "Add lyrics above to generate cards.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        Spacer(Modifier.height(32.dp))
    }

    if (confirmRegenerate) {
        ConfirmDialog(
            title = "Regenerate cards?",
            text = buildString {
                append("This replaces all ${project.cards.size} current cards with $previewCount new cards made from the lyrics.")
                if (project.cardsEditedSinceGeneration) append(" Your manual card edits will be lost.")
                if (project.cards.any { it.styleOverride != null }) append(" Card-specific styles will be removed.")
                if (project.video.cardTimings.isNotEmpty()) append(" Video timings will be cleared.")
                append(" You can undo this right afterwards.")
            },
            confirmLabel = "Replace cards",
            onConfirm = { confirmRegenerate = false; generate() },
            onDismiss = { confirmRegenerate = false },
        )
    }
    if (showImport && vm.lyricsProviders.isNotEmpty()) {
        LyricsImportDialog(
            initialTitle = title.text,
            initialArtist = artist.text,
            hasLyrics = lyrics.text.isNotBlank(),
            audioDurationMs = project.video.audioDurationMs.takeIf { project.video.audioFileName != null && it > 0 },
            vm = vm,
            onDismiss = { showImport = false },
            onImported = { regenerate ->
                showImport = false
                confirmRegenerate = regenerate
            },
        )
    }
}

@Composable
private fun SongTimingStatus(project: Project, syncState: SyncState) {
    val source = if (project.cards.none { it.id in project.video.cardTimings }) {
        "none yet"
    } else {
        when (project.video.timingSource) {
            TimingSource.LRCLIB -> "synced from LRCLIB"
            TimingSource.ALIGNMENT -> "by alignment"
            TimingSource.LRC_FILE -> "from an .lrc file"
            TimingSource.NONE, TimingSource.MANUAL -> "tapped by hand"
        }
    }
    val stale = remember(project.lyrics, project.syncedLyrics) {
        project.syncedLyrics?.let { it.lyricsSignature != LyricsSignature.of(project.lyrics) } == true
    }
    val syncMessage = when (syncState) {
        is SyncState.Fetching, is SyncState.Aligning -> "Syncing timings…"
        is SyncState.AwaitingConsent -> "Review the sync request on the Video tab."
        is SyncState.Unavailable -> "Sync unavailable. See the Video tab."
        SyncState.Idle, is SyncState.Synced -> null
    }
    Column(Modifier.padding(vertical = 4.dp)) {
        Text("Timings: $source", style = MaterialTheme.typography.bodySmall)
        if (syncMessage != null) Text(syncMessage, style = MaterialTheme.typography.bodySmall)
        if (stale) {
            Text(
                "Lyrics changed since the last sync. Sync again on the Video tab.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
