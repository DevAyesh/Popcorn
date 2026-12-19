package io.github.devayesh.popcorn

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.accessibility.AccessibilityManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import java.util.Locale
import kotlin.math.roundToInt

/** Full-bleed video with a single overlay. Playback and saved history belong to the activity. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class CinemaPlayer(
    private val context: Context,
    private val ui: PopcornUi,
    private val onBack: () -> Unit,
    private val onFullscreen: (Boolean) -> Unit,
) {
    private val colors = PopcornTokens.dark
    private val dp = ui.dp
    private val main = Handler(Looper.getMainLooper())
    private val accessibility = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
    private var fullscreen = false
    private var scrubbing = false
    private var controlsShown = true
    private var volumeBeforeMute = 1f
    private var activeMenu: PlaybackMenu? = null
    private val hide = Runnable(::maybeHide)
    private val progress = Runnable(::refreshProgress)
    private val windowFocus = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
        if (hasFocus) restartAutoHide()
    }

    private fun maybeHide() {
        if (view.isShown && view.hasWindowFocus() && player?.isPlaying == true && !scrubbing &&
            !accessibility.isTouchExplorationEnabled && !controls.hasFocus()) {
            setControls(false)
        }
    }

    private fun refreshProgress() {
        val media = player ?: return
        if (!view.isAttachedToWindow || !view.isShown) return
        if (!scrubbing) updateProgress(media)
        if (media.isPlaying || media.isLoading) main.postDelayed(progress, 240L)
    }

    val view = FrameLayout(context).apply {
        setBackgroundColor(Color.BLACK)
        visibility = View.GONE
    }
    private val surface = PlayerView(context).apply {
        useController = false
        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
        setShutterBackgroundColor(Color.BLACK)
        setOnClickListener { setControls(!controlsShown); restartAutoHide() }
        isFocusable = true
        contentDescription = "Video. Show or hide playback controls"
    }
    private val controls = FrameLayout(context)
    private val title = label("", 20, strong = true).apply {
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }
    private val error = label("", 16).apply {
        setPadding(dp(16), dp(12), dp(16), dp(12))
        setBackgroundColor(colors.curtain)
        visibility = View.GONE
    }
    private val backTen = icon(R.drawable.cinema_player_rewind, "Back 10 seconds") { seek(forward = false) }
    private val playPause = icon(R.drawable.cinema_player_play, "Play", primary = true) {
        player?.let { media ->
            when {
                media.playerError != null && media.isCommandAvailable(Player.COMMAND_PREPARE) -> {
                    error.visibility = View.GONE
                    media.prepare()
                    media.play()
                }
                media.playWhenReady && media.playbackState != Player.STATE_ENDED -> media.pause()
                else -> {
                    if (media.playbackState == Player.STATE_ENDED) media.seekToDefaultPosition()
                    media.play()
                }
            }
        }
    }
    private val forwardTen = icon(R.drawable.cinema_player_forward, "Forward 10 seconds") { seek(forward = true) }
    private val mute = icon(R.drawable.cinema_player_volume, "Mute audio") {
        val media = player ?: return@icon
        media.volume = if (media.volume > 0f) {
            volumeBeforeMute = media.volume
            0f
        } else volumeBeforeMute
    }
    private val full = icon(R.drawable.cinema_player_fullscreen, "Enter fullscreen") {
        onFullscreen(!fullscreen)
    }
    private val elapsed = label("0:00", 13).apply { fontFeatureSettings = "tnum" }
    private val remaining = label("", 13).apply {
        fontFeatureSettings = "tnum"
        gravity = Gravity.END
    }
    private val timeline = SeekBar(context).apply {
        max = 1000
        progressTintList = ColorStateList.valueOf(colors.butter)
        secondaryProgressTintList = ColorStateList.valueOf(0x80FFFFFF.toInt())
        progressBackgroundTintList = ColorStateList.valueOf(0x45FFFFFF)
        thumbTintList = ColorStateList.valueOf(colors.kernel)
        contentDescription = "Playback progress"
        setPadding(dp(8), 0, dp(8), 0)
    }
    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            sync(player)
            if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) ||
                events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)) restartAutoHide()
        }

        override fun onPlayerError(failure: PlaybackException) {
            error.text = "This video could not be played. Check the format or folder access, or try another file."
            error.visibility = View.VISIBLE
            sync(player)
            setControls(true)
        }
    }

    var player: Player? = null
        set(value) {
            if (field === value) return
            field?.removeListener(listener)
            activeMenu?.dismiss()
            activeMenu = null
            main.removeCallbacks(hide)
            main.removeCallbacks(progress)
            field = value
            surface.player = value
            value?.addListener(listener)
            sync(value)
            if (value != null) restartAutoHide()
        }

    init {
        view.addView(surface, FrameLayout.LayoutParams(-1, -1))
        view.addView(controls, FrameLayout.LayoutParams(-1, -1))
        controls.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(4), dp(10), dp(12))
            background = scrim(top = true)
            addView(icon(R.drawable.cinema_player_back, "Back to library", onClick = onBack),
                LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(title, LinearLayout.LayoutParams(0, -2, 1f))
            addView(icon(R.drawable.cinema_player_more, "Playback options") { showMenu() },
                LinearLayout.LayoutParams(dp(48), dp(48)))
        }, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        controls.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(backTen, LinearLayout.LayoutParams(dp(54), dp(54)))
            addView(playPause, LinearLayout.LayoutParams(dp(68), dp(68)).apply {
                marginStart = dp(14)
                marginEnd = dp(14)
            })
            addView(forwardTen, LinearLayout.LayoutParams(dp(54), dp(54)))
        }, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        controls.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(4))
            background = scrim(top = false)
            addView(timeline, LinearLayout.LayoutParams(-1, dp(48)))
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6), 0, 0, 0)
                addView(elapsed, LinearLayout.LayoutParams(0, -2, 1f))
                addView(remaining, LinearLayout.LayoutParams(-2, -2))
                addView(mute, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(8) })
                addView(full, LinearLayout.LayoutParams(dp(48), dp(48)))
            })
        }, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        view.addView(error, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply {
            setMargins(dp(16), dp(64), dp(16), 0)
        })
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                v.viewTreeObserver.addOnWindowFocusChangeListener(windowFocus)
                restartAutoHide()
                main.post(progress)
            }

            override fun onViewDetachedFromWindow(v: View) {
                if (v.viewTreeObserver.isAlive) v.viewTreeObserver.removeOnWindowFocusChangeListener(windowFocus)
                activeMenu?.dismiss()
                controls.animate().cancel()
                main.removeCallbacks(hide)
                main.removeCallbacks(progress)
            }
        })
        timeline.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) {
                scrubbing = true
                main.removeCallbacks(hide)
            }

            override fun onProgressChanged(bar: SeekBar, position: Int, fromUser: Boolean) {
                if (!fromUser) return
                val media = player ?: return
                val duration = durationOf(media) ?: return
                val target = (duration * (position / 1000.0)).toLong()
                updateTime(target, duration)
                if (!scrubbing && media.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) media.seekTo(target)
            }

            override fun onStopTrackingTouch(bar: SeekBar) {
                scrubbing = false
                player?.let { media ->
                    val duration = durationOf(media)
                    if (duration != null && media.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) {
                        media.seekTo((duration * (bar.progress / 1000.0)).toLong())
                    }
                }
                restartAutoHide()
            }
        })
        val gesture = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean = surface.performClick()
            override fun onDoubleTap(e: MotionEvent): Boolean {
                // Physical left and right correspond to rewind/forward even in RTL.
                seek(forward = e.x >= surface.width / 2f)
                setControls(true)
                restartAutoHide()
                return true
            }
        })
        surface.setOnTouchListener { _, event ->
            if (accessibility.isTouchExplorationEnabled) false
            else gesture.onTouchEvent(event) || event.actionMasked != MotionEvent.ACTION_CANCEL
        }
        sync(null)
    }

    fun showTitle(value: String) {
        title.text = value
        error.visibility = View.GONE
        scrubbing = false
        setControls(true, animate = false)
        restartAutoHide()
    }

    fun setFullscreen(enabled: Boolean) {
        fullscreen = enabled
        full.setImageResource(if (enabled) R.drawable.cinema_player_fullscreen_exit else R.drawable.cinema_player_fullscreen)
        full.contentDescription = if (enabled) "Exit fullscreen" else "Enter fullscreen"
        setControls(true, animate = false)
        restartAutoHide()
    }

    private fun seek(forward: Boolean) {
        val media = player ?: return
        val command = if (forward) Player.COMMAND_SEEK_FORWARD else Player.COMMAND_SEEK_BACK
        if (media.isCommandAvailable(command)) {
            if (forward) media.seekForward() else media.seekBack()
        }
    }

    private fun showMenu() {
        val media = player ?: return
        main.removeCallbacks(hide)
        activeMenu?.dismiss()
        activeMenu = PlaybackMenu(context, media, surface, toggleFullscreen = { onFullscreen(!fullscreen) },
            fullscreen = { fullscreen }, onDismiss = ::restartAutoHide).also { it.show() }
    }

    private fun setControls(shown: Boolean, animate: Boolean = true) {
        controlsShown = shown
        controls.animate().cancel()
        controls.importantForAccessibility = if (shown) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        if (shown) controls.visibility = View.VISIBLE
        if (animate && ui.motionEnabled() && view.isAttachedToWindow) {
            controls.animate().alpha(if (shown) 1f else 0f).setDuration(if (shown) 165L else 190L)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction { if (!controlsShown) controls.visibility = View.GONE }
                .start()
        } else {
            controls.alpha = if (shown) 1f else 0f
            controls.visibility = if (shown) View.VISIBLE else View.GONE
        }
    }

    private fun restartAutoHide() {
        main.removeCallbacks(hide)
        if (controlsShown && player?.isPlaying == true && error.visibility != View.VISIBLE) {
            main.postDelayed(hide, 4600L)
        }
    }

    private fun sync(media: Player?) {
        val failed = media?.playerError != null
        val pause = !failed && media?.playWhenReady == true && media.playbackState != Player.STATE_ENDED
        playPause.contentDescription = when {
            failed -> "Retry playback"
            pause -> "Pause"
            else -> "Play"
        }
        playPause.setImageResource(when {
            failed -> R.drawable.cinema_refresh
            pause -> R.drawable.cinema_player_pause
            else -> R.drawable.cinema_player_play
        })
        playPause.isEnabled = media?.isCommandAvailable(if (failed) Player.COMMAND_PREPARE else Player.COMMAND_PLAY_PAUSE) == true
        backTen.isEnabled = !failed && media?.isCommandAvailable(Player.COMMAND_SEEK_BACK) == true
        forwardTen.isEnabled = !failed && media?.isCommandAvailable(Player.COMMAND_SEEK_FORWARD) == true
        backTen.alpha = if (backTen.isEnabled) 1f else .45f
        forwardTen.alpha = if (forwardTen.isEnabled) 1f else .45f
        mute.isEnabled = media?.isCommandAvailable(Player.COMMAND_SET_VOLUME) == true
        val muted = media?.volume == 0f
        mute.contentDescription = if (muted) "Unmute audio" else "Mute audio"
        mute.setImageResource(if (muted) R.drawable.cinema_player_muted else R.drawable.cinema_player_volume)
        timeline.isEnabled = media != null && durationOf(media) != null &&
            media.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
        main.removeCallbacks(progress)
        if (media != null && !scrubbing) progress.run()
        if (media?.isPlaying != true && !controlsShown) setControls(true)
    }

    private fun durationOf(media: Player): Long? = media.duration.takeIf { it != C.TIME_UNSET && it > 0L }

    private fun updateProgress(media: Player) {
        val duration = durationOf(media)
        val current = media.currentPosition.coerceAtLeast(0L)
        if (duration != null) {
            timeline.progress = (1000.0 * current / duration).roundToInt().coerceIn(0, 1000)
            timeline.secondaryProgress = (1000.0 * media.bufferedPosition / duration).roundToInt().coerceIn(0, 1000)
        } else {
            timeline.progress = 0
            timeline.secondaryProgress = 0
        }
        updateTime(current, duration)
    }

    private fun updateTime(current: Long, duration: Long?) {
        val currentLabel = stamp(current)
        if (elapsed.text != currentLabel) {
            elapsed.text = currentLabel
            elapsed.contentDescription = "$currentLabel elapsed"
        }
        val remainingLabel = duration?.let { stamp((it - current).coerceAtLeast(0L)) }
        val remainingText = remainingLabel?.let { "−$it" }.orEmpty()
        if (remaining.text != remainingText) {
            remaining.text = remainingText
            remaining.contentDescription = remainingLabel?.let { "$it remaining" }
        }
    }

    private fun stamp(ms: Long): String {
        val seconds = ms / 1000
        val hours = seconds / 3600
        return if (hours > 0) String.format(Locale.getDefault(), "%d:%02d:%02d", hours, seconds / 60 % 60, seconds % 60)
        else String.format(Locale.getDefault(), "%d:%02d", seconds / 60, seconds % 60)
    }

    private fun label(value: String, size: Int, strong: Boolean = false) = TextView(context).apply {
        text = value
        setTextColor(colors.kernel)
        textSize = size.toFloat()
        if (strong) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun scrim(top: Boolean) = GradientDrawable(
        if (top) GradientDrawable.Orientation.TOP_BOTTOM else GradientDrawable.Orientation.BOTTOM_TOP,
        intArrayOf(0xE6000000.toInt(), 0x88000000.toInt(), Color.TRANSPARENT)
    )

    private fun icon(resource: Int, label: String, primary: Boolean = false, onClick: () -> Unit) =
        ImageButton(context).apply {
            val shape = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (primary) this@CinemaPlayer.colors.kernel else 0x96000000.toInt())
            }
            background = RippleDrawable(ColorStateList.valueOf(if (primary) 0x33000000 else 0x55FFFFFF), shape, null)
            setPadding(dp(13), dp(13), dp(13), dp(13))
            setImageResource(resource)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            imageTintList = ColorStateList.valueOf(if (primary) Color.BLACK else colors.kernel)
            contentDescription = label
            minimumHeight = dp(48)
            minimumWidth = dp(48)
            setOnClickListener { onClick(); restartAutoHide() }
        }
}
