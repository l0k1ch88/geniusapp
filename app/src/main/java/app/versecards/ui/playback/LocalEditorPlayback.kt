package app.versecards.ui.playback

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.structuralEqualityPolicy
import app.versecards.video.PlaybackCues
import app.versecards.video.Timeline

@Stable
class EditorPlayback(
    val positionMs: State<Long>,
    val isPlaying: State<Boolean>,
    val hasPosition: State<Boolean>,
    val timeline: State<Timeline>,
    val activeCardIndex: State<Int>,
    val seekTo: (Long) -> Unit,
)

val LocalEditorPlayback = compositionLocalOf<EditorPlayback?> { null }

@Composable
internal fun rememberEditorPlayback(controller: PlaybackController, timeline: Timeline): EditorPlayback {
    val currentTimeline = rememberUpdatedState(timeline)
    return remember(controller) {
        val activeCardIndex = derivedStateOf(structuralEqualityPolicy()) {
            PlaybackCues.activeCard(currentTimeline.value, controller.positionMs.value)
        }
        EditorPlayback(
            controller.positionMs,
            controller.isPlaying,
            controller.hasPosition,
            currentTimeline,
            activeCardIndex,
            controller::seekTo,
        )
    }
}
