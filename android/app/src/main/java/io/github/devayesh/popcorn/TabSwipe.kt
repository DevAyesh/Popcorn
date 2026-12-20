package io.github.devayesh.popcorn

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.abs

internal fun adjacentTabAfterSwipe(
    index: Int,
    tabCount: Int,
    dx: Float,
    dy: Float,
    minDistance: Float,
): Int? {
    if (index !in 0 until tabCount || abs(dx) < minDistance || abs(dx) <= abs(dy) * 1.35f) return null
    val adjacent = index + if (dx < 0f) 1 else -1
    return adjacent.takeIf { it in 0 until tabCount }
}

/** The browse surface yields to child scrolling and Android's edge Back gesture. */
internal fun Modifier.swipeLibraryTabs(
    enabled: Boolean,
    page: LibraryPage,
    onPage: (LibraryPage) -> Unit,
): Modifier = if (!enabled) this else pointerInput(page, onPage) {
    val edge = 28.dp.toPx()
    val trigger = maxOf(72.dp.toPx(), size.width * .12f)
    val claim = maxOf(24.dp.toPx(), viewConfiguration.touchSlop * 2f)
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
        if (down.position.x <= edge || down.position.x >= size.width - edge) return@awaitEachGesture
        var claimed = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            if (event.changes.any { it.id != down.id && it.pressed }) return@awaitEachGesture
            val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
            val delta = change.position - down.position
            if (!change.pressed) {
                if (claimed && !change.isConsumed) {
                    adjacentTabAfterSwipe(page.ordinal, LibraryPage.entries.size, delta.x, delta.y, trigger)
                        ?.let { onPage(LibraryPage.entries[it]) }
                }
                return@awaitEachGesture
            }
            // Main pass lets horizontal carousels, vertical lists and text fields claim first.
            if (!claimed && change.isConsumed) return@awaitEachGesture
            if (!claimed && abs(delta.y) >= claim && abs(delta.y) >= abs(delta.x)) return@awaitEachGesture
            if (!claimed) {
                claimed = adjacentTabAfterSwipe(page.ordinal, LibraryPage.entries.size, delta.x, delta.y, claim) != null
            }
            if (claimed) change.consume()
        }
    }
}
