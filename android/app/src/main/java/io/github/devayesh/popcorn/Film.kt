package io.github.devayesh.popcorn

import android.net.Uri
import android.os.Bundle
import java.util.Locale

internal data class Film(
    val uri: Uri,
    val name: String,
    val modified: Long = 0,
    val location: MediaLocation? = null,
    val sizeBytes: Long? = null,
) {
    val identity: MediaIdentity = MediaResolver.resolve(name, location, uri.toString())
    val title get() = identity.displayTitle
    val episode get() = identity.isEpisode
    val episodeInfo get() = identity.episodeInfo
    val seriesKey get() = identity.seriesKey
    val localGroupKey get() = seriesKey ?: identity.matchScope.takeIf {
        it.startsWith("tv-unmatched:") && identity.episodeNumber != null
    }

    fun saveLocation(state: Bundle) {
        val source = location ?: return
        state.putString("film.rootIdentity", source.rootIdentity)
        state.putStringArrayList("film.folderIds", ArrayList(source.folders.map(MediaFolder::id)))
        state.putStringArrayList("film.folderNames", ArrayList(source.folders.map(MediaFolder::name)))
    }

    fun matchesLibraryQuery(query: String): Boolean {
        val term = query.trim()
        if (term.isEmpty()) return true
        val season = identity.season
        val number = identity.episodeNumber
        val labels = listOfNotNull(name, title, identity.seriesTitle, identity.episodeTitle,
            season?.let { "Season $it" }, number?.let { "Episode $it" },
            if (season != null && number != null) "S${season.toString().padStart(2, '0')}E${number.toString().padStart(2, '0')} S${season}E$number ${season}x$number" else null,
        )
        if (labels.any { it.contains(term, ignoreCase = true) }) return true
        val tokens = term.lowercase(Locale.ROOT).split(Regex("""[\s._-]+""")).filter(String::isNotEmpty)
        val haystack = labels.joinToString(" ").lowercase(Locale.ROOT)
        return tokens.isNotEmpty() && tokens.all { it in haystack }
    }
}

internal fun restoreMediaLocation(state: Bundle): MediaLocation? {
    val root = state.getString("film.rootIdentity") ?: return null
    val ids = state.getStringArrayList("film.folderIds") ?: return null
    val names = state.getStringArrayList("film.folderNames") ?: return null
    if (ids.size != names.size) return null
    return MediaLocation(root, ids.zip(names, ::MediaFolder))
}

internal val localEpisodeOrder: Comparator<Film> = compareBy<Film> { it.identity.season ?: Int.MAX_VALUE }
    .thenBy { it.identity.episodeNumber ?: Int.MAX_VALUE }
    .thenBy { it.name.lowercase(Locale.ROOT) }
    .thenBy { it.uri.toString() }

internal fun orderedLocalEpisodes(films: List<Film>, film: Film): List<Film> {
    val key = film.localGroupKey ?: return listOf(film)
    return films.filter { it.localGroupKey == key }.sortedWith(localEpisodeOrder)
}
