package io.github.devayesh.popcorn

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class CinemaSort(val caption: String) {
    TITLE_ASC("Title A–Z"),
    TITLE_DESC("Title Z–A"),
    MODIFIED("Recently modified"),
}

internal class BrowseTile(
    val film: Film,
    val series: String? = null,
    val episodes: List<Film> = emptyList(),
) {
    val title = series ?: film.title
    val key = if (series == null) "media:${film.uri}" else "series:${film.localGroupKey ?: film.uri}"
    val normalizedTitle = title.lowercase(Locale.ROOT)
    val modified = if (series == null) film.modified else episodes.maxOfOrNull(Film::modified) ?: 0L
}

internal class LibrarySearchQuery(raw: String) {
    val term = raw.trim()
    val tokens = if (term.isEmpty()) emptyList()
        else term.lowercase(Locale.ROOT).split(separators).filter(String::isNotEmpty)

    val season = seasonQuery.find(term)?.groupValues?.get(1)?.toIntOrNull()
    val episode = episodeQuery.find(term)?.groupValues?.get(1)?.toIntOrNull()

    private companion object {
        val seasonQuery = Regex("""(?i)\bseason[\s._-]+(\d{1,2})\b""")
        val episodeQuery = Regex("""(?i)\bepisode[\s._-]+(\d{1,3})\b""")
        val separators = Regex("""[\s._-]+""")
    }
}

/** Build the potentially expensive text once per library revision, not per row per keystroke. */
internal class LibrarySearchText(name: String, id: MediaIdentity) {
    private val episodeIdentity = id.takeIf { it.isEpisode }
    private val labels = listOfNotNull(
        name, id.displayTitle, id.seriesTitle, id.episodeTitle,
        id.season?.let { "Season $it" }, id.episodeNumber?.let { "Episode $it" },
        if (id.season != null && id.episodeNumber != null) {
            val (season, number) = id.season to id.episodeNumber
            "S${season.toString().padStart(2, '0')}E${number.toString().padStart(2, '0')} S${season}E$number ${season}x$number"
        } else null,
    )
    private val normalized = labels.joinToString(" ").lowercase(Locale.ROOT)

    fun matches(query: LibrarySearchQuery): Boolean {
        if (query.term.isEmpty()) return true
        // Natural season/episode numbers must refer to their own fields, not
        // to a coincidental number in a filename or compact alias.
        if (episodeIdentity != null && (
                query.season?.let { it != episodeIdentity.season } == true ||
                    query.episode?.let { it != episodeIdentity.episodeNumber } == true
                )) return false
        // Keep whole-label Unicode case-insensitive matching, including punctuation.
        if (labels.any { it.contains(query.term, ignoreCase = true) }) return true
        return query.tokens.isNotEmpty() && query.tokens.all { it in normalized }
    }
}

internal class LibraryBrowseIndex private constructor(
    private val movies: List<Entry>,
    private val episodes: List<Entry>,
    private val unmatchedEpisodes: List<Entry>,
    private val series: List<SeriesEntry>,
) {
    private class Entry(val tile: BrowseTile, val search: LibrarySearchText)
    private class SeriesEntry(val tile: BrowseTile) {
        private val titleWithYear = tile.film.identity.seriesYear?.let { "${tile.title} $it" }

        fun matches(term: String): Boolean = tile.title.contains(term, ignoreCase = true) ||
            titleWithYear?.contains(term, ignoreCase = true) == true
    }

    // Fixed cardinality: two browse tabs × three sort orders. Search results
    // are intentionally not memoized; the lookup is keyed to the active query.
    private val browseCache = ConcurrentHashMap<Pair<Boolean, CinemaSort>, List<Pair<String, List<BrowseTile>>>>()

    fun cachedBrowseSections(movieOnly: Boolean, sort: CinemaSort): List<Pair<String, List<BrowseTile>>>? =
        browseCache[movieOnly to sort]

    suspend fun sections(
        movieOnly: Boolean?,
        rawQuery: String,
        sort: CinemaSort,
    ): List<Pair<String, List<BrowseTile>>> {
        if (movieOnly == null && rawQuery.isBlank()) return emptyList()
        val cacheKey = if (rawQuery.isBlank()) movieOnly?.let { it to sort } else null
        cacheKey?.let { browseCache[it] }?.let { return it }
        val scope = currentCoroutineContext()
        val query = LibrarySearchQuery(rawQuery)
        val comparator = when (sort) {
            CinemaSort.TITLE_ASC -> compareBy(BrowseTile::normalizedTitle)
            CinemaSort.TITLE_DESC -> compareByDescending(BrowseTile::normalizedTitle)
            CinemaSort.MODIFIED -> compareByDescending(BrowseTile::modified).thenBy(BrowseTile::normalizedTitle)
        }
        fun matchEntries(entries: List<Entry>): List<BrowseTile> = buildList {
            for (entry in entries) {
                scope.ensureActive()
                if (entry.search.matches(query)) add(entry.tile)
            }
        }
        fun matchSeries(): List<BrowseTile> = buildList {
            for (entry in series) {
                scope.ensureActive()
                if (entry.matches(query.term)) add(entry.tile)
            }
        }
        fun List<BrowseTile>.cancellableSort() = sortedWith { first, second ->
            scope.ensureActive()
            comparator.compare(first, second)
        }
        val result = when (movieOnly) {
            true -> listOf("" to matchEntries(movies).cancellableSort())
            false -> listOf("" to matchSeries().cancellableSort(), "Ungrouped episodes" to matchEntries(unmatchedEpisodes).cancellableSort())
            null -> listOf(
                "Movies" to matchEntries(movies).cancellableSort(),
                "Series" to matchSeries().cancellableSort(),
                "Episodes" to matchEntries(episodes).cancellableSort(),
            )
        }.filter { it.second.isNotEmpty() }
        scope.ensureActive()
        if (cacheKey != null) browseCache.putIfAbsent(cacheKey, result)
        return result
    }

    companion object {
        val Empty = LibraryBrowseIndex(emptyList(), emptyList(), emptyList(), emptyList())

        suspend fun build(films: List<Film>): LibraryBrowseIndex {
            val scope = currentCoroutineContext()
            val movies = ArrayList<Entry>()
            val episodes = ArrayList<Entry>()
            val episodeFilms = ArrayList<Film>()
            val unmatched = ArrayList<Entry>()
            for (film in films) {
                scope.ensureActive()
                val entry = Entry(BrowseTile(film), LibrarySearchText(film.name, film.identity))
                if (film.episode) {
                    episodes.add(entry)
                    episodeFilms.add(film)
                    if (film.localGroupKey == null) unmatched.add(entry)
                } else movies.add(entry)
            }
            val grouped = LibraryRules.groupResolvedEpisodes(episodeFilms, scope::ensureActive)
            val series = grouped.series.mapNotNull {
                scope.ensureActive()
                val members = it.seasons.flatMap { season -> season.episodes }
                members.firstOrNull()?.let { first -> SeriesEntry(BrowseTile(first, it.title, members)) }
            }
            return LibraryBrowseIndex(movies, episodes, unmatched, series)
        }
    }
}
