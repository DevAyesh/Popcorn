package io.github.devayesh.popcorn

/** Same completion threshold as the desktop library; manual decisions win over older sessions. */
internal object WatchHistoryPolicy {
    data class PlaybackUpdate(val resume: Long, val watched: Boolean)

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
