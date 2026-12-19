package io.github.devayesh.popcorn

import java.util.Locale

internal object LibraryRules {
    private val extensions = setOf("mp4", "m4v", "mkv", "mov", "webm", "ts", "m2ts", "avi", "wmv", "flv", "mpg", "mpeg", "3gp")
    private val episodeToken = Regex(
        """(?i)(?<![\p{L}\p{N}])(?:s(\d{1,2})e(\d{1,3})|(\d{1,2})x(\d{1,3}))(?![\p{L}\p{N}])"""
    )
    private val compactRange = Regex("""(?i)(?<![\p{L}\p{N}])s\d{1,2}(?:e\d{1,3}){2,}(?![\p{L}\p{N}])""")
    private val extraEpisode = Regex("""(?i)^\s*[-+&/]\s*(?:e\d{1,3}|\d{1,3})(?![\p{L}\p{N}])""")
    private val technicalTag = Regex("""(?i)\b(?:2160p|1080p|720p|480p|web[ -]?(?:dl|rip)|bluray|hdr10?|x26[45]|hevc|dvdrip)\b""")
    private val softSpace = Regex("""\s+""")

    data class EpisodeInfo(val seriesTitle: String, val season: Int, val number: Int, val episodeTitle: String?)
    data class Season<T>(val number: Int, val episodes: List<T>)
    data class Series<T>(val title: String, val seasons: List<Season<T>>)
    data class EpisodeGroups<T>(val series: List<Series<T>>, val ungrouped: List<T>)
    private data class IndexedEpisode<T>(val item: T, val info: EpisodeInfo)

    fun isVideo(name: String, mime: String?) =
        mime?.startsWith("video/") == true ||
            name.substringAfterLast('.', "").lowercase(Locale.ROOT) in extensions

    fun isEpisode(name: String): Boolean = title(name).let {
        episodeToken.containsMatchIn(it) || compactRange.containsMatchIn(it)
    }

    fun title(name: String): String {
        // Only remove known media extensions, so dotted extensionless names are preserved.
        val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val stem = if (extension in extensions) name.substringBeforeLast('.') else name
        return stem.replace(Regex("[._]+"), " ").trim().ifBlank { name }
    }

    fun episodeInfo(name: String): EpisodeInfo? {
        val text = title(name)
        val token = episodeToken.findAll(text).singleOrNull() ?: return null
        val suffix = text.substring(token.range.last + 1)
        // A multi-episode filename can still be browsed as a local file, but must not
        // inherit either episode's TMDB data or be assigned to an arbitrary episode.
        if (extraEpisode.containsMatchIn(suffix)) return null
        val season = (token.groups[1] ?: token.groups[3])?.value?.toIntOrNull() ?: return null
        val number = (token.groups[2] ?: token.groups[4])?.value?.toIntOrNull() ?: return null
        if (number < 1) return null
        val prefix = text.substring(0, token.range.first).trim(' ', '-', ':', '–', '—')
        val series = prefix.takeIf { it.any(Char::isLetter) } ?: return null
        val cut = technicalTag.find(suffix)?.range?.first ?: suffix.length
        val episode = suffix.substring(0, cut).trim(' ', '-', ':', '–', '—', '(', '[', ')', ']')
            .takeIf { it.any(Char::isLetter) }
        return EpisodeInfo(series.replace(softSpace, " "), season, number, episode)
    }

    /**
     * Groups recognizable names only. Keep years, punctuation and caller-provided
     * folder scopes distinct; never drop duplicate installments or ungrouped files.
     */
    fun <T> groupEpisodes(
        items: Iterable<T>,
        nameOf: (T) -> String,
        localScopeOf: (T) -> String = { "" }
    ): EpisodeGroups<T> {
        val groups = linkedMapOf<Pair<String, String>, MutableList<IndexedEpisode<T>>>()
        val ungrouped = mutableListOf<T>()
        for (item in items) {
            val info = episodeInfo(nameOf(item))
            if (info == null) ungrouped += item
            else {
                val key = localScopeOf(item) to info.seriesTitle.lowercase(Locale.ROOT)
                groups.getOrPut(key) { mutableListOf() }.add(IndexedEpisode(item, info))
            }
        }
        val series = groups.values.map { entries ->
            val seasons = entries.groupBy { it.info.season }.toSortedMap().map { (number, episodes) ->
                Season(number, episodes.sortedWith(
                    compareBy<IndexedEpisode<T>> { it.info.number }.thenBy { nameOf(it.item).lowercase(Locale.ROOT) }
                ).map { it.item })
            }
            Series(entries.first().info.seriesTitle, seasons)
        }.sortedBy { it.title.lowercase(Locale.ROOT) }
        return EpisodeGroups(series, ungrouped.toList())
    }
}
