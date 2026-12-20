package io.github.devayesh.popcorn

internal object TmdbCatalog {
    enum class Kind(val prefix: String) { Movie("movie"), Tv("tv") }

    data class Target(val kind: Kind, val season: Int? = null, val episode: Int? = null) {
        init {
            require(season == null || (kind == Kind.Tv && season >= 0))
            require(episode == null || (season != null && episode > 0))
        }
        fun path(id: Int): String {
            require(id > 0)
            return "${kind.prefix}/$id" +
                (season?.let { "/season/$it" } ?: "") +
                (episode?.let { "/episode/$it" } ?: "")
        }
        fun cacheKey(id: Int) = "v3:en-US:" + path(id).replace('/', ':')
        fun matches(id: Int, returnedId: Int, returnedSeason: Int, returnedEpisode: Int): Boolean =
            when {
                episode != null -> returnedId > 0 && returnedSeason == season && returnedEpisode == episode
                season != null -> returnedId > 0 && returnedSeason == season
                else -> returnedId == id
            }
    }

    data class Candidate(
        val id: Int, val title: String, val originalTitle: String, val year: Int?,
        val posterPath: String = "",
    )

    /** Never break a tie with popularity or the API's order. */
    fun exact(title: TmdbQuery.Title, results: List<Candidate>): List<Candidate> {
        val normalized = TmdbQuery.normalize(title.text)
        if (normalized.isEmpty()) return emptyList()
        return results.filter { candidate ->
            candidate.id > 0 &&
                (title.year == null || title.year == candidate.year) &&
                listOf(candidate.title, candidate.originalTitle).any { TmdbQuery.normalize(it) == normalized }
        }.distinctBy(Candidate::id)
    }

    fun searchPath(kind: Kind, title: TmdbQuery.Title, encode: (String) -> String): String {
        val yearField = if (kind == Kind.Tv) "first_air_date_year" else "year"
        val year = title.year?.let { "&$yearField=$it" }.orEmpty()
        return "search/${kind.prefix}?query=${encode(title.text)}&include_adult=false&language=en-US$year"
    }
}
