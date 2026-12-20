package io.github.devayesh.popcorn

/** Cache partitions keep lightweight card entries from satisfying a full Details lookup. */
internal enum class TmdbImageUse(val suffix: String) {
    Full(""), Poster(":poster"), Banner(":banner"), EpisodePreview(":preview"), CompactEpisode(":compact");

    val fromSeason get() = this == EpisodePreview || this == CompactEpisode
    val detailQuery get() = "?language=en-US" + if (this == Full) "&append_to_response=external_ids,credits" else ""
}

internal data class TmdbImages<T : Any>(val poster: T?, val backdrop: T?)

/** Cards load one preferred image; only missing preferred artwork triggers the fallback. */
internal inline fun <T : Any> TmdbImageUse.images(poster: () -> T?, backdrop: () -> T?): TmdbImages<T> =
    when (this) {
        TmdbImageUse.Poster -> poster()?.let { TmdbImages(it, null) } ?: TmdbImages(null, backdrop())
        TmdbImageUse.Banner -> backdrop()?.let { TmdbImages(null, it) } ?: TmdbImages(poster(), null)
        else -> TmdbImages(poster(), backdrop())
    }
