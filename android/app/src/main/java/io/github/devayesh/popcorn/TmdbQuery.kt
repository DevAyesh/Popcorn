package io.github.devayesh.popcorn

import java.util.Locale

internal object TmdbQuery {
    private val apiKey = Regex("[a-fA-F0-9]{32}")
    private val bearer = Regex("eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")
    private val noise = Regex("(?i)\\b(?:2160p|1080p|720p|480p|WEB[ ._-]?DL|WEBRip|BluRay|HDR10|x26[45]|HEVC)\\b")
    private val yearPattern = Regex("(?<!\\d)(?:19|20)\\d{2}(?!\\d)")
    private val episode = Regex("""(?i)(?:^|[. _-])(?:s(\d{1,2})e(\d{1,3})|(\d{1,2})x(\d{1,3}))(?=$|[. _-])""")
    private val imdb = Regex("tt[0-9]{7,12}")

    data class Episode(val season: Int, val number: Int)

    fun episodeOf(name: String): Episode? = episode.find(LibraryRules.title(name))?.let { match ->
        val season = match.groups[1] ?: match.groups[3] ?: return null
        val number = match.groups[2] ?: match.groups[4] ?: return null
        Episode(season.value.toInt(), number.value.toInt())
    }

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
        val stem = if (tv) display.substring(0, episode.find(display)?.range?.first ?: display.length) else display
        val withoutNoise = stem.substring(0, noise.find(stem)?.range?.first ?: stem.length).trim()
        val year = if (tv) null else yearPattern.findAll(withoutNoise).lastOrNull()?.takeIf {
            it.range.first > 0 && withoutNoise.substring(it.range.last + 1).trim(' ', ')', ']', '-').isEmpty()
        }
        val clean = if (year == null) withoutNoise else withoutNoise.substring(0, year.range.first)
        return Title(clean.trim(' ', '-', '(', '[', ')', ']').take(180), year?.value?.toIntOrNull())
    }

    fun normalize(value: String) = value.lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
}
