package io.github.devayesh.popcorn

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private data class DockEdges(val left: Float, val right: Float) {
    val center get() = (left + right) / 2f
}

/**
 * One opaque dock and one connected indicator. The leading edge arrives first
 * and the trailing edge catches it, including when a swipe/tap reverses direction.
 * Real laid-out bounds, not destination indices, accommodate RTL and resizing.
 */
@Composable
internal fun PopcornFloatingDock(
    page: LibraryPage,
    onDestination: (LibraryPage) -> Unit,
    modifier: Modifier = Modifier,
    enableHaptics: Boolean = true,
) {
    val density = LocalDensity.current
    val largeText = density.fontScale >= 1.35f
    val dockHeight = if (largeText) 72.dp else 64.dp
    val innerInset = with(density) { 4.dp.toPx() }
    val minimumIndicator = with(density) { 24.dp.toPx() }
    val colors = LocalCinemaColors.current
    val view = LocalView.current
    val inputMode = LocalInputModeManager.current
    val edgesByPage = remember { mutableStateMapOf<LibraryPage, DockEdges>() }
    var measuredWidth by remember { mutableIntStateOf(0) }
    var animatedWidth by remember { mutableIntStateOf(0) }
    val left = remember { Animatable(0f, visibilityThreshold = .5f) }
    val right = remember { Animatable(0f, visibilityThreshold = .5f) }
    val target = edgesByPage[page]

    LaunchedEffect(target, measuredWidth) {
        if (target == null || measuredWidth == 0) return@LaunchedEffect
        // On width changes, snap to the new coordinate space instead of sweeping
        // across old positions. Compose applies Android's animator scale to springs.
        if (animatedWidth != measuredWidth) {
            left.snapTo(target.left)
            right.snapTo(target.right)
            animatedWidth = measuredWidth
            return@LaunchedEffect
        }
        val movesRight = target.center >= (left.value + right.value) / 2f
        coroutineScope {
            launch {
                left.animateTo(target.left, spring(
                    dampingRatio = if (movesRight) .86f else .99f,
                    stiffness = if (movesRight) 420f else 920f,
                ))
            }
            launch {
                right.animateTo(target.right, spring(
                    dampingRatio = if (movesRight) .99f else .86f,
                    stiffness = if (movesRight) 920f else 420f,
                ))
            }
        }
    }

    fun currentEdges(): DockEdges? {
        if (target == null) return null
        if (measuredWidth == 0 || measuredWidth != animatedWidth) return target
        val width = measuredWidth.toFloat()
        val center = ((left.value + right.value) / 2f).coerceIn(0f, width)
        // Retargeting during a quick reversal must not split or invert the shape.
        return DockEdges(
            min(left.value, center - minimumIndicator / 2).coerceIn(0f, width),
            max(right.value, center + minimumIndicator / 2).coerceIn(0f, width),
        )
    }

    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        val horizontal = maxWidth >= 272.dp && density.fontScale < 1.45f
        val selectedWeight = if (horizontal) 2.05f else 1f
        Surface(
            modifier = Modifier.widthIn(max = 468.dp).fillMaxWidth(),
            shape = CircleShape,
            color = colors.surface,
            border = BorderStroke(1.dp, colors.divider),
        ) {
            Box(Modifier.height(dockHeight).padding(horizontal = 4.dp, vertical = 4.dp)) {
                Canvas(Modifier.fillMaxSize().onSizeChanged { measuredWidth = it.width }) {
                    val shape = currentEdges() ?: return@Canvas
                    val width = (shape.right - shape.left).coerceAtLeast(0f)
                    if (width > 0f) {
                        drawRoundRect(
                            color = colors.action,
                            topLeft = Offset(shape.left, 0f),
                            size = Size(width, size.height),
                            cornerRadius = CornerRadius(size.height / 2),
                        )
                    }
                }
                Row(
                    Modifier.fillMaxSize().selectableGroup(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LibraryPage.entries.forEach { item ->
                        val active = item == page
                        val interaction = remember(item) { MutableInteractionSource() }
                        val pressed by interaction.collectIsPressedAsState()
                        val focused by interaction.collectIsFocusedAsState()
                        val pressScale by animateFloatAsState(if (pressed) .91f else 1f,
                            spring(dampingRatio = .94f, stiffness = 720f), label = "Dock icon press")
                        val covered by remember(item, active, target, measuredWidth, animatedWidth) {
                            derivedStateOf {
                                val range = edgesByPage[item] ?: return@derivedStateOf active
                                val shape = currentEdges() ?: return@derivedStateOf active
                                val width = range.right - range.left
                                width > 0 && min(range.right, shape.right) - max(range.left, shape.left) >= .63f * width
                            }
                        }
                        // Keep foreground legible during long jumps, including intervals where
                        // the newly selected icon has not yet been reached by the red surface.
                        val foreground = when {
                            covered -> colors.onPrimary
                            active -> colors.accentContent
                            else -> colors.secondary
                        }
                        Row(
                            Modifier.weight(if (active) selectedWeight else 1f).fillMaxSize().clipToBounds()
                                .onGloballyPositioned { coordinates ->
                                    val x = coordinates.positionInParent().x
                                    val inset = min(innerInset, coordinates.size.width / 4f)
                                    val bounds = DockEdges(x + inset, x + coordinates.size.width - inset)
                                    if (edgesByPage[item] != bounds) edgesByPage[item] = bounds
                                }
                                // The parent's red Canvas is the only fill. The ambient rectangular
                                // indication became visible behind it while edges were moving.
                                .selectable(selected = active, interactionSource = interaction,
                                    indication = null, role = Role.Tab) {
                                    if (!active && enableHaptics) {
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    }
                                    onDestination(item)
                                }
                                .semantics { contentDescription = "${item.title} tab" }
                                .padding(horizontal = 3.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(32.dp).drawBehind {
                                if (focused && inputMode.inputMode == InputMode.Keyboard) {
                                    drawCircle(foreground, radius = size.minDimension / 2 - 1.dp.toPx(),
                                        style = Stroke(1.5.dp.toPx()))
                                }
                            }, contentAlignment = Alignment.Center) {
                                Icon(
                                    painter = painterResource(if (active) item.selected else item.icon),
                                    contentDescription = null,
                                    modifier = Modifier.size(if (largeText) 19.dp else 23.dp)
                                        .graphicsLayer { scaleX = pressScale; scaleY = pressScale },
                                    tint = foreground,
                                )
                            }
                            AnimatedVisibility(
                                visible = active && horizontal,
                                enter = expandHorizontally(tween(150, delayMillis = SignatureTiming.DockMillis / 3)) +
                                    fadeIn(tween(120, delayMillis = SignatureTiming.DockMillis / 3)),
                                exit = shrinkHorizontally(tween(80)) + fadeOut(tween(70)),
                            ) {
                                Text(item.title, modifier = Modifier.padding(start = 7.dp).clearAndSetSemantics {},
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = foreground, textAlign = TextAlign.Start,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}
