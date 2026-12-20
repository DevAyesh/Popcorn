package io.github.devayesh.popcorn

internal data class RecentTile<T>(
    val key: String, val series: Boolean, val representative: T, val members: List<T>,
)

/** Collapse complete local series before applying any viewport limit. Never group by display title. */
internal fun <T> recentShelf(
    files: List<T>, seriesKey: (T) -> String?, fileKey: (T) -> String,
    modified: (T) -> Long, limit: Int,
): List<RecentTile<T>> {
    require(limit >= 0)
    val order = compareByDescending<T>(modified).thenBy(fileKey)
    return files.groupBy { file -> seriesKey(file)?.let { "series:$it" } ?: "file:${fileKey(file)}" }
        .map { (key, entries) ->
            val members = entries.sortedWith(order)
            RecentTile(key, key.startsWith("series:"), members.first(), members)
        }
        .sortedWith(compareByDescending<RecentTile<T>> { modified(it.representative) }.thenBy { it.key })
        .take(limit)
}
