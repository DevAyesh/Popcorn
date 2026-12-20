package io.github.devayesh.popcorn

import java.util.Locale

internal object TmdbQuery {
    private val apiKey = Regex("[a-fA-F0-9]{32}")
    private val bearer = Regex("eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")
    private val noise = Regex("(?i)\\b(?:2160p|1080p|720p|480p|WEB[ ._-]?DL|WEBRip|BluRay|HDR10|x26[45]|HEVC)\\b")
    private val yearPattern = Regex("(?<!\\d)(?:19|20)\\d{2}(?!\\d)")
    private val imdb = Regex("tt[0-9]{7,12}")

    data class Episode(val season: Int, val number: Int)

    fun episodeFromFilm(film: Film): Episode? {
        val season = film.identity.season ?: return null
        val episode = film.identity.episodeNumber ?: return null
        return Episode(season, episode)
    }

    fun fromFilm(film: Film): Title = if (film.episode) {
        Title(film.identity.seriesTitle.orEmpty().take(180), film.identity.seriesYear)
    } else movieTitle(film.name)

    /** Keep normal title numbers (e.g. Wonder Woman 1984). A bracketed year or
     * a release-style separator is stronger evidence than an ordinary space. */
    internal fun movieTitle(name: String): Title {
        val candidate = title(name, tv = false)
        val year = candidate.year ?: return candidate
        val display = LibraryRules.title(name)
        val stem = display.substring(0, noise.find(display)?.range?.first ?: display.length).trim()
        val number = Regex("""(?<!\d)$year(?!\d)""").findAll(stem).lastOrNull() ?: return candidate
        val marker = stem.getOrNull(number.range.first - 1)
        val suffix = stem.substring(number.range.last + 1)
        val inBrackets = marker == '(' && suffix.startsWith(")") || marker == '[' && suffix.startsWith("]")
        val releaseSeparator = Regex("""[._]$year(?=[._ -])|\s-\s$year(?=[.\s])""")
        return if (inBrackets || releaseSeparator.containsMatchIn(name)) candidate
        else Title(stem.take(180), null)
    }

    fun episodeOf(name: String): Episode? =
        LibraryRules.episodeInfo(name)?.let { Episode(it.season, it.number) }

    fun imdbId(value: String) = value.takeIf(imdb::matches)
    fun rating(value: Double, votes: Int) = value.takeIf { votes > 0 && it in 0.0..10.0 }
    fun scoreLabel(value: Double) = String.format(Locale.getDefault(), "TMDB %.1f", value)

    fun key(raw: String) = raw.trim().removePrefix("Bearer ").trim().takeIf {
        it.length <= 4096 && (apiKey.matches(it) || bearer.matches(it))
    }
    fun isBearer(key: String) = bearer.matches(key)

    data class Title(val text: String, val year: Int?)
    fun title(name: String, tv: Boolean): Title {
        val display = LibraryRules.title(name)
        val stem = if (tv) LibraryRules.episodeInfo(name)?.seriesTitle.orEmpty() else display
        val withoutNoise = stem.substring(0, noise.find(stem)?.range?.first ?: stem.length).trim()
        val year = yearPattern.findAll(withoutNoise).lastOrNull()?.takeIf {
            val start = it.range.first
            val suffix = withoutNoise.substring(it.range.last + 1)
            start > 0 && suffix.trim(' ', ')', ']', '-').isEmpty() &&
                (!tv || (withoutNoise[start - 1] == '(' && suffix.startsWith(")")) ||
                    (withoutNoise[start - 1] == '[' && suffix.startsWith("]")))
        }
        val clean = if (year == null) withoutNoise else withoutNoise.substring(0, year.range.first)
        return Title(clean.trim(' ', '-', '(', '[', ')', ']').take(180), year?.value?.toIntOrNull())
    }

    fun normalize(value: String) = value.lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
}
