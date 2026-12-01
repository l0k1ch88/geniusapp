package app.versecards.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import app.versecards.appContainer
import app.versecards.data.BackgroundLoad
import app.versecards.model.AspectRatio
import app.versecards.model.Background
import app.versecards.model.Card
import app.versecards.model.Project
import app.versecards.render.Box
import app.versecards.render.CardLayoutCalculator
import app.versecards.render.CardRenderer

/** Renderer shared by all on-screen previews (main thread only) so the blur cache is reused. */
private val PreviewRenderer = CardRenderer()

sealed interface BackgroundState {
    data object NotImage : BackgroundState
    data object Loading : BackgroundState
    data class Ready(val bitmap: Bitmap) : BackgroundState
    data object Missing : BackgroundState
}

val BackgroundState.bitmap: Bitmap? get() = (this as? BackgroundState.Ready)?.bitmap

/** Loads the project's background image at preview resolution. */
@Composable
fun rememberBackgroundState(background: Background): State<BackgroundState> {
    val images = LocalContext.current.appContainer.images
    val fileName = (background as? Background.Image)?.fileName
    return produceState<BackgroundState>(if (fileName == null) BackgroundState.NotImage else BackgroundState.Loading, fileName) {
        value = if (fileName == null) {
            BackgroundState.NotImage
        } else {
            when (val r = images.loadPreview(fileName)) {
                is BackgroundLoad.Loaded -> BackgroundState.Ready(r.bitmap)
                BackgroundLoad.Missing -> BackgroundState.Missing
            }
        }
    }
}

/**
 * Draws a card exactly as it will be exported: the same renderer runs on a canvas scaled from
 * export pixels to the composable's size. Guides and the overflow outline are editor-only
 * overlays drawn on top and never reach the exported image.
 */
@Composable
fun CardCanvas(
    project: Project,
    card: Card,
    background: Bitmap?,
    modifier: Modifier = Modifier,
    showGuides: Boolean = false,
    showOverflowOutline: Boolean = false,
) {
    val aspect = project.aspectRatio
    Canvas(modifier.aspectRatio(aspect.ratio).clipToBounds()) {
        val sx = size.width / aspect.widthPx
        val sy = size.height / aspect.heightPx
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            native.save()
            native.scale(sx, sy)
            PreviewRenderer.draw(native, project, card, background)
            native.restore()
        }
        if (showGuides && aspect == AspectRatio.PORTRAIT_9_16) {
            drawGuides(CardLayoutCalculator.guideBox(aspect, project.guides), sx, sy)
        }
        if (showOverflowOutline) {
            val layout = PreviewRenderer.layoutFor(project, card)
            if (layout.overflow) {
                drawBox(layout.lyricsArea, sx, sy, Color(0xFFFF5252), dashed = true, strokeWidth = 3f)
            }
        }
    }
}

private fun DrawScope.drawGuides(box: Box, sx: Float, sy: Float) {
    // Light tint so the preview's colours stay close to the export; the dashed edge carries the guide.
    val shade = Color(0x1FFF3D7F)
    val l = box.left * sx
    val t = box.top * sy
    val r = box.right * sx
    val b = box.bottom * sy
    drawRect(shade, Offset.Zero, Size(size.width, t))
    drawRect(shade, Offset(0f, b), Size(size.width, size.height - b))
    drawRect(shade, Offset(0f, t), Size(l, b - t))
    drawRect(shade, Offset(r, t), Size(size.width - r, b - t))
    drawBox(box, sx, sy, Color(0xCCFF3D7F), dashed = true, strokeWidth = 2f)
}

private fun DrawScope.drawBox(box: Box, sx: Float, sy: Float, color: Color, dashed: Boolean, strokeWidth: Float) {
    drawRect(
        color = color,
        topLeft = Offset(box.left * sx, box.top * sy),
        size = Size(box.width * sx, box.height * sy),
        style = Stroke(width = strokeWidth, pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(12f, 8f)) else null),
    )
}
