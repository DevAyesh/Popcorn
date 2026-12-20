package io.github.devayesh.popcorn

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun SeriesWatchProgress(
    watched: Int, total: Int, seasons: Int, onMarkAll: () -> Unit, onConfirmUnwatch: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val complete = total > 0 && watched == total
    val count = animateIntAsState(watched, tween(540, easing = FastOutSlowInEasing), label = "Watched total")
    val fontScale = LocalDensity.current.fontScale
    val status: @Composable (Modifier) -> Unit = { modifier ->
        Row(
            modifier.semantics(mergeDescendants = true) { contentDescription = "$watched of $total watched" },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SeriesProgressRing(watched, total, complete)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "${count.value} of $total watched",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clearAndSetSemantics {},
                )
                AnimatedContent(
                    targetState = complete,
                    transitionSpec = { fadeIn(tween(210)) togetherWith fadeOut(tween(180)) },
                    label = "Series watch status",
                ) { done ->
                    Text(
                        if (done) "All episodes completed" else "Across $seasons ${if (seasons == 1) "season" else "seasons"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
    val action: @Composable () -> Unit = {
        val interaction = remember { MutableInteractionSource() }
        val pressed by interaction.collectIsPressedAsState()
        val scale by animateFloatAsState(if (pressed) .96f else 1f, tween(125), label = "Series watch action press")
        FilledTonalButton(
            onClick = if (complete) onConfirmUnwatch else onMarkAll,
            interactionSource = interaction,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = colors.primaryContainer, contentColor = colors.onPrimaryContainer,
            ),
            shape = RoundedCornerShape(14.dp),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            modifier = Modifier.heightIn(min = 48.dp).graphicsLayer { scaleX = scale; scaleY = scale },
        ) { Text(if (complete) "Mark unwatched" else "Mark all") }
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = colors.surfaceVariant,
        contentColor = colors.onSurface,
    ) {
        BoxWithConstraints(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            // At narrow or large-font sizes a deliberate second row keeps both the
            // complete label and 48 dp action usable, without squeezing the ring.
            if (maxWidth < ((if (complete) 270 else 244) * fontScale.coerceAtLeast(1f)).dp) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    status(Modifier.fillMaxWidth())
                    Box(Modifier.align(Alignment.End)) { action() }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    status(Modifier.weight(1f))
                    action()
                }
            }
        }
    }
}

@Composable
private fun SeriesProgressRing(watched: Int, total: Int, complete: Boolean) {
    val colors = MaterialTheme.colorScheme
    val fraction = animateFloatAsState(
        targetValue = if (total == 0) 0f else watched.toFloat() / total,
        animationSpec = tween(540, easing = FastOutSlowInEasing), label = "Series progress arc",
    )
    val showCheck by remember(fraction, complete) { derivedStateOf { complete && fraction.value >= .9999f } }
    val check = animateFloatAsState(if (showCheck) 1f else 0f, tween(240), label = "Series completion check")
    val textOpacity = animateFloatAsState(if (showCheck) 0f else 1f, tween(200), label = "Series percent opacity")
    val percentage by remember(fraction, watched, total, showCheck) {
        derivedStateOf {
            if (showCheck) 100
            else if (fraction.value < .9999f) (fraction.value * 100).roundToInt().coerceIn(0, 99)
            else WatchHistoryPolicy.watchedPercentage(watched, total)
        }
    }
    Box(Modifier.size(50.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val width = 3.5.dp.toPx()
            val ring = Size(size.width - width, size.height - width)
            val start = Offset(width / 2, width / 2)
            val stroke = Stroke(width, cap = StrokeCap.Round)
            drawArc(colors.onSurfaceVariant.copy(alpha = .33f), 0f, 360f, false, topLeft = start, size = ring, style = stroke)
            if (fraction.value > 0f) {
                drawArc(colors.onPrimaryContainer, -90f, fraction.value * 360, false, topLeft = start, size = ring, style = stroke)
            }
            val reveal = check.value
            if (reveal > 0f) {
                val a = Offset(size.width * .31f, size.height * .51f)
                val b = Offset(size.width * .45f, size.height * .64f)
                val c = Offset(size.width * .70f, size.height * .39f)
                val first = (reveal / .36f).coerceIn(0f, 1f)
                val second = ((reveal - .36f) / .64f).coerceIn(0f, 1f)
                drawLine(colors.onPrimaryContainer, a, a + (b - a) * first, width, StrokeCap.Round)
                if (second > 0) drawLine(colors.onPrimaryContainer, b, b + (c - b) * second, width, StrokeCap.Round)
            }
        }
        // Visual shorthand only: the adjacent count and completion status are
        // accessible without announcing intermediate animation frames. Limit
        // decoration at large font scales so three digits still fit the ring.
        val density = LocalDensity.current
        Text(
            "$percentage%", color = colors.onSurface, fontWeight = FontWeight.SemiBold,
            fontSize = with(density) { 13.dp.toSp() },
            modifier = Modifier.graphicsLayer { alpha = textOpacity.value },
        )
    }
}
