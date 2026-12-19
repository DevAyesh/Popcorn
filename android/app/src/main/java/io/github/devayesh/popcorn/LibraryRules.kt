package io.github.devayesh.popcorn

import java.util.Locale

internal object LibraryRules {
    private val extensions = setOf("mp4", "m4v", "mkv", "mov", "webm", "ts", "m2ts", "avi", "wmv", "flv", "mpg", "mpeg", "3gp")

    fun isVideo(name: String, mime: String?) =
        mime?.startsWith("video/") == true ||
            name.substringAfterLast('.', "").lowercase(Locale.ROOT) in extensions

    fun isEpisode(name: String): Boolean = TmdbQuery.episodeOf(name) != null

    fun title(name: String): String {
        val stem = name.substringBeforeLast('.', name)
        return stem.replace(Regex("[._]+"), " ").trim().ifBlank { name }
    }
}
