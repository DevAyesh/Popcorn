package io.github.devayesh.popcorn

import java.util.Locale

/** A document ID is an opaque provider key; only the provider's display name is parsed. */
internal data class MediaFolder(val id: String, val name: String)
internal data class MediaLocation(val rootIdentity: String, val folders: List<MediaFolder>) {
    val root: MediaFolder? get() = folders.firstOrNull()
    val relativeFolders: List<MediaFolder> get() = folders.drop(1)
}

internal enum class MediaKind { MOVIE, EPISODE, UNMATCHED_EPISODE }
internal enum class MediaEvidence { FILENAME, SEASON_FOLDER, UNRESOLVED }

internal data class MediaIdentity(
    val displayTitle: String,
    val kind: MediaKind,
    val matchScope: String,
    val seriesKey: String? = null,
    val seriesTitle: String? = null,
    val seriesYear: Int? = null,
    val season: Int? = null,
    val episodeNumber: Int? = null,
    val episodeTitle: String? = null,
    val evidence: MediaEvidence = MediaEvidence.UNRESOLVED,
) {
    val isEpisode get() = kind != MediaKind.MOVIE
    val episodeInfo get() = if (seriesTitle != null && season != null && episodeNumber != null) {
        LibraryRules.EpisodeInfo(seriesTitle, season, episodeNumber, episodeTitle)
    } else null
}

internal object MediaResolver {
    private val explicit = Regex(
        """(?i)(?<![\p{L}\p{N}])(?:s(\d{1,2})[\s._-]*e(\d{1,3})|(\d{1,2})x(\d{1,3}))(?![\p{L}\p{N}])"""
    )
    private val compactMulti = Regex("""(?i)(?<![\p{L}\p{N}])s\d{1,2}[\s._-]*(?:e\d{1,3}){2,}(?![\p{L}\p{N}])""")
    private val rangeSuffix = Regex("""(?i)^\s*[-+&/]\s*(?:e\d{1,3}|\d{1,3})(?![\p{L}\p{N}])""")
    private val seasonFolder = Regex("""(?i)^(?:season[\s_.-]*|s)(\d{1,2})$""")
    private val localEpisode = Regex(
        """(?i)^(?:(episode|ep|e)\s*[._-]?\s*)?(\d{1,3})(?=$|[\s._:–—-])(?:[\s._:–—-]+(.*))?$"""
    )
    private val technical = Regex(
        """(?i)(?<![\p{L}\p{N}])(?:[248]k|2160p|1440p|1080[pi]|720p|576p|480p|web[ ._-]?(?:dl|rip)|blu[ ._-]?ray|brrip|hdr10\+?|hdr|x26[45]|h[ ._-]?26[45]|hevc|av1|dvdrip|(?:8|10|12)[ ._-]?bit)(?![\p{L}\p{N}])"""
    )
    private val titledYear = Regex("""\s*[(\[]((?:19|20)\d{2})[)\]]$""")
    private val namingSpace = Regex("""[._\s]+""")
    private val genericFolders = setOf(
        "tv", "tv series", "tv show", "tv shows", "series", "shows", "movies", "films",
        "videos", "video", "media", "library", "download", "downloads", "selected folder"
    )

    private data class SeriesName(val title: String, val year: Int?)

