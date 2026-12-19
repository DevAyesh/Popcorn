package io.github.devayesh.popcorn

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import java.util.Locale
import kotlin.math.roundToInt

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class PlaybackMenu(
    context: Context,
    private val player: Player,
    private val view: PlayerView,
    private val toggleFullscreen: () -> Unit,
    private val fullscreen: () -> Boolean = { false },
    private val onDismiss: () -> Unit = {},
) {
    private val cinema = ContextThemeWrapper(context, R.style.AppTheme)
    private val colors = PopcornTokens.dark
    private var volumeBeforeMute = 1f
    private var activeDialog: Dialog? = null

    fun dismiss() {
        activeDialog?.dismiss()
        activeDialog = null
    }
    private val density = cinema.resources.displayMetrics.density
    private fun dp(value: Int) = (value * density + .5f).toInt()

    fun show() = options("Playback", listOf(
        Option("Audio tracks", R.drawable.cinema_player_audio) { tracks(C.TRACK_TYPE_AUDIO) },
        Option("Subtitles", R.drawable.cinema_player_subtitles) { tracks(C.TRACK_TYPE_TEXT) },
        Option("Playback speed", R.drawable.cinema_player_speed, stampSpeed(player.playbackParameters.speed)) { speed() },
        Option("Video fit", R.drawable.cinema_player_fit) { fit() },
        Option("Volume", R.drawable.cinema_player_volume) { volume() },
        Option(if (player.volume > 0f) "Mute audio" else "Unmute",
            if (player.volume > 0f) R.drawable.cinema_player_muted else R.drawable.cinema_player_volume) {
            if (player.isCommandAvailable(Player.COMMAND_SET_VOLUME)) {
                player.volume = if (player.volume > 0f) {
                    volumeBeforeMute = player.volume
                    0f
                } else volumeBeforeMute
            }
        },
        Option(if (fullscreen()) "Exit fullscreen" else "Enter fullscreen",
            if (fullscreen()) R.drawable.cinema_player_fullscreen_exit else R.drawable.cinema_player_fullscreen,
            action = toggleFullscreen),
    ))

    private fun tracks(type: Int) {
        val subtitle = type == C.TRACK_TYPE_TEXT
        val entries = player.currentTracks.groups.filter { it.type == type }.flatMap { group ->
            (0 until group.length).filter { group.isTrackSupported(it) }.map { group to it }
        }
        val title = if (subtitle) "Subtitles" else "Audio tracks"
        if (entries.isEmpty()) {
            sheet(title) { body ->
                body.addView(label(if (subtitle) "This file has no supported embedded subtitles."
                    else "No supported audio tracks are available.", 15, colors.smoke).apply {
                    setPadding(dp(20), dp(8), dp(20), dp(20))
                })
            }
            return
        }
        val labels = listOf(if (subtitle) "Off" else "Auto") + entries.mapIndexed { n, (group, index) ->
            val format = group.getTrackFormat(index)
            val language = format.language?.takeUnless { it == "und" }
                ?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.getDefault()).ifBlank { it } }
            format.label?.takeIf(String::isNotBlank) ?: language ?: "Track ${n + 1}"
        }
        val chosen = entries.indexOfFirst { (group, index) -> group.isTrackSelected(index) }
        choices(title, labels, chosen + 1) { choice ->
            if (!player.isCommandAvailable(Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS)) return@choices
            val params = player.trackSelectionParameters.buildUpon().clearOverridesOfType(type)
            params.setTrackTypeDisabled(type, subtitle && choice == 0)
            if (choice > 0) {
                val (group, index) = entries[choice - 1]
                params.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
            }
            player.trackSelectionParameters = params.build()
        }
    }

    private fun speed() {
        val speeds = listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f)
        choices("Playback speed", speeds.map(::stampSpeed), speeds.indexOf(player.playbackParameters.speed)) { selected ->
            if (player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)) player.setPlaybackSpeed(speeds[selected])
        }
    }

    private fun stampSpeed(speed: Float) = "${speed}×"

    private fun fit() {
        val modes = listOf(AspectRatioFrameLayout.RESIZE_MODE_FIT, AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
            AspectRatioFrameLayout.RESIZE_MODE_FILL)
        choices("Video fit", listOf("Fit · keep whole picture", "Zoom · crop to screen", "Stretch · fill screen"),
            modes.indexOf(view.resizeMode)) { selected -> view.resizeMode = modes[selected] }
    }

    private fun volume() = sheet("Volume") { body ->
        body.addView(label("Playback volume", 15, colors.smoke).apply {
            setPadding(dp(20), dp(4), dp(20), 0)
        })
        body.addView(SeekBar(cinema).apply {
            max = 100
            progress = (player.volume * 100).roundToInt()
            progressTintList = ColorStateList.valueOf(colors.butter)
            thumbTintList = ColorStateList.valueOf(colors.kernel)
            contentDescription = "Playback volume"
            isEnabled = player.isCommandAvailable(Player.COMMAND_SET_VOLUME)
            minimumHeight = dp(48)
            setPadding(dp(20), 0, dp(20), 0)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (fromUser && player.isCommandAvailable(Player.COMMAND_SET_VOLUME)) player.volume = progress / 100f
                }
            })
        })
    }

    private data class Option(val title: String, val icon: Int, val detail: String? = null, val action: () -> Unit)

    private fun options(title: String, rows: List<Option>) {
        lateinit var dialog: Dialog
        dialog = sheet(title) { body ->
            rows.forEach { opt ->
                body.addView(row(opt.title, opt.icon, opt.detail) { dialog.dismiss(); opt.action() })
            }
        }
    }

    private fun choices(title: String, labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
        lateinit var dialog: Dialog
        dialog = sheet(title) { body ->
            labels.forEachIndexed { index, name ->
                val chosen = index == selected
                body.addView(row(name, if (chosen) R.drawable.cinema_player_check else 0, null) {
                    dialog.dismiss()
                    onSelect(index)
                }.apply {
                    isSelected = chosen
                    if (chosen) contentDescription = "$name, selected"
                })
            }
        }
    }

    private fun sheet(title: String, fill: (LinearLayout) -> Unit): Dialog {
        val dialog = Dialog(cinema).apply { requestWindowFeature(Window.FEATURE_NO_TITLE) }
        val pane = LinearLayout(cinema).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadii = floatArrayOf(dp(22).toFloat(), dp(22).toFloat(), dp(22).toFloat(), dp(22).toFloat(), 0f, 0f, 0f, 0f)
                setColor(this@PlaybackMenu.colors.curtain)
            }
            setPadding(0, dp(8), 0, dp(12))
            addView(LinearLayout(cinema).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(20), 0, dp(8), 0)
                addView(label(title, 22, colors.kernel, true).apply { ViewCompat.setAccessibilityHeading(this, true) },
                    LinearLayout.LayoutParams(0, -2, 1f))
                addView(icon(R.drawable.cinema_player_close).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                    contentDescription = "Close $title"
                    isFocusable = true
                    setOnClickListener { dialog.dismiss() }
                }, LinearLayout.LayoutParams(dp(48), dp(48)))
            })
            addView(ScrollView(cinema).apply {
                isFillViewport = false
                addView(LinearLayout(cinema).apply {
                    orientation = LinearLayout.VERTICAL
                    fill(this)
                })
            }, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        dialog.setContentView(pane)
        dialog.setOnDismissListener {
            if (activeDialog === dialog) activeDialog = null
            onDismiss()
        }
        activeDialog = dialog
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            val available = cinema.resources.configuration
            val width = dp(minOf(available.screenWidthDp.coerceAtLeast(280), 560))
            val height = (available.screenHeightDp * .78f).roundToInt().coerceIn(180, 490)
            val body = pane.getChildAt(1) as ScrollView
            // Measure content independently to keep short choice lists and the volume slider compact.
            body.getChildAt(0).measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            setLayout(width, minOf(dp(height), body.getChildAt(0).measuredHeight + dp(72)))
            setDimAmount(.66f)
        }
        return dialog
    }

    private fun row(value: String, drawable: Int, detail: String?, action: () -> Unit) = LinearLayout(cinema).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(48)
        setPadding(dp(20), dp(8), dp(20), dp(8))
        isFocusable = true
        background = RippleDrawable(ColorStateList.valueOf(0x2FFFFFFF),
            ColorDrawable(Color.TRANSPARENT),
            ColorDrawable(Color.WHITE))
        addView(icon(drawable), LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(12) })
        addView(label(value, 16, colors.kernel), LinearLayout.LayoutParams(0, -2, 1f))
        detail?.let { addView(label(it, 13, colors.smoke)) }
        setOnClickListener { action() }
    }

    private fun label(value: String, size: Int, color: Int, strong: Boolean = false) = TextView(cinema).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        if (strong) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun icon(drawable: Int) = ImageView(cinema).apply {
        if (drawable != 0) setImageResource(drawable)
        imageTintList = ColorStateList.valueOf(colors.kernel)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(2), dp(2), dp(2), dp(2))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
}
