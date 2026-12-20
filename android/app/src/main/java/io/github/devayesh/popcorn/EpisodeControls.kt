package io.github.devayesh.popcorn

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max

@Composable
internal fun EpisodeControls(
    season: Int?, expanded: Boolean, grid: Boolean, open: () -> Unit, onGrid: (Boolean) -> Unit,
) {
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, tween(220), label = "Season dropdown")
    val fontScale = LocalDensity.current.fontScale
    val dropdown: @Composable (Modifier) -> Unit = { modifier ->
        OutlinedButton(
            onClick = open,
            shape = RoundedCornerShape(16.dp),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            modifier = modifier.heightIn(min = 48.dp).semantics {
                contentDescription = "Select season"
                stateDescription = "${seasonTitle(season)}, ${if (expanded) "expanded" else "collapsed"}"
            },
        ) {
            Text(
                seasonTitle(season), fontWeight = FontWeight.SemiBold, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
            )
            Icon(
                painterResource(R.drawable.card_chevron), contentDescription = null,
                modifier = Modifier.padding(start = 8.dp).size(19.dp).graphicsLayer { rotationZ = 90f + rotation },
            )
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val selectorWidth = 96.dp
        val minimumDropdown = (120 * fontScale.coerceAtLeast(1f)).dp
        if (maxWidth < minimumDropdown + selectorWidth + 12.dp) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                dropdown(Modifier.align(Alignment.Start))
                EpisodeLayoutSelector(grid, onGrid, Modifier.align(Alignment.End))
            }
        } else {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                dropdown(Modifier.weight(1f, fill = false).padding(end = 12.dp))
                EpisodeLayoutSelector(grid, onGrid)
            }
        }
    }
}

@Composable
private fun EpisodeLayoutSelector(grid: Boolean, onGrid: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val position by animateDpAsState(if (grid) 54.dp else 6.dp, tween(220), label = "Episode layout indicator")
    Surface(modifier = modifier, shape = RoundedCornerShape(16.dp), color = colors.surfaceVariant) {
        Box {
            Box(
                Modifier.offset(x = position, y = 6.dp).size(36.dp)
                    .background(colors.surface, RoundedCornerShape(12.dp)),
            )
            Row(Modifier.selectableGroup()) {
                LayoutOption(false, !grid) { onGrid(false) }
                LayoutOption(true, grid) { onGrid(true) }
            }
        }
    }
}

@Composable
private fun LayoutOption(grid: Boolean, selected: Boolean, onChoose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tint by animateColorAsState(
        if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
        animationSpec = tween(220), label = "Episode layout tint",
    )
    Box(
        Modifier.size(48.dp).clip(RoundedCornerShape(16.dp))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onChoose)
            .semantics { contentDescription = if (grid) "Grid view" else "List view" },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(20.dp)) {
                val stroke = 1.6.dp.toPx()
                if (grid) {
                    val width = size.width
                    val box = width * .29f
                    for (row in 0..1) for (column in 0..1) {
                        drawRoundRect(
                            color = tint,
                            topLeft = Offset(width * (.13f + .45f * column), width * (.13f + .45f * row)),
                            size = Size(box, box), cornerRadius = androidx.compose.ui.geometry.CornerRadius(stroke),
                            style = Stroke(stroke),
                        )
                    }
                } else {
                    for (i in 0..2) {
                        val y = size.height * (.25f + .25f * i)
                        drawCircle(tint, radius = stroke * .66f, center = Offset(size.width * .16f, y))
                        drawLine(tint, Offset(size.width * .32f, y), Offset(size.width * .87f, y), stroke, StrokeCap.Round)
                    }
                }
            }
        }
    }
}

