package app.versecards.ui.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GridOff
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.unit.dp
import app.versecards.ui.ProjectViewModel
import app.versecards.ui.components.CardCanvas
import app.versecards.ui.components.bitmap
import app.versecards.ui.components.rememberBackgroundState
import kotlinx.coroutines.delay

/** Full-screen, swipeable preview of every card in playback order, with optional auto-advance. */
@Composable
fun SequencePreviewScreen(vm: ProjectViewModel, startIndex: Int, onClose: () -> Unit) {
    val project by vm.project.collectAsStateWithLifecycle()
    val p = project
    if (p == null) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    if (p.cards.isEmpty()) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val pager = rememberPagerState(initialPage = startIndex.coerceIn(0, p.cards.lastIndex)) { p.cards.size }
    var playing by rememberSaveable { mutableStateOf(false) }
    var showGuides by rememberSaveable { mutableStateOf(false) }
    var chrome by rememberSaveable { mutableStateOf(true) }
    val bg by rememberBackgroundState(p.background)

    LaunchedEffect(playing, pager.currentPage) {
        if (playing) {
            delay(2500)
            if (pager.currentPage < p.cards.lastIndex) pager.animateScrollToPage(pager.currentPage + 1) else playing = false
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
            Box(
                Modifier
                    .fillMaxSize()
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { chrome = !chrome },
                contentAlignment = Alignment.Center,
            ) {
                CardCanvas(
                    project = p,
                    card = p.cards[page],
                    background = bg.bitmap,
                    showGuides = showGuides,
                    modifier = Modifier
                        .aspectRatio(p.aspectRatio.ratio, matchHeightConstraintsFirst = p.aspectRatio.ratio < 1f)
                        .semantics { contentDescription = "Card ${page + 1}: ${p.cards[page].lines.joinToString(" ")}" },
                )
            }
        }
        if (chrome) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .safeDrawingPadding()
                    .background(Color(0x88000000))
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Close preview", tint = Color.White) }
                Text(
                    "${pager.currentPage + 1} / ${p.cards.size}",
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { showGuides = !showGuides }) {
                    Icon(if (showGuides) Icons.Filled.GridOff else Icons.Filled.GridOn, contentDescription = if (showGuides) "Hide guides" else "Show guides", tint = Color.White)
                }
                IconButton(onClick = { playing = !playing }) {
                    Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = if (playing) "Pause" else "Play automatically", tint = Color.White)
                }
            }
        }
    }
}
