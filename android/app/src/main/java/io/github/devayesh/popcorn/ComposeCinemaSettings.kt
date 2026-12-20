package io.github.devayesh.popcorn

import android.content.Intent
import android.graphics.PointF
import android.net.Uri
import android.os.SystemClock
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun ComposeCinemaSettings(
    appearance: String, folder: String?, message: String, movieCount: Int, episodeCount: Int,
    savedKey: String?, tmdb: TmdbClient, onAppearance: (String, PointF?) -> Unit, onChoose: () -> Unit,
    onRefresh: () -> Unit, playbackPreferences: PlaybackPreferences? = null, onKey: (String?) -> Unit
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scheme = MaterialTheme.typography
    var draft by remember { mutableStateOf("") } // Sensitive typed data must not enter saved instance state.
    var keyFocused by remember { mutableStateOf(false) }
    var status by remember(savedKey) { mutableStateOf(if (savedKey == null) "No key is saved." else "A key is saved on this device.") }
    var pending by remember { mutableStateOf(false) }
    var rejected by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf(true) }
    DisposableEffect(Unit) { onDispose { active = false } }
    fun test(save: Boolean) {
        val key = TmdbQuery.key(draft) ?: savedKey.takeIf { draft.isBlank() && !save }
        if (key.isNullOrBlank()) {
            rejected = true
            status = "Enter a valid TMDB API key or read access token."
            return
        }
        pending = true
        rejected = false
        status = "Testing connection…"
        tmdb.test(key) { result ->
            if (active) {
                pending = false
                rejected = result.value != true
                status = result.note ?: "TMDB did not respond."
                if (save && result.value == true) {
                    onKey(key)
                    draft = ""
                }
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)) {
        item("title") { Text("Settings", Modifier.semantics { heading() }, style = scheme.headlineMedium) }
        item("appearance") {
            Column {
                SettingsHeading("Appearance") {
                    AppearanceMotionIcon(dark = LocalCinemaColors.current == CinemaComposeTokens.dark)
                }
                Column(Modifier.selectableGroup()) {
                    listOf("system" to "Follow system", "light" to "Light", "dark" to "Dark").forEach { (key, label) ->
                        val selected = (appearance.takeIf { it in setOf("system", "light", "dark") } ?: "system") == key
                        val anchor = remember(key) { ThemeControlAnchor() }
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .onGloballyPositioned {
                                anchor.topLeft = it.positionInWindow()
                                anchor.size = it.size
                            }
                            .pointerInput(anchor) {
                                // Observe only; selectable remains the only gesture and semantics owner.
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                    anchor.touch = null
                                    do {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed && change.previousPressed &&
                                            change.position.x in 0f..size.width.toFloat() &&
                                            change.position.y in 0f..size.height.toFloat()) {
                                            anchor.touch = change.position
                                            anchor.touchTime = change.uptimeMillis
                                        }
                                    } while (change.pressed)
                                }
                            }
                            .selectable(selected, role = Role.RadioButton) {
                                // No snapshot when a key is being entered, even though it is masked.
                                onAppearance(key, if (keyFocused || draft.isNotEmpty()) null else anchor.consume())
                            },
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = selected, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(label, style = scheme.bodyLarge)
                        }
                    }
                }
            }
        }
        item("library") {
            Column {
                SettingsHeading("Media library")
                Text(folder ?: "No folder selected", Modifier.padding(top = 7.dp), style = scheme.titleMedium)
                Text(if (movieCount + episodeCount > 0) "$movieCount movies · $episodeCount episodes" else message.ifBlank { "Choose a folder to start browsing." },
                    Modifier.padding(top = 3.dp), color = colors.onSurfaceVariant, style = scheme.bodyMedium)
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = onChoose, modifier = Modifier.heightIn(min = 48.dp)) { Text("Change folder") }
                    OutlinedButton(onClick = onRefresh, modifier = Modifier.heightIn(min = 48.dp)) { Text("Refresh library") }
                }
            }
        }
        item("playback") {
            Column {
                SettingsHeading("Playback")
                if (playbackPreferences != null) CinemaPlaybackPreferences(playbackPreferences)
                Text("Use Playback options while watching to adjust subtitles, audio, speed, screen fit and volume.",
                    Modifier.padding(top = 7.dp), style = scheme.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
        item("metadata") {
            Column {
                SettingsHeading("TMDB")
                Text("Optional artwork and ratings. The lookup uses titles and episode numbers, never your video files.",
                    Modifier.padding(top = 7.dp, bottom = 8.dp), style = scheme.bodyMedium, color = colors.onSurfaceVariant)
                OutlinedTextField(value = draft, onValueChange = { draft = it.take(4096) }, modifier = Modifier.fillMaxWidth().onFocusChanged { keyFocused = it.isFocused },
                    label = { Text("API key or read access token") }, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), singleLine = true, enabled = !pending,
                    isError = rejected && draft.isNotEmpty())
                Text(status, Modifier.padding(top = 7.dp), style = scheme.bodySmall,
                    color = if (rejected) colors.error else colors.onSurfaceVariant)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    FilledTonalButton(onClick = { test(false) }, enabled = !pending, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Test key") }
                    Button(onClick = { test(true) }, enabled = !pending, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Save key") }
                    TextButton(onClick = { draft = ""; onKey(null); rejected = false; status = "Key removed." },
                        enabled = !pending && savedKey != null, modifier = Modifier.heightIn(min = 48.dp)) { Text("Remove") }
                }
                Text("This product uses the TMDB API but is not endorsed or certified by TMDB.",
                    Modifier.padding(top = 7.dp), style = scheme.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        item("about") {
            Column {
                SettingsHeading("About")
                val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
                Text("Popcorn $version · GPL-3.0", Modifier.padding(top = 7.dp), style = scheme.bodyMedium)
                TextButton(onClick = { runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/DevAyesh/Popcorn")))
                } }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(painterResource(R.drawable.cinema_info), null, Modifier.size(18.dp))
                    Spacer(Modifier.width(7.dp))
                    Text("Source code")
                }
            }
        }
    }
}

@Composable
private fun SettingsHeading(name: String, trailing: (@Composable () -> Unit)? = null) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        trailing?.invoke()
    }
}

private class ThemeControlAnchor {
    var topLeft = Offset.Unspecified
    var size = IntSize.Zero
    var touch: Offset? = null
    var touchTime = 0L

    fun consume(): PointF? {
        if (!topLeft.isSpecified || !topLeft.x.isFinite() || !topLeft.y.isFinite() ||
            size.width == 0 || size.height == 0) return null
        val tap = touch?.takeIf { SystemClock.uptimeMillis() - touchTime in 0L..600L }
        touch = null
        val p = topLeft + (tap ?: Offset(size.width / 2f, size.height / 2f))
        return PointF(p.x, p.y)
    }
}

/** Decorative custom symbol. Compose's duration scale also disables this transition. */
@Composable
private fun AppearanceMotionIcon(dark: Boolean) {
    val progress by animateFloatAsState(
        if (dark) 1f else 0f,
        animationSpec = tween(durationMillis = SignatureTiming.ThemeIconMillis, easing = FastOutSlowInEasing),
        label = "sun-to-moon",
    )
    val cinema = LocalCinemaColors.current
    val disk = remember { Path() }
    val mask = remember { Path() }
    Canvas(Modifier.size(30.dp)) {
        val center = this.center
        val unit = size.minDimension
        val r = unit * (.23f + .11f * progress)
        val color = lerp(cinema.warning, cinema.text, progress)
        val rays = (1f - progress * 1.35f).coerceIn(0f, 1f)
        if (rays > 0f) {
            repeat(8) { index ->
                val angle = index * PI / 4 + progress * PI / 3
                val axis = Offset(cos(angle).toFloat(), sin(angle).toFloat())
                drawLine(
                    color.copy(alpha = rays),
                    start = center + axis * (unit * .326f),
                    end = center + axis * (unit * .454f),
                    strokeWidth = unit * .058f,
                    cap = StrokeCap.Round,
                )
            }
        }
        disk.reset()
        disk.addOval(Rect(center - Offset(r, r), center + Offset(r, r)))
        val overlap = (2.2f - 1.8f * progress) * r
        val cutter = center + Offset(overlap, -overlap)
        val cutRadius = r * .98f
        mask.reset()
        mask.addOval(Rect(cutter - Offset(cutRadius, cutRadius), cutter + Offset(cutRadius, cutRadius)))
        drawPath(disk - mask, color)
    }
}
