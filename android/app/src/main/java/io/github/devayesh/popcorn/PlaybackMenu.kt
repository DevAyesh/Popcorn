package io.github.devayesh.popcorn

import android.app.AlertDialog
import android.content.Context
import android.view.ContextThemeWrapper
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import java.util.Locale

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class PlaybackMenu(
    context: Context,
    private val player: Player,
    private val view: PlayerView,
    private val toggleFullscreen: () -> Unit,
) {
    private val cinema = ContextThemeWrapper(context, R.style.AppTheme)

    fun show() {
        val mute = if (player.volume == 0f) "Unmute" else "Mute"
        val action = arrayOf("Audio tracks", "Subtitles", "Playback speed", "Video fit", mute, "Fullscreen")
        AlertDialog.Builder(cinema).setTitle("Playback").setItems(action) { _, which ->
            when (which) {
                0 -> tracks(C.TRACK_TYPE_AUDIO)
                1 -> tracks(C.TRACK_TYPE_TEXT)
                2 -> speed()
                3 -> fit()
                4 -> player.volume = if (player.volume == 0f) 1f else 0f
                5 -> toggleFullscreen()
            }
        }.show()
    }

    private fun tracks(type: Int) {
        val subtitle = type == C.TRACK_TYPE_TEXT
        val entries = player.currentTracks.groups.filter { it.type == type }.flatMap { group ->
            (0 until group.length).filter { group.isTrackSupported(it) }.map { group to it }
        }
        val title = if (subtitle) "Subtitles" else "Audio tracks"
        if (entries.isEmpty()) {
            AlertDialog.Builder(cinema).setTitle(title).setMessage(
                if (subtitle) "This file has no supported embedded subtitles." else "No supported audio tracks are available."
            ).setPositiveButton("OK", null).show()
            return
        }
        val labels = listOf(if (subtitle) "Off" else "Auto") + entries.mapIndexed { n, (group, index) ->
            val format = group.getTrackFormat(index)
            val language = format.language?.takeUnless { it == "und" }
                ?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.getDefault()).ifBlank { it } }
            format.label?.takeIf(String::isNotBlank) ?: language ?: "Track ${n + 1}"
        }
        val selected = entries.indexOfFirst { (group, index) -> group.isTrackSelected(index) }
        AlertDialog.Builder(cinema).setTitle(title).setSingleChoiceItems(labels.toTypedArray(), selected + 1) { dialog, choice ->
            val params = player.trackSelectionParameters.buildUpon().clearOverridesOfType(type)
            params.setTrackTypeDisabled(type, subtitle && choice == 0)
            if (choice > 0) {
                val (group, index) = entries[choice - 1]
                params.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
            }
            player.trackSelectionParameters = params.build()
            dialog.dismiss()
        }.setNegativeButton("Cancel", null).show()
    }

    private fun speed() {
        val speeds = listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f)
        AlertDialog.Builder(cinema).setTitle("Playback speed")
            .setSingleChoiceItems(speeds.map { "${it}×" }.toTypedArray(), speeds.indexOf(player.playbackParameters.speed)) { dialog, pos ->
                player.setPlaybackSpeed(speeds[pos])
                dialog.dismiss()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun fit() {
        val modes = listOf(AspectRatioFrameLayout.RESIZE_MODE_FIT, AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
            AspectRatioFrameLayout.RESIZE_MODE_FILL)
        AlertDialog.Builder(cinema).setTitle("Video fit").setSingleChoiceItems(
            arrayOf("Fit · keep whole picture", "Zoom · crop to screen", "Stretch · fill screen"),
            modes.indexOf(view.resizeMode)
        ) { dialog, pos ->
            view.resizeMode = modes[pos]
            dialog.dismiss()
        }.setNegativeButton("Cancel", null).show()
    }
}
