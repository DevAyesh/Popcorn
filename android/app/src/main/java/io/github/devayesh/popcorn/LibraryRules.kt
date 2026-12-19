package io.github.devayesh.popcorn

import java.util.Locale

internal object LibraryRules {
    private val extensions = setOf("mp4", "m4v", "mkv", "mov", "webm", "ts", "m2ts", "avi", "wmv", "flv", "mpg", "mpeg", "3gp")

    fun isVideo(name: String, mime: String?) =
        mime?.startsWith("video/") == true ||
            name.substringAfterLast('.', "").lowercase(Locale.ROOT) in extensions

    private val episodePattern = Regex("""(?i)(?:^|[. _-])(?:s\d{1,2}e\d{1,3}|\d{1,2}x\d{1,3})(?=$|[. _-])""")

    fun isEpisode(name: String) = episodePattern.containsMatchIn(name.substringBeforeLast('.', name))

    fun title(name: String): String {
        val stem = name.substringBeforeLast('.', name)
        return stem.replace(Regex("[._]+"), " ").trim().ifBlank { name }
    }
}
