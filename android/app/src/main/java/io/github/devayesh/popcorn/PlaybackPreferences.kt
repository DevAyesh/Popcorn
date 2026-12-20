package io.github.devayesh.popcorn

import android.content.SharedPreferences
import androidx.media3.common.MimeTypes
import java.util.Locale

internal class PlaybackPreferences(private val preferences: SharedPreferences) {
    var autoNext: Boolean
        get() = preferences.getBoolean("playback:autoNext", false)
        set(value) { preferences.edit().putBoolean("playback:autoNext", value).apply() }
    var defaultFit: Int
        get() = preferences.getInt("playback:defaultFit", 0).coerceIn(0, 3)
        set(value) { preferences.edit().putInt("playback:defaultFit", value.coerceIn(0, 3)).apply() }
    var orientation: Int
        get() = preferences.getInt("playback:orientation", 0).coerceIn(0, 2)
        set(value) { preferences.edit().putInt("playback:orientation", value.coerceIn(0, 2)).apply() }

    var subtitleSize: Int
        get() = preferences.getInt("playback:subtitleSize", 1).coerceIn(0, 2)
        set(value) { preferences.edit().putInt("playback:subtitleSize", value.coerceIn(0, 2)).apply() }
    var subtitleAppearance: Int
        get() = preferences.getInt("playback:subtitleAppearance", 0).coerceIn(0, 2)
        set(value) { preferences.edit().putInt("playback:subtitleAppearance", value.coerceIn(0, 2)).apply() }

    fun subtitle(video: String): Pair<String, String>? = preferences.getString("subtitle:uri:$video", null)?.let { uri ->
        preferences.getString("subtitle:mime:$video", null)?.let { uri to it }
    }

    fun saveSubtitle(video: String, uri: String, mime: String) {
        preferences.edit().putString("subtitle:uri:$video", uri)
            .putString("subtitle:mime:$video", mime).apply()
    }
}

internal fun subtitleMime(name: String?, mime: String?): String? {
    val recognized = setOf(MimeTypes.APPLICATION_SUBRIP, MimeTypes.TEXT_VTT, MimeTypes.TEXT_SSA, MimeTypes.APPLICATION_TTML)
    if (mime in recognized) return mime
    return when (name?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)) {
        "srt" -> MimeTypes.APPLICATION_SUBRIP
        "vtt" -> MimeTypes.TEXT_VTT
        "ssa", "ass" -> MimeTypes.TEXT_SSA
        "ttml", "dfxp" -> MimeTypes.APPLICATION_TTML
        else -> null
    }
}
