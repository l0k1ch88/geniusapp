package app.versecards.ui.editor

import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.versecards.export.ExportNaming
import app.versecards.export.ExportStatus
import app.versecards.export.ExportTarget
import app.versecards.export.TimingSheet
import app.versecards.model.Background
import app.versecards.model.Project
import app.versecards.render.CardAnalyzer
import app.versecards.render.CardIssues
import app.versecards.ui.ProjectViewModel
import app.versecards.ui.components.BackgroundState
import app.versecards.ui.components.CardCanvas
import app.versecards.ui.components.NoticeCard
import app.versecards.ui.components.SectionHeader
import app.versecards.ui.components.bitmap
import app.versecards.ui.components.rememberBackgroundState
import app.versecards.ui.playback.LocalEditorPlayback
import app.versecards.video.PlaybackCues
import app.versecards.video.VideoTimeline

@Composable
fun ExportTab(project: Project, issues: Map<String, CardIssues>, vm: ProjectViewModel, onOpenCard: (String) -> Unit, onGoToDesign: () -> Unit) {
    val context = LocalContext.current
    val status by vm.exportStatus.collectAsStateWithLifecycle()
    val bgState by rememberBackgroundState(project.background)
    var confirmOverflowFor by rememberSaveable { mutableStateOf<ExportTarget?>(null) }
    var lastTarget by rememberSaveable { mutableStateOf<ExportTarget?>(null) }

    val total = project.cards.size
    val playback = LocalEditorPlayback.current
    val includesTimingSheet = remember(project.cards, project.video) { TimingSheet.rows(project).isNotEmpty() }
    val overflowIndices = project.cards.mapIndexedNotNull { i, c -> if (issues[c.id]?.overflow == true) i else null }
    val blankIndices = project.cards.mapIndexedNotNull { i, c -> if (c.isBlank) i else null }
    val outsideGuideCount = project.cards.count { issues[it.id]?.outsideGuides == true }
    val backgroundMissing = project.background is Background.Image && bgState == BackgroundState.Missing
    val running = status is ExportStatus.Running // any project: only one export runs at a time

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.exportToFolder(uri)
    }
    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) vm.exportToZip(uri, displayName(context, uri) ?: "ZIP file")
    }

    fun launch(target: ExportTarget) {
        lastTarget = target
        when (target) {
            ExportTarget.FOLDER -> folderPicker.launch(null)
            ExportTarget.ZIP -> zipPicker.launch(ExportNaming.sanitize(ExportNaming.baseName(project.title, project.artist)) + ".zip")
            ExportTarget.SHARE_IMAGES -> vm.exportForShare(asZip = false)
            ExportTarget.SHARE_ZIP -> vm.exportForShare(asZip = true)
        }
    }

    fun request(target: ExportTarget) {
        // Measure the exact snapshot being exported; the background analysis may still be catching up.
        val overflowNow = CardAnalyzer.analyzeAll(project).values.any { it.overflow }
        if (overflowNow) confirmOverflowFor = target else launch(target)
    }

    // Open the share sheet once when a share export finishes.
    LaunchedEffect(status) {
        val s = status
        if (s is ExportStatus.Succeeded && s.projectId == project.id && s.shareUris.isNotEmpty() && !s.shareSheetShown) {
            vm.markShareSheetShown()
            share(context, s.shareUris, s.shareMimeType)
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("$total PNG images", style = MaterialTheme.typography.titleLarge)
                Text("${project.aspectRatio.widthPx} × ${project.aspectRatio.heightPx} px (${project.aspectRatio.label})", style = MaterialTheme.typography.bodyMedium)
                if (total > 0) {
                    Text(
                        "Named in playback order: ${ExportNaming.fileName(0, total)}" +
                            if (total > 1) " … ${ExportNaming.fileName(total - 1, total)}" else "",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    "Import the images into your video editor in name order. Guides and editing outlines are never included.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }

        if (total == 0) {
            Spacer(Modifier.height(12.dp))
            NoticeCard("There are no cards to export yet. Generate cards on the Song tab first.")
            return@Column
        }

        if (playback?.hasPosition?.value == true) {
            val index = playback.activeCardIndex.value
            val songRange = PlaybackCues.cardSongRange(playback.timeline.value, index)
            if (index in project.cards.indices && songRange != null) {
                ActiveExportCard(project, index, songRange, bgState.bitmap)
            }
        }
        SectionHeader("Before you export")
        if (includesTimingSheet) {
            Text(
                "Includes timings.csv and timings.lrc for your video editor.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        if (overflowIndices.isEmpty() && blankIndices.isEmpty() && !backgroundMissing && outsideGuideCount == 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("All cards fit. Ready to export.")
            }
        }
        if (backgroundMissing) {
            NoticeCard("The background image is missing. Choose it again before exporting.", isError = true, actionLabel = "Design", onAction = onGoToDesign)
            Spacer(Modifier.height(8.dp))
        }
        overflowIndices.forEach { i ->
            IssueRow("Card ${i + 1}: text doesn't fit the text area", isError = true) { onOpenCard(project.cards[i].id) }
        }
        blankIndices.forEach { i ->
            IssueRow("Card ${i + 1} is empty (exports as background only)", isError = false) { onOpenCard(project.cards[i].id) }
        }
        if (outsideGuideCount > 0) {
            Text(
                "$outsideGuideCount cards have text outside the safe-area guides. This is only a hint; it won't stop the export.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }

        SectionHeader("Export")
        val enabled = !running && !backgroundMissing
        ExportButton("Save images to a folder…", Icons.Filled.Folder, enabled, primary = true, tag = "export_folder") { request(ExportTarget.FOLDER) }
        ExportButton("Save as one ZIP file…", Icons.Filled.Archive, enabled, tag = "export_zip") { request(ExportTarget.ZIP) }
        ExportButton("Share images…", Icons.Filled.Share, enabled, tag = "export_share") { request(ExportTarget.SHARE_IMAGES) }
        ExportButton("Share as ZIP…", Icons.Filled.Share, enabled, tag = "export_share_zip") { request(ExportTarget.SHARE_ZIP) }
        Text(
            "The folder option creates a new sub-folder named after the song inside the location you pick. No storage permission is needed.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )

        Spacer(Modifier.height(12.dp))
        StatusPanel(
            status = status,
            projectId = project.id,
            onCancel = vm::cancelExport,
            onDismiss = vm::dismissExportStatus,
            onRetry = { lastTarget?.let { request(it) } },
            onShareAgain = { s -> share(context, s.shareUris, s.shareMimeType) },
        )
        Spacer(Modifier.height(24.dp))
    }

    confirmOverflowFor?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmOverflowFor = null },
            title = { Text("Some text doesn't fit") },
            text = {
                Text(
                    "Cards ${overflowIndices.joinToString { "${it + 1}" }} have more text than fits in the text area. " +
                        "The text won't be shrunk; it will run past the text area and may be cut off at the edge of the image. " +
                        "Fix these cards first, or export anyway.",
                )
            },
            confirmButton = { TextButton(onClick = { confirmOverflowFor = null; launch(target) }) { Text("Export anyway") } },
            dismissButton = {
                TextButton(onClick = {
                    confirmOverflowFor = null
                    overflowIndices.firstOrNull()?.let { onOpenCard(project.cards[it].id) }
                }) { Text("Fix cards") }
            },
        )
    }
}

@Composable
private fun ActiveExportCard(project: Project, index: Int, songRange: LongRange, background: Bitmap?) {
    val colors = MaterialTheme.colorScheme
    val filename = ExportNaming.fileName(index, project.cards.size)
    val start = VideoTimeline.formatTime(songRange.first)
    // The range includes the last millisecond before the cut.
    val end = VideoTimeline.formatTime(songRange.last + 1)
    Card(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).semantics(mergeDescendants = true) { selected = true },
        colors = CardDefaults.cardColors(containerColor = colors.primaryContainer, contentColor = colors.onPrimaryContainer),
    ) {
        Row(
            Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CardCanvas(project, project.cards[index], background, Modifier.width(56.dp).border(1.dp, colors.primary))
            Column {
                Text(filename, style = MaterialTheme.typography.titleSmall)
                Text("plays $start–$end", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun IssueRow(text: String, isError: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        Text(text, modifier = Modifier.weight(1f))
        Text("Fix", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun ExportButton(label: String, icon: ImageVector, enabled: Boolean, primary: Boolean = false, tag: String, onClick: () -> Unit) {
    val mod = Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag(tag)
    if (primary) {
        Button(onClick = onClick, enabled = enabled, modifier = mod) {
            Icon(icon, contentDescription = null); Spacer(Modifier.width(8.dp)); Text(label)
        }
    } else {
        OutlinedButton(onClick = onClick, enabled = enabled, modifier = mod) {
            Icon(icon, contentDescription = null); Spacer(Modifier.width(8.dp)); Text(label)
        }
    }
}

@Composable
private fun StatusPanel(
    status: ExportStatus,
    projectId: String,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onShareAgain: (ExportStatus.Succeeded) -> Unit,
) {
    when (status) {
        ExportStatus.Idle -> Unit
        is ExportStatus.Running -> if (status.projectId == projectId) Card(Modifier.fillMaxWidth().testTag("export_status")) {
            Column(Modifier.padding(16.dp)) {
                Text("Exporting card ${minOf(status.done + 1, status.total)} of ${status.total}…", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { if (status.total == 0) 0f else status.done / status.total.toFloat() }, modifier = Modifier.fillMaxWidth())
                TextButton(onClick = onCancel) { Text("Cancel") }
            }
        } else {
            Text("Another project is being exported. Export here when it finishes.", style = MaterialTheme.typography.bodyMedium)
        }
        is ExportStatus.Succeeded -> if (status.projectId == projectId) Card(Modifier.fillMaxWidth().testTag("export_status")) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        when (status.target) {
                            ExportTarget.FOLDER -> "Saved ${status.count} images to ${status.locationName}"
                            ExportTarget.ZIP -> "Saved ${status.count} images in ${status.locationName}"
                            ExportTarget.SHARE_IMAGES -> "${status.count} images ready to share"
                            ExportTarget.SHARE_ZIP -> "ZIP with ${status.count} images ready to share"
                        },
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (status.shareUris.isNotEmpty()) TextButton(onClick = { onShareAgain(status) }) { Text("Share again") }
                    TextButton(onClick = onDismiss) { Text("Done") }
                }
            }
        }
        is ExportStatus.Failed -> if (status.projectId == projectId) Card(Modifier.fillMaxWidth().testTag("export_status")) {
            Column(Modifier.padding(16.dp)) {
                Text("Export failed", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                Text(status.message)
                if (status.completed > 0) {
                    Text(
                        "${status.completed} of ${status.total} images were written" + (status.partialLocation?.let { " to $it" } ?: "") +
                            ". The export is incomplete. Retrying creates a fresh export.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onRetry) { Text("Retry") }
                    TextButton(onClick = onDismiss) { Text("Dismiss") }
                }
            }
        }
        is ExportStatus.Cancelled -> if (status.projectId == projectId) Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Export cancelled after ${status.completed} of ${status.total} images.", style = MaterialTheme.typography.titleMedium)
                status.partialLocation?.let { if (status.completed > 0) Text("Partial files were left in $it.", style = MaterialTheme.typography.bodySmall) }
                TextButton(onClick = onDismiss) { Text("OK") }
            }
        }
    }
}

internal fun share(context: android.content.Context, uris: List<Uri>, mime: String) {
    if (uris.isEmpty()) return
    val intent = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.first())
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    }.apply {
        type = mime
        clipData = ClipData.newUri(context.contentResolver, "Lyric cards", uris.first()).also { clip ->
            uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
        }
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, if (mime == "video/mp4") "Share lyric video" else "Share lyric cards"))
}

private fun displayName(context: android.content.Context, uri: Uri): String? = try {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
} catch (e: Exception) {
    null
}
