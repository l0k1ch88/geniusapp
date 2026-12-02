package app.versecards.ui.editor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.versecards.model.AspectRatio
import app.versecards.model.Background
import app.versecards.model.Card
import app.versecards.model.GuidePreset
import app.versecards.model.Project
import app.versecards.render.BackgroundPainter
import app.versecards.ui.ProjectViewModel
import app.versecards.ui.components.BackgroundState
import app.versecards.ui.components.CardCanvas
import app.versecards.ui.components.ColorRow
import app.versecards.ui.components.NoticeCard
import app.versecards.ui.components.SectionHeader
import app.versecards.ui.components.SegmentedRow
import app.versecards.ui.components.SliderRow
import app.versecards.ui.components.StyleControls
import app.versecards.ui.components.SwitchRow
import app.versecards.ui.components.bitmap
import app.versecards.ui.components.rememberBackgroundState
import kotlin.math.max
import kotlin.math.roundToInt

private enum class BgKind { IMAGE, SOLID, GRADIENT }

private val SAMPLE_CARD = Card(id = "sample", lines = listOf("Your lyrics appear here", "in the style you choose"))

@Composable
fun DesignTab(project: Project, vm: ProjectViewModel) {
    var previewIndex by rememberSaveable { mutableIntStateOf(0) }
    var showGuides by rememberSaveable { mutableStateOf(true) }
    val bgState by rememberBackgroundState(project.background)
    val card = project.cards.getOrNull(previewIndex.coerceAtMost(project.cards.lastIndex)) ?: SAMPLE_CARD
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(vm::importBackground) }
    val pickImage = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val landscape = maxWidth > maxHeight
        val preview = @Composable { mod: Modifier ->
            PreviewPane(
                project = project,
                card = card,
                bgState = bgState,
                showGuides = showGuides,
                index = previewIndex,
                onIndexChange = { previewIndex = it },
                onPan = { dx, dy, zoom -> vm.updateImageBackground { img -> panImage(img, bgState, project.aspectRatio, dx, dy, zoom) } },
                previewHeightLimit = if (landscape) maxHeight else maxHeight * 0.42f,
                modifier = mod,
            )
        }
        val controls = @Composable { mod: Modifier ->
            Column(mod.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                SectionHeader("Canvas")
                SegmentedRow(AspectRatio.entries, project.aspectRatio, { it.label }, vm::setAspectRatio)
                Text(
                    "Exports at ${project.aspectRatio.widthPx} × ${project.aspectRatio.heightPx} px",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )

                SectionHeader("Background")
                val kind = when (project.background) { is Background.Image -> BgKind.IMAGE; is Background.Solid -> BgKind.SOLID; is Background.Gradient -> BgKind.GRADIENT }
                SegmentedRow(BgKind.entries, kind, { when (it) { BgKind.IMAGE -> "Image"; BgKind.SOLID -> "Colour"; BgKind.GRADIENT -> "Gradient" } }, { k ->
                    when (k) {
                        BgKind.IMAGE -> if (project.background !is Background.Image) pickImage()
                        BgKind.SOLID -> vm.setBackground(Background.Solid(0xFF111111))
                        BgKind.GRADIENT -> vm.setBackground(Background.DEFAULT)
                    }
                })
                Spacer(Modifier.height(8.dp))
                when (val bg = project.background) {
                    is Background.Image -> {
                        if (bgState == BackgroundState.Missing) {
                            NoticeCard("The background image is no longer available on this device. Choose it again to continue.", isError = true, actionLabel = "Choose", onAction = pickImage)
                            Spacer(Modifier.height(8.dp))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = pickImage) {
                                Icon(Icons.Filled.Image, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Choose image")
                            }
                            OutlinedButton(onClick = { vm.updateImageBackground { it.copy(zoom = 1f, offsetX = 0f, offsetY = 0f) } }) { Text("Reset position") }
                        }
                        Text(
                            "Drag the preview to move the image; pinch to zoom.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        SliderRow("Zoom", bg.zoom, 1f..BackgroundPainter.MAX_ZOOM, "%.1f×".format(bg.zoom), { z -> vm.updateImageBackground { it.copy(zoom = z) } })
                        SliderRow("Horizontal position", bg.offsetX, -1f..1f, "${(bg.offsetX * 100).roundToInt()}", { x -> vm.updateImageBackground { it.copy(offsetX = x) } })
                        SliderRow("Vertical position", bg.offsetY, -1f..1f, "${(bg.offsetY * 100).roundToInt()}", { y -> vm.updateImageBackground { it.copy(offsetY = y) } })
                    }
                    is Background.Solid -> ColorRow("Background colour", bg.color, { vm.setBackground(bg.copy(color = it)) })
                    is Background.Gradient -> {
                        ColorRow("Start colour", bg.startColor, { vm.setBackground(bg.copy(startColor = it)) })
                        ColorRow("End colour", bg.endColor, { vm.setBackground(bg.copy(endColor = it)) })
                        SliderRow("Angle", bg.angleDegrees, 0f..360f, "${bg.angleDegrees.roundToInt()}°", { vm.setBackground(bg.copy(angleDegrees = it.roundToInt().toFloat())) })
                    }
                }

                SectionHeader("Safe-area guides")
                Text(
                    "Guides show roughly where short-video apps may place buttons and captions on a 9:16 video. They're approximations, not official platform specifications, apply to the 9:16 canvas only, and never appear in exported images.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SwitchRow("Show guides while editing", showGuides, { showGuides = it })
                SwitchRow("Warn when text is outside the guides", project.guides.enabled, { on -> vm.updateGuides { it.copy(enabled = on) } })
                SegmentedRow(GuidePreset.entries, project.guides.preset, {
                    when (it) { GuidePreset.SHORT_VIDEO_APPROX -> "TikTok-like"; GuidePreset.REELS_APPROX -> "Reels-like"; GuidePreset.CUSTOM -> "Custom" }
                }, { preset -> vm.updateGuides { app.versecards.model.GuideSettings.forPreset(preset, it) } })
                if (project.guides.preset == GuidePreset.CUSTOM) {
                    SliderRow("Top", project.guides.top, 0f..0.4f, "${(project.guides.top * 100).roundToInt()}%", { v -> vm.updateGuides { it.copy(top = v) } })
                    SliderRow("Bottom", project.guides.bottom, 0f..0.4f, "${(project.guides.bottom * 100).roundToInt()}%", { v -> vm.updateGuides { it.copy(bottom = v) } })
                    SliderRow("Left", project.guides.left, 0f..0.4f, "${(project.guides.left * 100).roundToInt()}%", { v -> vm.updateGuides { it.copy(left = v) } })
                    SliderRow("Right", project.guides.right, 0f..0.4f, "${(project.guides.right * 100).roundToInt()}%", { v -> vm.updateGuides { it.copy(right = v) } })
                }
                OutlinedButton(onClick = vm::fitTextAreaToGuides, modifier = Modifier.padding(top = 4.dp)) { Text("Fit text area inside guides") }

                SectionHeader("Project style")
                OutlinedButton(onClick = vm::applyBandPreset, modifier = Modifier.fillMaxWidth()) { Text("Apply band look") }
                OutlinedTextField(value = project.bandTag, onValueChange = vm::setBandTag, label = { Text("Band tag (optional)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(value = project.watermark, onValueChange = vm::setWatermark, label = { Text("Watermark (optional)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Text(
                    "Applies to every card except cards with their own custom style (marked with a tune icon in the list).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                StyleControls(project.globalStyle, { s -> vm.updateGlobalStyle { s } })
                Spacer(Modifier.height(32.dp))
            }
        }
        if (landscape) {
            Row(Modifier.fillMaxSize()) {
                preview(Modifier.weight(1f).fillMaxHeight())
                controls(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                preview(Modifier.fillMaxWidth())
                controls(Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
}

@Composable
private fun PreviewPane(
    project: Project,
    card: Card,
    bgState: BackgroundState,
    showGuides: Boolean,
    index: Int,
    onIndexChange: (Int) -> Unit,
    onPan: (dx: Float, dy: Float, zoom: Float) -> Unit,
    previewHeightLimit: androidx.compose.ui.unit.Dp,
    modifier: Modifier,
) {
    val currentOnPan by rememberUpdatedState(onPan)
    val isImage = project.background is Background.Image
    Column(modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.height(previewHeightLimit - 56.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
            BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val widthPx = constraints.maxWidth.toFloat()
                CardCanvas(
                    project = project,
                    card = card,
                    background = bgState.bitmap,
                    showGuides = showGuides,
                    showOverflowOutline = true,
                    modifier = Modifier
                        .aspectRatio(project.aspectRatio.ratio, matchHeightConstraintsFirst = project.aspectRatio.ratio < 1.5f)
                        .semantics { contentDescription = "Card preview" }
                        .then(
                            if (isImage) Modifier.pointerInput(project.aspectRatio) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    // Convert screen pixels to canvas pixels using the drawn width.
                                    val canvasPerScreen = project.aspectRatio.widthPx / max(1f, size.width.toFloat())
                                    currentOnPan(pan.x * canvasPerScreen, pan.y * canvasPerScreen, zoom)
                                }
                            } else Modifier,
                        ),
                )
                if (widthPx <= 0f) Unit
            }
        }
        if (project.cards.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { onIndexChange((index - 1).coerceAtLeast(0)) }, enabled = index > 0) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous card")
                }
                Text("Card ${index.coerceAtMost(project.cards.lastIndex) + 1} of ${project.cards.size}", style = MaterialTheme.typography.labelLarge)
                IconButton(onClick = { onIndexChange((index + 1).coerceAtMost(project.cards.lastIndex)) }, enabled = index < project.cards.lastIndex) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next card")
                }
            }
        } else {
            FilterChip(selected = false, onClick = {}, label = { Text("Sample text — generate cards to preview your lyrics") })
        }
    }
}

/** Applies a drag (in canvas pixels) and pinch zoom to an image background's normalized position. */
private fun panImage(img: Background.Image, bgState: BackgroundState, aspect: AspectRatio, dx: Float, dy: Float, zoomChange: Float): Background.Image {
    val bitmap = bgState.bitmap ?: return img
    val zoom = (img.zoom * zoomChange).coerceIn(1f, BackgroundPainter.MAX_ZOOM)
    val cover = max(aspect.widthPx / bitmap.width.toFloat(), aspect.heightPx / bitmap.height.toFloat()) * zoom
    val rangeX = (bitmap.width * cover - aspect.widthPx) / 2f
    val rangeY = (bitmap.height * cover - aspect.heightPx) / 2f
    val ox = if (rangeX > 0.5f) (img.offsetX - dx / rangeX).coerceIn(-1f, 1f) else img.offsetX
    val oy = if (rangeY > 0.5f) (img.offsetY - dy / rangeY).coerceIn(-1f, 1f) else img.offsetY
    return img.copy(zoom = zoom, offsetX = ox, offsetY = oy)
}
