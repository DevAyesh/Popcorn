package io.github.devayesh.popcorn

/** Same completion threshold as the desktop library; manual decisions win over older sessions. */
internal object WatchHistoryPolicy {
    data class PlaybackUpdate(val resume: Long, val watched: Boolean)
    data class WatchedEntry(val id: String, val watched: Boolean, val revision: Long)
    data class BulkUndo(val requestedWatched: Boolean, val previous: List<WatchedEntry>)

    fun bulkChange(entries: Iterable<WatchedEntry>, watched: Boolean): BulkUndo? {
        val changes = entries.distinctBy(WatchedEntry::id).filter { it.watched != watched }
        return changes.takeIf(List<WatchedEntry>::isNotEmpty)?.let { BulkUndo(watched, it) }
    }

    fun stillOwnsChange(previous: WatchedEntry, current: WatchedEntry, requested: Boolean): Boolean =
        previous.id == current.id && previous.revision + 1 == current.revision && current.watched == requested

    fun watchedPercentage(watched: Int, total: Int): Int = when {
        total <= 0 || watched <= 0 -> 0
        watched >= total -> 100
        else -> ((watched.toLong() * 100 + total / 2) / total).toInt().coerceAtMost(99)
    }

    fun applyPlayback(
        previousWatched: Boolean,
        position: Long,
        duration: Long,
        ended: Boolean,
        currentRevision: Long,
        playbackRevision: Long,
    ): PlaybackUpdate? {
        if (currentRevision != playbackRevision) return null
        val safePosition = position.coerceAtLeast(0L)
        val completed = ended || (duration > 0 && safePosition >= duration.toDouble() * .90)
        return PlaybackUpdate(if (completed) 0L else safePosition, previousWatched || completed)
    }
}