@Composable
internal fun EpisodeSeasonSummary(total: Int, watched: Int, onManage: () -> Unit) {
    val summary: @Composable () -> Unit = {
        Text(
            "$total ${if (total == 1) "episode" else "episodes"} · $watched watched",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    val action: @Composable () -> Unit = {
        if (total > 0) {
            FilledTonalButton(
                onClick = onManage,
                modifier = Modifier.heightIn(min = 48.dp),
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            ) { Text("Manage season") }
        }
    }
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < (258 * fontScale.coerceAtLeast(1f)).dp) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                summary()
                Box(Modifier.align(Alignment.End)) { action() }
            }
        } else {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f, fill = false).padding(end = 12.dp)) { summary() }
                action()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SeasonsSheet(
    seasons: List<Map.Entry<Int?, List<Film>>>,
    active: Int?,
    watched: (Film) -> Boolean,
    onSelect: (Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheet,
        containerColor = colors.surface,
    ) {
        Text(
            "Select season",
            Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
        )
        LazyColumn(
            Modifier.fillMaxWidth().selectableGroup(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp),
        ) {
            items(seasons, key = { it.key ?: "unknown" }) { (season, episodes) ->
                val selected = active == season
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(14.dp))
                        .background(if (selected) colors.surfaceVariant else Color.Transparent)
                        .selectable(selected, role = Role.RadioButton) {
                            scope.launch {
                                sheet.hide()
                                onSelect(season)
                            }
                        }
                        .semantics { contentDescription = seasonTitle(season) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(seasonTitle(season), style = MaterialTheme.typography.titleMedium)
                        val total = episodes.size
                        Text(
                            "$total local ${if (total == 1) "episode" else "episodes"} · ${episodes.count(watched)} watched",
                            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (selected) Icon(painterResource(R.drawable.cinema_player_check), contentDescription = null,
                        tint = colors.inversePrimary, modifier = Modifier.size(22.dp))
                }
            }
        }
    }
}

/** A 48dp hit area, no extra ring/ripple/background; only the 24dp mark is ever drawn. */
@Composable
internal fun WatchedCheck(
    watched: Boolean,
    title: String,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    overArtwork: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val phase by animateFloatAsState(if (watched) 1f else 0f, tween(360, easing = LinearEasing), label = "Watched mark")
    val pressScale by animateFloatAsState(if (pressed) .85f else 1f, tween(80), label = "Watched press")
    val markScale = 1f - .15f * max(0f, 1f - abs(phase - .22f) / .22f)
    val red = colors.inversePrimary
    val ring = if (overArtwork) Color.White else colors.onSurfaceVariant
    val action = if (watched) "Mark $title unwatched" else "Mark $title watched"
    Box(
        modifier.size(48.dp)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClickLabel = action, onClick = onToggle)
            .semantics {
                contentDescription = action
                stateDescription = if (watched) "Watched" else "Unwatched"
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(24.dp).graphicsLayer {
            scaleX = markScale * pressScale
            scaleY = markScale * pressScale
        }) {
            val fill = ((phase - .17f) / .33f).coerceIn(0f, 1f)
            val radius = size.minDimension * .45f
            if (overArtwork && fill < 1f) drawCircle(Color.Black.copy(alpha = .48f * (1f - fill)), radius)
            if (fill < 1f) drawCircle(ring.copy(alpha = 1f - fill), radius, style = Stroke(1.6.dp.toPx()))
            if (fill > 0f) drawCircle(red.copy(alpha = fill), radius)
            val tick = ((phase - .50f) / .33f).coerceIn(0f, 1f)
            if (tick > 0f) {
                val points = listOf(Offset(.28f, .50f), Offset(.43f, .64f), Offset(.71f, .36f))
                    .map { Offset(it.x * size.width, it.y * size.height) }
                fun segment(start: Offset, end: Offset, t: Float) {
                    if (t > 0f) drawLine(Color.White, start, start + (end - start) * t, 2.dp.toPx(), StrokeCap.Round)
                }
                segment(points[0], points[1], (tick / .36f).coerceAtMost(1f))
                segment(points[1], points[2], ((tick - .36f) / .64f).coerceIn(0f, 1f))
            }
        }
    }
}

@Composable
internal fun BulkWatchedDialog(
    title: String,
    episodes: List<Film>,
    onDismiss: () -> Unit,
    onApply: (Boolean) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("$title watched status") },
        text = {
            val count = episodes.distinctBy { it.uri }.size
            Text("This changes only $count local ${if (count == 1) "episode" else "episodes"} in $title. Existing positions for changed files are reset.")
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = { onApply(true) }) { Text("Mark all watched") }
                TextButton(onClick = { onApply(false) }) { Text("Mark all unwatched") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
