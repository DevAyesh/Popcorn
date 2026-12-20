package io.github.devayesh.popcorn

import android.content.SharedPreferences
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlin.math.hypot
import org.json.JSONArray

/** History contains only submitted or selected local queries; never persist search-as-you-type. */
internal class CinemaSearchHistory(private val preferences: SharedPreferences) {
    fun read(): List<String> = runCatching {
        val array = JSONArray(preferences.getString(KEY, "[]"))
        (0 until minOf(array.length(), LIMIT)).mapNotNull { index ->
            array.optString(index).trim().take(MAX_LENGTH).takeIf(String::isNotEmpty)
        }
    }.getOrDefault(emptyList())

    fun remember(query: String): List<String> {
        val text = query.trim().take(MAX_LENGTH)
        if (text.isBlank()) return read()
        val recent = (listOf(text) + read().filterNot { it.equals(text, ignoreCase = true) }).take(LIMIT)
        preferences.edit().putString(KEY, JSONArray(recent).toString()).apply()
        return recent
    }

    fun clear() = preferences.edit().remove(KEY).apply()

    private companion object {
        const val KEY = "submitted"
        const val LIMIT = 6
        const val MAX_LENGTH = 160
    }
}

internal fun cinemaLensRadius(origin: Offset, width: Float, height: Float): Float {
    val farX = maxOf(origin.x, width - origin.x)
    val farY = maxOf(origin.y, height - origin.y)
    return hypot(farX, farY)
}

/** One dedicated search surface clips into view above the still-mounted originating route. */
@Composable
internal fun CinemaLensSearch(
    open: Boolean,
    requestIme: Boolean,
    origin: Offset?,
    query: String,
    recent: List<String>,
    onQuery: (String) -> Unit,
    onSubmit: () -> Unit,
    onClearHistory: () -> Unit,
    onClose: () -> Unit,
    onImeRequested: () -> Unit,
    onClosed: () -> Unit,
    modifier: Modifier = Modifier,
    results: @Composable () -> Unit,
) {
    val fraction = remember { Animatable(if (open && !requestIme) 1f else 0f) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val currentOnImeRequested by rememberUpdatedState(onImeRequested)
    val currentOnClosed by rememberUpdatedState(onClosed)
    var overlayRoot by remember { mutableStateOf(Offset.Zero) }
    val colors = MaterialTheme.colorScheme
    LaunchedEffect(open) {
        if (open) {
            fraction.animateTo(1f, tween(SignatureTiming.LensOpenMillis, easing = FastOutSlowInEasing))
            if (requestIme) {
                focus.requestFocus()
                keyboard?.show()
                currentOnImeRequested()
            }
        } else if (fraction.value > 0f) {
            keyboard?.hide()
            focusManager.clearFocus()
            fraction.animateTo(0f, tween(SignatureTiming.LensCloseMillis, easing = FastOutSlowInEasing))
            currentOnClosed()
        }
    }
    if (!open && fraction.value <= 0f) return
    Box(modifier.fillMaxSize().onGloballyPositioned { overlayRoot = it.positionInRoot() }
        .drawWithCache {
            val mask = Path()
            onDrawWithContent {
                val progress = fraction.value
                if (progress >= 1f) drawContent()
                else if (progress > 0f) {
                    val anchor = origin?.minus(overlayRoot) ?: Offset(size.width - 28.dp.toPx(), 28.dp.toPx())
                    val center = Offset(anchor.x.coerceIn(0f, size.width), anchor.y.coerceIn(0f, size.height))
                    val radius = (cinemaLensRadius(center, size.width, size.height) + 1f) * progress
                    mask.reset()
                    mask.addOval(Rect(center, radius))
                    clipPath(mask) { this@onDrawWithContent.drawContent() }
                }
            }
        }.background(colors.background)
        // Claim the search surface for hit testing, even where it has no
        // buttons. Leave child gestures unconsumed and never tap through to the dock.
        .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
        .imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxSize().graphicsLayer {
            val settle = ((fraction.value - .45f) / .55f).coerceIn(0f, 1f)
            translationY = 8.dp.toPx() * (1f - settle)
            alpha = settle
        }) {
            Row(
                Modifier.fillMaxWidth().padding(start = 4.dp, end = 18.dp, top = 4.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) {
                    Icon(painterResource(R.drawable.cinema_back), contentDescription = "Back")
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = onQuery,
                    modifier = Modifier.weight(1f).focusRequester(focus),
                    placeholder = { Text("Search your library") },
                    leadingIcon = {
                        Icon(painterResource(R.drawable.cinema_search), null, Modifier.size(20.dp))
                    },
                    trailingIcon = if (query.isBlank()) null else {
                        { IconButton(onClick = { onQuery("") }) {
                            Icon(painterResource(R.drawable.cinema_close), "Clear search")
                        } }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSubmit(); keyboard?.hide() }),
                )
            }
            if (query.isBlank() && recent.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Recent searches", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = onClearHistory) { Text("Clear search history") }
                }
                // Bound the history block so results remain reachable on narrow landscape windows.
                val history = androidx.compose.foundation.rememberScrollState()
                Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp)
                    .verticalScroll(history)) {
                    recent.forEach { item ->
                        TextButton(onClick = { onQuery(item); keyboard?.hide() }, modifier = Modifier.fillMaxWidth()) {
                            Text(item, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            } else {
                Box(Modifier.fillMaxWidth().weight(1f)) { results() }
            }
        }
    }
}

