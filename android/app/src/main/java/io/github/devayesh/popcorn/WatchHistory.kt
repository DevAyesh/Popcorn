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
