package io.github.devayesh.popcorn

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Only one destination is mounted at a time. Dispose the outgoing page at zero opacity,
 * then reveal the incoming page over the stable background. Interrupted transitions
 * retarget from the currently rendered page rather than stacking multiple screens.
 */
@Composable
internal fun CinemaFadeThrough(
    destination: LibraryPage,
    modifier: Modifier = Modifier,
    content: @Composable (LibraryPage) -> Unit,
) {
    var displayed by remember { mutableStateOf(destination) }
    val opacity = remember { Animatable(1f) }
    val offset = remember { Animatable(0f) }
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    val distanceOut = with(LocalDensity.current) { 10.dp.toPx() }
    val distanceIn = with(LocalDensity.current) { 16.dp.toPx() }
    LaunchedEffect(destination, direction, distanceOut, distanceIn) {
        if (displayed != destination) {
            val step = destination.ordinal.compareTo(displayed.ordinal) * direction
            coroutineScope {
                launch { opacity.animateTo(0f, tween(SignatureTiming.ScreenExitMillis)) }
                launch { offset.animateTo(-step * distanceOut, tween(SignatureTiming.ScreenExitMillis)) }
            }
            offset.snapTo(step * distanceIn)
            displayed = destination
        }
        coroutineScope {
            launch { opacity.animateTo(1f, tween(SignatureTiming.ScreenEnterMillis, easing = FastOutSlowInEasing)) }
            launch { offset.animateTo(0f, tween(SignatureTiming.ScreenEnterMillis, easing = FastOutSlowInEasing)) }
        }
    }
    Box(modifier.clipToBounds().background(MaterialTheme.colorScheme.background)) {
        Box(Modifier.fillMaxSize().graphicsLayer {
            alpha = opacity.value
            translationX = offset.value
        }) {
            key(displayed) { content(displayed) }
        }
    }
}
