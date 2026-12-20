package io.github.devayesh.popcorn

import java.security.MessageDigest

internal object TmdbRefreshPolicy {
    const val FRESH_MS = 24L * 60 * 60 * 1000
    const val RETRY_MS = 5L * 60 * 1000
    const val MAX_DISK_ENTRIES = 80

    fun fresh(fetchedAt: Long, now: Long) = (now - fetchedAt) in 0 until FRESH_MS

    /** Legacy keys were filename-only; kept for interpreting old diagnostics, never read as v3. */
    fun identity(isTv: Boolean, title: TmdbQuery.Title, episode: TmdbQuery.Episode? = null): String {
        val kind = if (isTv) "tv" else "movie"
        val episodeKey = episode?.let { ":s${it.season}e${it.number}" }.orEmpty()
        return "v2:$kind:${title.year ?: ""}:${TmdbQuery.normalize(title.text)}$episodeKey"
    }

    fun aliasKey(kind: TmdbCatalog.Kind, localScope: String) = "v3:alias:en-US:${kind.prefix}:${digest(localScope)}"
    private const val HEX = "0123456789abcdef"
    fun digest(key: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        return buildString(bytes.size * 2) {
            for (byte in bytes) {
                val value = byte.toInt() and 0xFF
                append(HEX[value ushr 4])
                append(HEX[value and 0x0F])
            }
        }
    }

    fun retryDelay(header: String?, now: Long): Long {
        val seconds = header?.trim()?.toLongOrNull()?.coerceIn(0L, 3600L)
        if (seconds != null) return (seconds * 1000L).coerceAtLeast(1000)
        val date = runCatching {
            java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", java.util.Locale.US)
                .parse(header.orEmpty())?.time
        }.getOrNull()
        return date?.let { (it - now).coerceIn(1000, 3_600_000) } ?: RETRY_MS
    }
}
