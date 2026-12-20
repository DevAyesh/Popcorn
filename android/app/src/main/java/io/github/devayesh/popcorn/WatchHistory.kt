package io.github.devayesh.popcorn

import android.content.SharedPreferences

/** Reuses the original URI-keyed progress and watched values, including installed-user data. */
internal class WatchHistory(private val preferences: SharedPreferences) {
    fun isWatched(film: Film): Boolean = preferences.getBoolean("watched:${film.uri}", false)
    fun revision(film: Film): Long = preferences.getLong("watch:revision:${film.uri}", 0L)

    var gridEpisodes: Boolean
        get() = preferences.getBoolean("library:episodeGrid", false)
        set(value) { preferences.edit().putBoolean("library:episodeGrid", value).apply() }

    fun setWatched(films: List<Film>, value: Boolean) {
        val changes = films.distinctBy { it.uri }.filter { isWatched(it) != value || !value }
        if (changes.isEmpty()) return
        val edit = preferences.edit()
        for (film in changes) {
            edit.putLong("watch:revision:${film.uri}", revision(film) + 1L)
                .putBoolean("watched:${film.uri}", value)
                .putLong("resume:${film.uri}", 0L)
        }
        edit.apply()
    }

    private fun entry(id: String) = WatchHistoryPolicy.WatchedEntry(
        id, preferences.getBoolean("watched:$id", false), preferences.getLong("watch:revision:$id", 0L),
    )

    /** A series action changes only watched flags and revisions; resume positions are untouched. */
    fun setSeriesWatched(ids: Sequence<String>, value: Boolean): WatchHistoryPolicy.BulkUndo? {
        val token = WatchHistoryPolicy.bulkChange(ids.distinct().map(::entry).asIterable(), value) ?: return null
        val edit = preferences.edit()
        token.previous.forEach {
            edit.putBoolean("watched:${it.id}", value).putLong("watch:revision:${it.id}", it.revision + 1)
        }
        edit.apply()
        return token
    }

    fun undoSeriesWatched(token: WatchHistoryPolicy.BulkUndo) {
        val edit = preferences.edit()
        for (previous in token.previous) {
            val current = entry(previous.id)
            // A later explicit watch decision takes precedence over stale Undo.
            if (!WatchHistoryPolicy.stillOwnsChange(previous, current, token.requestedWatched)) continue
            edit.putBoolean("watched:${previous.id}", previous.watched)
                .putLong("watch:revision:${previous.id}", current.revision + 1)
        }
        edit.apply()
    }

    fun savePlayback(film: Film, position: Long, duration: Long, ended: Boolean, playbackRevision: Long) {
        val result = WatchHistoryPolicy.applyPlayback(
            isWatched(film), position, duration, ended, revision(film), playbackRevision,
        ) ?: return
        val edit = preferences.edit().putLong("resume:${film.uri}", result.resume)
            .putBoolean("watched:${film.uri}", result.watched)
        if (duration > 0L) edit.putLong("duration:${film.uri}", duration)
        edit.apply()
    }
}