    fun resolve(name: String, location: MediaLocation? = null, fileKey: String = name): MediaIdentity {
        val plain = LibraryRules.title(name)
        val folders = location?.folders.orEmpty()
        val rootKey = location?.rootIdentity.orEmpty()
        val nearestSeason = folders.indexOfLast { season(it.name) != null }
        val fromFolder = folders.getOrNull(nearestSeason)?.let { season(it.name) }
        val parentSeries = folders.getOrNull(nearestSeason - 1)?.takeIf { series(it.name, directory = true) != null }
        val explicitTokens = explicit.findAll(plain).toList()
        val token = explicitTokens.singleOrNull()
        val multipart = compactMulti.containsMatchIn(plain) || explicitTokens.size > 1 || token?.let {
            rangeSuffix.containsMatchIn(plain.substring(it.range.last + 1))
        } == true
        val filescope = scope("file", fileKey)
        if (multipart) return MediaIdentity(plain, MediaKind.UNMATCHED_EPISODE, filescope)

        val rawLocal = if (token == null) localEpisode.matchEntire(plain) else null
        val local = rawLocal?.takeIf {
            fromFolder != null || it.groupValues[1].isNotEmpty()
        }
        val tokenSeason = token?.let { (it.groups[1] ?: it.groups[3])?.value?.toIntOrNull() }
        val number = token?.let { (it.groups[2] ?: it.groups[4])?.value?.toIntOrNull() }
            ?: local?.groupValues?.get(2)?.toIntOrNull()
        if (token == null && local == null) {
            return MediaIdentity(plain, MediaKind.MOVIE, scope("movie", fileKey))
        }
        if (fromFolder != null && tokenSeason != null && fromFolder != tokenSeason) {
            // Local playback is still available, but neither season is trusted for metadata.
            return MediaIdentity(plain, MediaKind.UNMATCHED_EPISODE, filescope)
        }

        val season = tokenSeason ?: fromFolder
        val episodeNumber = number?.takeIf { it > 0 }
        val filenameSeries = token?.let { series(plain.substring(0, it.range.first), directory = false) }
        val lastFolder = folders.lastOrNull()?.takeIf { this.season(it.name) == null }
        val inferredFolder = if (nearestSeason < 0) lastFolder?.takeIf {
            val candidate = series(it.name, directory = true) ?: return@takeIf false
            filenameSeries == null || comparable(candidate.title) == comparable(filenameSeries.title)
        } else null
        val usableFolder = parentSeries ?: inferredFolder
        val folderName = usableFolder?.let { series(it.name, directory = true) }
        if (folderName != null && filenameSeries != null &&
            comparable(folderName.title) != comparable(filenameSeries.title)
        ) {
            // Two reliable but different series names are not sufficient evidence for a lookup.
            return MediaIdentity(plain, MediaKind.UNMATCHED_EPISODE, filescope)
        }
        val chosenName = folderName ?: filenameSeries
        // A season's release year in the file name cannot override the original series folder.
        val identifiedYear = if (folderName != null) folderName.year else filenameSeries?.year
        val localIdentity = when {
            usableFolder != null -> scope("tv-dir", rootKey, usableFolder.id)
            chosenName != null -> scope("tv-title", rootKey, folders.lastOrNull()?.id.orEmpty(),
                chosenName.title.lowercase(Locale.ROOT), identifiedYear?.toString().orEmpty())
            fromFolder != null -> scope("tv-unmatched", rootKey, folders[nearestSeason].id)
            else -> filescope
        }
        val rawTitle = token?.let { plain.substring(it.range.last + 1) } ?: local?.groupValues?.get(3).orEmpty()
        val episodeTitle = cleanTechnical(rawTitle).takeIf { it.isNotBlank() && it.any(Char::isLetter) }
        val resolved = chosenName != null && season != null && episodeNumber != null
        return MediaIdentity(
            displayTitle = episodeTitle ?: episodeNumber?.let { "Episode $it" } ?: plain,
            kind = if (resolved) MediaKind.EPISODE else MediaKind.UNMATCHED_EPISODE,
            matchScope = localIdentity,
            seriesKey = localIdentity.takeIf { resolved },
            seriesTitle = chosenName?.title,
            seriesYear = identifiedYear,
            season = season,
            episodeNumber = episodeNumber,
            episodeTitle = episodeTitle,
            evidence = when {
                !resolved -> MediaEvidence.UNRESOLVED
                token != null -> MediaEvidence.FILENAME
                else -> MediaEvidence.SEASON_FOLDER
            },
        )
    }

    private fun season(name: String): Int? = when (name.trim().lowercase(Locale.ROOT)) {
        "specials", "special" -> 0
        else -> seasonFolder.matchEntire(name.trim())?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun cleanTechnical(raw: String): String = raw.substringBeforeTechnical()
        .trim(' ', '-', '–', '—', ':', '.', '_', '[', '(')

    private fun String.substringBeforeTechnical(): String {
        val start = technical.find(this)?.range?.first ?: return this.trim()
        return substring(0, start).trim()
    }

    private fun series(raw: String, directory: Boolean): SeriesName? {
        val stem = cleanTechnical(raw)
        val year = titledYear.find(stem)
        val display = (if (year != null) stem.substring(0, year.range.first) else stem)
            .trim(' ', '-', '–', '—', ':', '.', '_')
        if (display.isBlank() || !display.any(Char::isLetter)) return null
        if (directory && (season(display) != null ||
                namingSpace.replace(display.lowercase(Locale.ROOT), " ") in genericFolders)) return null
        return SeriesName(display, year?.groupValues?.get(1)?.toIntOrNull())
    }

    private fun comparable(name: String) = name.lowercase(Locale.ROOT)
        .replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()

    private fun scope(kind: String, vararg parts: String) =
        "$kind:" + parts.joinToString("") { "${it.length}:$it" }
}
