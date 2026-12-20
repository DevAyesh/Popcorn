package io.github.devayesh.popcorn

internal fun seasonSortKey(season: Int?): Int = season ?: Int.MAX_VALUE

internal fun seasonTitle(number: Int?): String = when (number) {
    null -> "Other episodes"
    0 -> "Specials"
    else -> "Season $number"
}

internal fun episodeGridColumns(widthDp: Float, fontScale: Float): Int {
    val episodeMinWidth = 145f * (fontScale * .8f).coerceAtLeast(1f)
    val contentWidth = (widthDp - 40f).coerceAtLeast(0f)
    return ((contentWidth + 10f) / (episodeMinWidth + 10f)).toInt().coerceIn(1, 4)
}

internal fun episodeAnchorRow(visibleRow: Int, oldColumns: Int, newColumns: Int): Int =
    visibleRow * oldColumns / newColumns
