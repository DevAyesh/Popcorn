package io.github.devayesh.popcorn

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.media.AudioManager
import android.view.LayoutInflater
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.view.accessibility.AccessibilityManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.abs

/** Full-bleed video, a separate touch layer and transparent playback controls. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class CinemaPlayer(
    private val context: Context,
    private val ui: PopcornUi,
    private val onBack: () -> Unit,
    private val onFullscreen: (Boolean) -> Unit,
    private val windowBrightness: () -> Float,
    private val setWindowBrightness: (Float) -> Unit,
    private val orientation: () -> Int,
    private val setOrientation: (Int) -> Unit,
    private val rotate: () -> Unit,
    private val pickSubtitle: () -> Unit,
    private val enterPip: (() -> Unit)?,
    private val autoNext: () -> Boolean,
    private val setAutoNext: (Boolean) -> Unit,
    private val defaultFit: () -> Int,
    private val setDefaultFit: (Int) -> Unit,
    private val captionPreferences: PlaybackPreferences,
) {
    internal data class EpisodeChoice(
        val label: String, val coordinate: Pair<Int?, Int?>, val select: () -> Unit,
    )
    private val colors = PopcornTokens.dark
    private val dp = ui.dp
    private val main = Handler(Looper.getMainLooper())
    private val accessibility = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
    private var fullscreen = false
    private var scrubbing = false
    private var controlsShown = true
    private var locked = false
    private var inPip = false
    private var zoomFactor = 1f
    private var fitChoice = 0
    private var gestureScrubbing = false
    private var seekStart = 0L
    private var seekPreview = 0L
    private var levelStart = 0f
    private var heldSpeed: Float? = null
    private var episodeChoices = emptyList<EpisodeChoice>()
    private var playingIndex = -1
    private var lastSeekAt = 0L
    private var lastSeekTotal = 0
    private val audio by lazy { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private val clearFeedback = Runnable {
        feedback.animate().cancel()
        if (ui.motionEnabled()) feedback.animate().alpha(0f).setDuration(155L)
            .withEndAction { feedback.visibility = View.GONE }.start()
        else feedback.visibility = View.GONE
    }
    private var activeMenu: PlaybackMenu? = null
    private val hide = Runnable(::maybeHide)
    private val progress = Runnable(::refreshProgress)
    private val windowFocus = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
        if (hasFocus) restartAutoHide() else stopInteraction()
    }

    private fun maybeHide() {
        if (view.isShown && view.hasWindowFocus() && player?.isPlaying == true && !scrubbing && !gestureScrubbing && activeMenu?.isShowing != true &&
            !accessibility.isTouchExplorationEnabled && !controls.hasFocus()) {
            setControls(false)
        }
    }

    private fun refreshProgress() {
        val media = player ?: return
        if (!view.isAttachedToWindow || !view.isShown || inPip || !controlsShown) return
        if (!scrubbing && !gestureScrubbing) updateProgress(media)
        if (media.isPlaying || media.isLoading) main.postDelayed(progress, 240L)
    }

    val view = FrameLayout(context).apply {
        setBackgroundColor(Color.BLACK)
        visibility = View.GONE
    }
    private val surface = (LayoutInflater.from(context).inflate(R.layout.cinema_video_surface, view, false) as PlayerView).apply {
        useController = false
        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
        setShutterBackgroundColor(Color.BLACK)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val touchTarget = View(context).apply {
        setOnClickListener {
            if (!locked && !inPip) { setControls(!controlsShown); restartAutoHide() }
        }
        isFocusable = true
        contentDescription = "Video. Show or hide playback controls"
    }
    // Only the children draw. In particular the inset content bounds must
    // never be visible as a change in video luminance.
    private val controls = FrameLayout(context)
    private val titleByline = label("", 13).apply {
        maxLines = 1
        setTextColor(0xFFE8E8E8.toInt())
        ellipsize = TextUtils.TruncateAt.END
        visibility = View.GONE
    }
    private val feedback = label("", 16, strong = true).apply {
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(10), dp(16), dp(10))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        background = GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            setColor(0xD9000000.toInt())
        }
        visibility = View.GONE
    }
    private val unlock = icon(R.drawable.cinema_player_unlock, "Unlock controls") {
        setLocked(false)
    }.apply { visibility = View.GONE }
    private val previous = icon(R.drawable.cinema_player_previous, "Previous episode") { pickEpisode(-1) }
    private val nextEpisode = icon(R.drawable.cinema_player_next, "Next episode") { pickEpisode(1) }
    private val rotateButton = icon(R.drawable.cinema_player_rotate, "Rotate screen", onClick = rotate)
    private val audioButton = icon(R.drawable.cinema_player_audio, "Audio tracks") { showMenu { audioTracks() } }
    private val captions = icon(R.drawable.cinema_player_subtitles, "Subtitles") { showMenu { subtitleTracks() } }
    private var safe = Insets.NONE
    private val title = label("", 20, strong = true).apply {
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }
    private val error = label("", 16).apply {
        setPadding(dp(16), dp(12), dp(16), dp(12))
        maxWidth = dp(500)
        background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(0xE6141414.toInt())
        }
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
    private val full = icon(R.drawable.cinema_player_fullscreen, "Enter fullscreen") {
        onFullscreen(!fullscreen)
    }
    private val elapsed = label("0:00", 13).apply { fontFeatureSettings = "tnum" }
    private val remaining = label("", 13).apply {
        fontFeatureSettings = "tnum"
        gravity = Gravity.END
    }
    private val timeline = object : SeekBar(context) {
        private val trackContrast = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xA0000000.toInt()
        }

        override fun onDraw(canvas: Canvas) {
            // A narrow underlay keeps the unfilled track and accent visible
            // on pale scenes without shading the bottom of the picture.
            val middle = (paddingTop + height - paddingBottom) / 2f
            val radius = dp(3).toFloat()
            canvas.drawRoundRect(
                paddingLeft.toFloat(), middle - radius, (width - paddingRight).toFloat(),
                middle + radius, radius, radius, trackContrast,
            )
            super.onDraw(canvas)
        }
    }.apply {
        max = 1000
        progressTintList = ColorStateList.valueOf(colors.accentText)
        secondaryProgressTintList = ColorStateList.valueOf(0x80FFFFFF.toInt())
        progressBackgroundTintList = ColorStateList.valueOf(0x45FFFFFF)
        thumbTintList = ColorStateList.valueOf(colors.accentText)
        contentDescription = "Playback progress"
        setPadding(dp(8), 0, dp(8), 0)
    }
    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            sync(player)
            if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) ||
                events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)) restartAutoHide()
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) = updateVideoLayout()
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
            stopInteraction()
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
        view.addView(surface, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        view.addView(touchTarget, FrameLayout.LayoutParams(-1, -1))
        view.addView(controls, FrameLayout.LayoutParams(-1, -1))
        ViewCompat.setOnApplyWindowInsetsListener(view) { _, insets ->
            safe = Insets.max(
                insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.displayCutout()),
                insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.mandatorySystemGestures()),
            )
            controls.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            (error.layoutParams as FrameLayout.LayoutParams).apply {
                setMargins(safe.left + dp(16), safe.top + dp(64), safe.right + dp(16), 0)
                error.layoutParams = this
            }
            (unlock.layoutParams as FrameLayout.LayoutParams).apply {
                setMargins(0, safe.top + dp(8), 0, 0)
                marginEnd = dp(12) + if (view.layoutDirection == View.LAYOUT_DIRECTION_RTL) safe.left else safe.right
                unlock.layoutParams = this
            }
            updateShortcuts(view.width)
            insets
        }
        view.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            updateShortcuts(right - left)
            updateVideoLayout()
        }
        controls.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(4), dp(10), dp(12))
            addView(icon(R.drawable.cinema_player_back, "Back to library", onClick = onBack),
                LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), 0, dp(4), 0)
                addView(title)
                addView(titleByline)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(audioButton, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(captions, LinearLayout.LayoutParams(dp(48), dp(48)))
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
            addView(timeline, LinearLayout.LayoutParams(-1, dp(48)))
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6), 0, 0, 0)
                addView(elapsed, LinearLayout.LayoutParams(0, -2, 1f))
                addView(remaining)
                addView(previous, LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(nextEpisode, LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(rotateButton, LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(full, LinearLayout.LayoutParams(dp(48), dp(48)))
            })
        }, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        view.addView(error, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            setMargins(dp(16), dp(64), dp(16), 0)
        })
        view.addView(feedback, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        view.addView(unlock, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.TOP or Gravity.END))
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                v.viewTreeObserver.addOnWindowFocusChangeListener(windowFocus)
                ViewCompat.requestApplyInsets(v)
                restartAutoHide()
                main.post(progress)
            }

            override fun onViewDetachedFromWindow(v: View) {
                if (v.viewTreeObserver.isAlive) v.viewTreeObserver.removeOnWindowFocusChangeListener(windowFocus)
                stopInteraction()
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
        // Accessible click semantics stay on the separate, full-window touch layer.
        touchTarget.setOnTouchListener { target, event -> gestures.touch(target, event) }
        applyFit(defaultFit())
        applyCaptions()
        updateEpisodeControls()
        sync(null)
    }

    fun showTitle(value: String, byline: String? = null) {
        title.text = value
        setEpisodeByline(byline)
        error.visibility = View.GONE
        scrubbing = false
        setControls(true, animate = false)
        restartAutoHide()
    }

    fun setEpisodeByline(byline: String?) {
        titleByline.text = byline
        titleByline.visibility = if (byline.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    fun updateEpisodes(items: List<EpisodeChoice>, index: Int) {
        episodeChoices = items
        playingIndex = index
        updateEpisodeControls()
    }

    fun setPictureInPicture(enabled: Boolean) {
        inPip = enabled
        if (enabled) {
            activeMenu?.dismiss()
            stopInteraction()
        }
        unlock.visibility = if (!enabled && locked) View.VISIBLE else View.GONE
        setControls(!enabled, animate = false)
        restartAutoHide()
    }

    fun stopInteraction() {
        gestures.cancel()
        main.removeCallbacks(clearFeedback)
        feedback.animate().cancel()
        feedback.visibility = View.GONE
    }

    fun unlockIfLocked(): Boolean {
        if (!locked) return false
        setLocked(false)
        return true
    }

    fun resetSession() {
        stopInteraction()
        setLocked(false)
        applyFit(defaultFit())
        applyCaptions()
    }

    fun displaySize(): VideoSize = player?.videoSize ?: VideoSize.UNKNOWN

    private fun updateEpisodeControls() {
        previous.visibility = if (relativeEpisode(-1) != null) View.VISIBLE else View.GONE
        nextEpisode.visibility = if (relativeEpisode(1) != null) View.VISIBLE else View.GONE
    }

    private fun relativeEpisode(offset: Int): EpisodeChoice? {
        val current = episodeChoices.getOrNull(playingIndex) ?: return null
        return generateSequence(playingIndex + offset) { it + offset }
            .takeWhile { it in episodeChoices.indices }
            .map { episodeChoices[it] }
            .firstOrNull { it.coordinate != current.coordinate }
    }

    private fun pickEpisode(offset: Int) {
        relativeEpisode(offset)?.select?.invoke()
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

    private fun showMenu(open: PlaybackMenu.() -> Unit = { show() }) {
        val media = player ?: return
        if (locked || inPip) return
        main.removeCallbacks(hide)
        activeMenu?.dismiss()
        activeMenu = PlaybackMenu(context, media, toggleFullscreen = { onFullscreen(!fullscreen) },
            fullscreen = { fullscreen }, getFit = { fitChoice }, changeFit = ::applyFit,
            setDefaultFit = setDefaultFit, orientation = orientation, setOrientation = setOrientation,
            rotate = rotate, lock = { setLocked(true) }, pickSubtitle = pickSubtitle,
            subtitleSize = { captionPreferences.subtitleSize },
            setSubtitleSize = { captionPreferences.subtitleSize = it; applyCaptions() },
            subtitleAppearance = { captionPreferences.subtitleAppearance },
            setSubtitleAppearance = { captionPreferences.subtitleAppearance = it; applyCaptions() },
            pip = enterPip, episodes = episodeChoices, playingIndex = playingIndex,
            autoNext = autoNext, setAutoNext = setAutoNext,
            onDismiss = ::restartAutoHide).also { it.open() }
    }

    private fun applyCaptions() {
        surface.subtitleView?.apply {
            if (captionPreferences.subtitleSize == 1) setUserDefaultTextSize()
            else setFractionalTextSize(if (captionPreferences.subtitleSize == 0) .041f else .071f)
            when (captionPreferences.subtitleAppearance) {
                1 -> setStyle(CaptionStyleCompat(Color.WHITE, 0xCD000000.toInt(), Color.TRANSPARENT,
                    CaptionStyleCompat.EDGE_TYPE_NONE, Color.BLACK, null))
                2 -> setStyle(CaptionStyleCompat(0xFFFFEB80.toInt(), Color.TRANSPARENT, Color.TRANSPARENT,
                    CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, null))
                else -> setUserDefaultStyle()
            }
        }
    }

    private fun applyFit(choice: Int) {
        fitChoice = choice.coerceIn(0, 3)
        zoomFactor = 1f
        surface.resizeMode = when (fitChoice) {
            1 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            2 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        setScale()
        updateVideoLayout()
    }

    private fun updateVideoLayout() {
        val frame = surface.layoutParams as? FrameLayout.LayoutParams ?: return
        val video = player?.videoSize
        val ideal = fitChoice == 3 && video != null && video.width > 0 && video.height > 0 &&
            view.width > 0 && view.height > 0
        val width: Int
        val height: Int
        if (ideal && video != null) {
            val naturalWidth = (video.width * video.pixelWidthHeightRatio).coerceAtLeast(1f)
            val scale = minOf(1f, view.width / naturalWidth, view.height.toFloat() / video.height)
            width = (naturalWidth * scale).roundToInt()
            height = (video.height * scale).roundToInt()
        } else {
            width = -1
            height = -1
        }
        if (frame.width != width || frame.height != height) {
            frame.width = width
            frame.height = height
            surface.layoutParams = frame
        }
    }

    private fun updateShortcuts(width: Int) {
        // Fall back to the options sheet if a cutout or navigation strip
        // leaves a narrow control row, even on a wide physical display.
        val usable = width - safe.left - safe.right
        audioButton.visibility = if (usable >= dp(390)) View.VISIBLE else View.GONE
        rotateButton.visibility = if (usable >= dp(350)) View.VISIBLE else View.GONE
    }

    private fun setScale() {
        surface.videoSurfaceView?.let { texture ->
            texture.scaleX = zoomFactor
            texture.scaleY = zoomFactor
        }
    }

    private fun setLocked(enabled: Boolean) {
        locked = enabled
        stopInteraction()
        unlock.visibility = if (enabled && !inPip) View.VISIBLE else View.GONE
        touchTarget.importantForAccessibility = if (enabled) View.IMPORTANT_FOR_ACCESSIBILITY_NO
            else View.IMPORTANT_FOR_ACCESSIBILITY_YES
        setControls(!enabled, animate = false)
        if (enabled) unlock.requestFocus()
        restartAutoHide()
    }

    private fun setControls(requested: Boolean, animate: Boolean = true) {
        val shown = requested && !locked && !inPip
        val changed = controlsShown != shown
        controlsShown = shown
        if (changed) {
            main.removeCallbacks(progress)
            if (shown && !scrubbing && !gestureScrubbing) main.post(progress)
        }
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
        if (controlsShown && player?.isPlaying == true && error.visibility != View.VISIBLE && activeMenu?.isShowing != true) {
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
        timeline.isEnabled = media != null && durationOf(media) != null &&
            media.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
        main.removeCallbacks(progress)
        if (media != null && !scrubbing) progress.run()
        if (media?.isPlaying != true && !controlsShown) setControls(true)
    }

    private fun toastGesture(message: String, timeout: Long = 600L, point: Pair<Float, Float>? = null) {
        if (inPip || locked) return
        main.removeCallbacks(clearFeedback)
        feedback.animate().cancel()
        val params = feedback.layoutParams as FrameLayout.LayoutParams
        params.gravity = if (point == null) Gravity.CENTER else Gravity.TOP or Gravity.LEFT
        params.leftMargin = point?.first?.toInt()?.minus(dp(38))?.coerceIn(0, (view.width - dp(76)).coerceAtLeast(0)) ?: 0
        params.topMargin = point?.second?.toInt()?.minus(dp(22))?.coerceIn(safe.top, (view.height - safe.bottom - dp(50)).coerceAtLeast(safe.top)) ?: 0
        feedback.layoutParams = params
        feedback.text = message
        feedback.alpha = 1f
        feedback.visibility = View.VISIBLE
        if (timeout > 0L) main.postDelayed(clearFeedback, timeout)
    }

    private fun previewDoubleSeek(forward: Boolean, x: Float, y: Float) {
        val media = player ?: return
        val command = if (forward) Player.COMMAND_SEEK_FORWARD else Player.COMMAND_SEEK_BACK
        if (!media.isCommandAvailable(command)) return
        val now = android.os.SystemClock.uptimeMillis()
        val change = if (forward) 10 else -10
        lastSeekTotal = if (now - lastSeekAt < 700 && (lastSeekTotal > 0) == forward) lastSeekTotal + change else change
        lastSeekAt = now
        seek(forward)
        toastGesture((if (forward) "+" else "−") + abs(lastSeekTotal) + " s", point = x to y)
        restartAutoHide()
    }

    private fun startDrag(kind: PlaybackDrag) {
        main.removeCallbacks(hide)
        val media = player ?: return
        when (kind) {
            PlaybackDrag.SEEK -> {
                if (durationOf(media) == null || !media.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) return
                seekStart = media.currentPosition
                seekPreview = seekStart
                gestureScrubbing = true
            }
            PlaybackDrag.BRIGHTNESS -> levelStart = windowBrightness()
            PlaybackDrag.VOLUME -> levelStart = audio.getStreamVolume(AudioManager.STREAM_MUSIC) /
                audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1).toFloat()
        }
    }

    private fun moveDrag(kind: PlaybackDrag, delta: Float) {
        val media = player ?: return
        when (kind) {
            PlaybackDrag.SEEK -> {
                val duration = durationOf(media) ?: return
                if (!gestureScrubbing) return
                seekPreview = PlayerGestureRules.seekTarget(seekStart, duration, delta, view.width)
                val difference = seekPreview - seekStart
                updateTime(seekPreview, duration)
                timeline.progress = (1_000.0 * seekPreview / duration).roundToInt()
                toastGesture(stamp(seekPreview) + "  (" + (if (difference >= 0) "+" else "−") +
                    stamp(abs(difference)) + ")", timeout = 0)
            }
            PlaybackDrag.BRIGHTNESS -> {
                val fraction = PlayerGestureRules.level(levelStart, delta, view.height)
                setWindowBrightness(fraction.coerceAtLeast(.02f))
                toastGesture("Brightness ${(fraction * 100).roundToInt()}%", timeout = 0)
            }
            PlaybackDrag.VOLUME -> {
                val fraction = PlayerGestureRules.level(levelStart, delta, view.height)
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                val level = (fraction * max).roundToInt()
                if (level != audio.getStreamVolume(AudioManager.STREAM_MUSIC)) {
                    runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0) }
                }
                toastGesture("Volume ${(audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f / max).roundToInt()}%", timeout = 0)
            }
        }
    }

    private fun finishDrag(kind: PlaybackDrag, commit: Boolean) {
        if (kind == PlaybackDrag.SEEK && gestureScrubbing) {
            gestureScrubbing = false
            player?.let {
                if (commit && it.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) it.seekTo(seekPreview)
                updateProgress(it)
            }
        }
        if (feedback.visibility == View.VISIBLE) main.postDelayed(clearFeedback, 350L)
        restartAutoHide()
    }

    private fun fastPlayback(start: Boolean) {
        val media = player ?: return
        if (start) {
            if (!media.isPlaying || heldSpeed != null || !media.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)) return
            heldSpeed = media.playbackParameters.speed
            media.setPlaybackSpeed(2f)
            toastGesture("2×", timeout = 0)
        } else {
            val previousSpeed = heldSpeed ?: return
            heldSpeed = null
            if (media.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)) media.setPlaybackSpeed(previousSpeed)
            main.post(clearFeedback)
            restartAutoHide()
        }
    }

    private val gestures by lazy {
        PlaybackGestures(context, { view.width }, { view.height },
            { !inPip && !locked && player?.playerError == null && !accessibility.isTouchExplorationEnabled },
            onTap = { touchTarget.performClick() }, onDoubleTap = ::previewDoubleSeek,
            onStart = ::startDrag, onDrag = ::moveDrag, onFinish = ::finishDrag,
            onZoom = { factor ->
                if (fitChoice == 2 || fitChoice == 3) applyFit(0)
                zoomFactor = PlayerGestureRules.scaled(zoomFactor, factor)
                setScale()
                toastGesture("Zoom ${(zoomFactor * 100).roundToInt()}%")
            }, onFast = ::fastPlayback, onInteraction = ::restartAutoHide)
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
        setTextColor(Color.WHITE)
        textSize = size.toFloat()
        setShadowLayer(dp(2).toFloat(), 0f, dp(1).toFloat(), Color.BLACK)
        if (strong) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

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
            imageTintList = ColorStateList.valueOf(if (primary) Color.BLACK else Color.WHITE)
            contentDescription = label
            minimumHeight = dp(48)
            minimumWidth = dp(48)
            setOnClickListener { onClick(); restartAutoHide() }
        }
}
