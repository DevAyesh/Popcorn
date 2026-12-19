package io.github.devayesh.popcorn

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils

internal data class Palette(
    val velvet: Int, val curtain: Int, val seat: Int, val butter: Int, val kernel: Int,
    val smoke: Int, val dim: Int, val marquee: Int, val success: Int, val danger: Int
) {
    val background get() = velvet
    val surface get() = curtain
    val elevated get() = seat
    val selectedSurface get() = ColorUtils.blendARGB(curtain, butter, .11f)
    val primaryText get() = kernel
    val secondaryText get() = smoke
    val disabledText get() = dim
    val accent get() = butter
    // Brand red remains unchanged; use readable variants for small text and filled actions.
    val accentText get() = if (ColorUtils.calculateLuminance(background) < .5) 0xFFFF838A.toInt() else 0xFFA71728.toInt()
    val actionFill get() = if (ColorUtils.calculateLuminance(background) < .5) 0xFFBF2634.toInt() else butter
    val onAccent get() = Color.WHITE
    val border get() = ColorUtils.blendARGB(curtain, kernel, .17f)
    val divider get() = ColorUtils.blendARGB(curtain, kernel, .11f)
    val progress get() = butter
    val warning get() = if (ColorUtils.calculateLuminance(background) < .5) marquee else 0xFF715209.toInt()
    val artScrim get() = 0xCC101011.toInt()
    val onArt get() = 0xFFF0EEE9.toInt()
    val playerControl get() = 0xEE101011.toInt()
}

internal class PopcornUi(private val context: Context, val palette: Palette) {
    val dp = { n: Int -> (n * context.resources.displayMetrics.density + .5f).toInt() }
    fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    fun label(value: String, size: Int, color: Int = palette.primaryText, heading: Boolean = false) =
        TextView(context).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            typeface = Typeface.create(if (heading) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
            setLineSpacing(dp(2).toFloat(), 1f)
        }

    fun surface(color: Int, radius: Int, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (stroke != 0) setStroke(dp(1), stroke)
    }

    fun ripple(radius: Int, color: Int = Color.TRANSPARENT) = RippleDrawable(
        ColorStateList.valueOf(ColorUtils.setAlphaComponent(palette.kernel, 32)),
        surface(color, radius), surface(Color.WHITE, radius)
    )

    fun icon(@androidx.annotation.DrawableRes resource: Int, color: Int = palette.kernel) =
        ImageView(context).apply {
            setImageResource(resource)
            imageTintList = ColorStateList.valueOf(color)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

    fun iconButton(@androidx.annotation.DrawableRes resource: Int, description: String, action: () -> Unit) =
        android.widget.ImageButton(context).apply {
            setImageResource(resource)
            imageTintList = ColorStateList.valueOf(palette.primaryText)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(12), dp(12), dp(12), dp(12))
            minimumHeight = dp(48)
            minimumWidth = dp(48)
            background = ripple(12)
            contentDescription = description
            setOnClickListener { action() }
        }

