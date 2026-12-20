package io.github.devayesh.popcorn

import java.util.Locale

internal object LibraryRules {
    private val extensions = setOf("mp4", "m4v", "mkv", "mov", "webm", "ts", "m2ts", "avi", "wmv", "flv", "mpg", "mpeg", "3gp")
    private val separatorRuns = Regex("[._]+")
    data class EpisodeInfo(val seriesTitle: String, val season: Int, val number: Int, val episodeTitle: String?)
    data class Season<T>(val number: Int, val episodes: List<T>)
    data class Series<T>(val title: String, val seasons: List<Season<T>>)
    data class EpisodeGroups<T>(val series: List<Series<T>>, val ungrouped: List<T>)
    private data class IndexedEpisode<T>(val item: T, val info: EpisodeInfo)

    fun isVideo(name: String, mime: String?) =
        mime?.startsWith("video/") == true ||
            name.substringAfterLast('.', "").lowercase(Locale.ROOT) in extensions

    fun isEpisode(name: String): Boolean = MediaResolver.resolve(name).isEpisode

    fun title(name: String): String {
        // Only remove known media extensions, so dotted extensionless names are preserved.
        val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val stem = if (extension in extensions) name.substringBeforeLast('.') else name
        return stem.replace(separatorRuns, " ").trim().ifBlank { name }
    }

    /** Compatibility for standalone filenames; Film consumers use the scoped identity. */
    fun episodeInfo(name: String): EpisodeInfo? = MediaResolver.resolve(name).let { resolved ->
        resolved.episodeInfo?.let { info ->
            resolved.seriesYear?.let { info.copy(seriesTitle = "${info.seriesTitle} ($it)") } ?: info
        }
    }

    fun groupResolvedEpisodes(films: Iterable<Film>, checkpoint: () -> Unit = {}): EpisodeGroups<Film> {
        val groups = linkedMapOf<String, MutableList<Film>>()
        val ungrouped = mutableListOf<Film>()
        for (film in films) {
            checkpoint()
            val key = film.localGroupKey
            if (key == null) ungrouped += film else groups.getOrPut(key) { mutableListOf() }.add(film)
        }
        val series = groups.values.map { entries ->
            checkpoint()
            val seasons = entries.groupBy { requireNotNull(it.identity.season) }.toSortedMap().map { (number, episodes) ->
                Season(number, episodes.sortedWith { first, second ->
                    checkpoint()
                    localEpisodeOrder.compare(first, second)
                })
            }
            Series(entries.first().identity.seriesTitle ?: "Unidentified series", seasons)
        }.sortedBy { it.title.lowercase(Locale.ROOT) }
        return EpisodeGroups(series, ungrouped.toList())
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
