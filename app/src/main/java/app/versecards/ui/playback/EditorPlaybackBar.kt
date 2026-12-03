package app.versecards.ui.playback

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.versecards.model.BeatSnapMode
import app.versecards.model.VideoSettings
import app.versecards.video.VideoTimeline
import kotlin.math.roundToLong

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorPlaybackBar(
    controller: PlaybackController,
    playback: EditorPlayback,
    range: LongRange,
    cardCount: Int,
    video: VideoSettings,
    songFileMissing: Boolean,
) {
    val duration = range.last - range.first
    val playing = playback.isPlaying.value
    val position = playback.positionMs.value.coerceIn(range)
    val activeCard = playback.activeCardIndex.value
    val error = controller.error.value
    val canPlay = duration > 0 && error == null
    val sliderState = remember(range) { SliderState(trackRange = 0f..duration.toFloat()) }
    sliderState.value = (position - range.first).toFloat()
    val beats = remember(video.beatGrid, video.beatSnap, video.audioFileName, range) {
        val grid = video.beatGrid?.takeIf { it.audioFileName == video.audioFileName }
        val times = when (video.beatSnap) {
            BeatSnapMode.OFF -> emptyList()
            BeatSnapMode.BEAT -> grid?.beatsMs.orEmpty()
            BeatSnapMode.BAR -> grid?.let { it.downbeatsMs.ifEmpty { it.beatsMs } }.orEmpty()
        }
        if (duration > 0) {
            times.filter { it in range }.map { ((it - range.first).toDouble() / duration).toFloat() }
        } else {
            emptyList()
        }
    }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            Modifier.fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
        ) {
            IconButton(onClick = controller::toggle, enabled = canPlay) {
                Icon(
                    if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (playing) "Pause song" else "Play song",
                )
            }
            Column(Modifier.weight(1f)) {
                val tickColor = MaterialTheme.colorScheme.onSurface
                Slider(
                    state = sliderState,
                    onValueChange = { playback.seekTo(range.first + it.roundToLong()) },
                    enabled = canPlay,
                    modifier = Modifier.semantics { contentDescription = "Song position" },
                    track = { state ->
                        SliderDefaults.Track(
                            sliderState = state,
                            enabled = canPlay,
                            modifier = Modifier.drawWithContent {
                                drawContent()
                                for (fraction in beats) {
                                    val physicalFraction =
                                        if (layoutDirection == LayoutDirection.Rtl) 1f - fraction else fraction
                                    val x = size.width * physicalFraction
                                    drawLine(tickColor, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                                }
                            },
                        )
                    },
                )
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        "${VideoTimeline.formatTime(position)} / ${VideoTimeline.formatTime(range.last)}",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Text(
                        if (activeCard < 0) "Intro" else "Card ${activeCard + 1} of $cardCount",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                val notice = error ?: if (songFileMissing) "Song file missing" else null
                if (notice != null) {
                    Text(notice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}
