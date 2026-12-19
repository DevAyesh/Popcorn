package io.github.devayesh.popcorn

internal object TmdbRefreshPolicy {
    const val FRESH_MS = 24L * 60 * 60 * 1000
    const val RETRY_MS = 5L * 60 * 1000
    const val MAX_PENDING = 12
    const val MAX_DISK_ENTRIES = 80

    fun fresh(fetchedAt: Long, now: Long) = (now - fetchedAt) in 0 until FRESH_MS

    fun identity(isTv: Boolean, title: TmdbQuery.Title, episode: TmdbQuery.Episode? = null): String {
        val kind = if (isTv) "tv" else "movie"
        val episodeKey = episode?.let { ":s${it.season}e${it.number}" }.orEmpty()
        return "v2:$kind:${title.year ?: ""}:${TmdbQuery.normalize(title.text)}$episodeKey"
    }
}