    fun button(value: String, primary: Boolean = false, active: Boolean = false, action: () -> Unit) =
        Button(context).apply {
            text = value
            textSize = 14f
            isAllCaps = false
            isSelected = active
            minHeight = dp(48)
            minimumHeight = dp(48)
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(14), dp(7), dp(14), dp(7))
            stateListAnimator = null
            background = ripple(12, if (primary) palette.actionFill else if (active) palette.selectedSurface else palette.elevated)
            setTextColor(ColorStateList(
                arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                intArrayOf(palette.disabledText, if (primary) palette.onAccent else if (active) palette.accentText else palette.kernel)))
            setOnClickListener { action() }
        }

    fun panel(radius: Int = 14) = column().apply {
        background = surface(palette.surface, radius)
        setPadding(dp(16), dp(16), dp(16), dp(16))
    }

    fun divider() = View(context).apply { setBackgroundColor(palette.divider) }
    fun selectedTab(title: String, resource: Int, filled: Int, current: Boolean, action: () -> Unit) =
        column().apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(58)
            isFocusable = true
            isSelected = current
            contentDescription = "$title tab"
            val tint = if (current) palette.accentText else palette.secondaryText
            background = ripple(0, if (current) palette.selectedSurface else palette.surface)
            addView(icon(if (current) filled else resource, tint), LinearLayout.LayoutParams(dp(22), dp(22)))
            addView(label(title, 12, tint, current).apply {
                gravity = Gravity.CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                maxLines = 2
            })
            setOnClickListener { action() }
        }

    fun motionEnabled(): Boolean =
        if (Build.VERSION.SDK_INT >= 26) ValueAnimator.areAnimatorsEnabled()
        else Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f

    fun slidePage(view: View, direction: Int) = enter(view, dp(12) * direction * if (view.layoutDirection == View.LAYOUT_DIRECTION_RTL) -1 else 1, 0, 210)
    fun enter(view: View, dx: Int = 0, dy: Int = dp(12), duration: Long = 300) {
        view.animate().cancel()
        if (!motionEnabled()) {
            view.alpha = 1f
            view.translationX = 0f
            view.translationY = 0f
            return
        }
        view.alpha = .55f
        view.translationX = dx.toFloat()
        view.translationY = dy.toFloat()
        view.animate().alpha(1f).translationX(0f).translationY(0f).setDuration(duration)
            .setInterpolator(DecelerateInterpolator()).start()
    }

    fun motionCard() = object : LinearLayout(context) {
        private var target = 1f
        override fun drawableStateChanged() {
            super.drawableStateChanged()
            if (!isLaidOut) return
            val next = if (isPressed && motionEnabled()) .975f else 1f
            if (next == target) return
            target = next
            animate().cancel()
            animate().scaleX(next).scaleY(next).setDuration(if (next < 1f) 90 else 145).start()
        }
        override fun onDetachedFromWindow() {
            animate().cancel()
            target = 1f
            scaleX = 1f
            scaleY = 1f
            super.onDetachedFromWindow()
        }
    }.apply { orientation = LinearLayout.VERTICAL }

    fun cardArtwork(
        title: String, type: String, wide: Boolean,
        loadPreview: (ImageView) -> Unit, loadPoster: (ImageView) -> Unit
    ) = object : FrameLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(
                (width * if (wide) 9f / 16f else 1.5f).toInt(), MeasureSpec.EXACTLY))
        }
    }.apply {
        background = surface(palette.elevated, 10)
        clipToOutline = true
        val fallback = if (type == "Episode" || type == "TV series") R.drawable.nav_shows else R.drawable.nav_movies
        addView(icon(fallback, palette.secondaryText), FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER))
        for (loader in listOf(loadPreview, loadPoster)) {
            addView(ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                loader(this)
            }, FrameLayout.LayoutParams(-1, -1))
        }
    }

    fun artwork(
        title: String, sub: String, hero: Boolean, loadPreview: ((ImageView) -> Unit)? = null,
        loadPoster: ((ImageView) -> Unit)? = null
    ) = FrameLayout(context).apply {
        background = surface(palette.elevated, if (hero) 14 else 10)
        clipToOutline = true
        val picture = cardArtwork(title, sub, true, { loadPreview?.invoke(it) }, { loadPoster?.invoke(it) })
        addView(picture, FrameLayout.LayoutParams(-1, -1))
        if (sub.isNotBlank()) addView(label(sub, 11, palette.onArt, true).apply {
            background = surface(palette.artScrim, 8)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
            topMargin = dp(12)
            marginStart = dp(12)
        })
    }

    fun progress(fraction: Float) = android.widget.ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 1000
        progress = (fraction.coerceIn(0f, 1f) * max).toInt()
        progressTintList = ColorStateList.valueOf(palette.progress)
        progressBackgroundTintList = ColorStateList.valueOf(palette.elevated)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
}
