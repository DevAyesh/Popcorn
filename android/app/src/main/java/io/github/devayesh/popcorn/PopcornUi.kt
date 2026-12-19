package io.github.devayesh.popcorn

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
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
)

internal class PopcornUi(private val context: Context, val palette: Palette) {
    val dp = { n: Int -> (n * context.resources.displayMetrics.density + .5f).toInt() }
    fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    fun label(value: String, size: Int, color: Int = palette.kernel, heading: Boolean = false) =
        TextView(context).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            if (heading) typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        }

    private val light = palette == PopcornTokens.light
    private fun alpha(color: Int, opacity: Int) = ColorUtils.setAlphaComponent(color, opacity)
    private fun mix(color: Int, tint: Int, amount: Float) = ColorUtils.blendARGB(color, tint, amount)

    fun ambient(): Drawable {
        val pearl = mix(palette.velvet, palette.butter, .065f)
        val glow = mix(palette.velvet, palette.marquee, if (light) .028f else .045f)
        return GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(pearl, palette.velvet, glow))
    }

    // This frost is a translucent surface with a thin highlight, not live GPU blur.
    fun glass(radius: Int, dense: Boolean = false): GradientDrawable {
        val bright = if (light) Color.WHITE else mix(palette.curtain, palette.kernel, .10f)
        val bottom = if (light) mix(Color.WHITE, palette.seat, .35f) else palette.curtain
        return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(
            alpha(bright, if (dense) 252 else 228),
            alpha(bottom, if (dense) 245 else 207)
        )).apply {
            cornerRadius = dp(radius).toFloat()
            setStroke(dp(1), alpha(if (light) Color.WHITE else palette.kernel, if (light) 220 else 49))
        }
    }

    fun icon(@androidx.annotation.DrawableRes resource: Int, color: Int = palette.kernel) =
        ImageView(context).apply {
            setImageResource(resource)
            imageTintList = ColorStateList.valueOf(color)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

    private fun motionEnabled(): Boolean =
        if (Build.VERSION.SDK_INT >= 26) ValueAnimator.areAnimatorsEnabled()
        else Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f

    fun slidePage(view: View, direction: Int) {
        val enabled = motionEnabled()
        val trailing = if (view.layoutDirection == View.LAYOUT_DIRECTION_RTL) -1 else 1
        view.translationX = if (enabled) (dp(16) * direction * trailing).toFloat() else 0f
        view.alpha = if (enabled) 0.65f else 1f
        if (enabled) view.animate().translationX(0f).alpha(1f)
            .setDuration(180).setInterpolator(DecelerateInterpolator()).start()
    }

    fun motionCard() = object : LinearLayout(context) {
        override fun drawableStateChanged() {
            super.drawableStateChanged()
            // Let View handle taps, scroll cancellation, keyboard, and accessibility.
            if (!isLaidOut) return
            val previous = aim
            aim = if (isPressed && motionEnabled()) 0.965f else 1f
            if (aim == previous) return
            animate().cancel()
            if (motionEnabled()) animate().scaleX(aim).scaleY(aim)
                .setDuration(if (isPressed) 85 else 145)
                .setInterpolator(DecelerateInterpolator()).start()
            else {
                scaleX = 1f
                scaleY = 1f
            }
        }

        private var aim = 1f
    }.apply { orientation = LinearLayout.VERTICAL }

    fun dockTab(
        title: String, shortTitle: String, @androidx.annotation.DrawableRes resource: Int,
        current: Boolean, action: () -> Unit
    ) = row().apply {
        val foregroundColor = if (current) palette.velvet else palette.smoke
        gravity = Gravity.CENTER
        minimumHeight = dp(48)
        isFocusable = true
        isClickable = true
        isSelected = current
        contentDescription = "$title tab"
        background = ripple(26, if (current) palette.kernel else Color.TRANSPARENT)
        addView(icon(resource, foregroundColor), LinearLayout.LayoutParams(dp(23), dp(23)))
        if (current) addView(label(shortTitle, 13, foregroundColor).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(5) })
        setOnClickListener { action() }
    }

    fun surface(color: Int, radius: Int, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (stroke != 0) setStroke(dp(1), stroke)
    }

    fun ripple(radius: Int, color: Int = Color.TRANSPARENT) = RippleDrawable(
        ColorStateList.valueOf((palette.kernel and 0x00FFFFFF) or 0x33000000),
        surface(color, radius),
        surface(Color.WHITE, radius)
    )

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
            setPadding(dp(10), 0, dp(10), 0)
            stateListAnimator = null
            background = if (primary || active) ripple(24, if (primary) palette.butter else palette.seat)
                else RippleDrawable(ColorStateList.valueOf(alpha(palette.kernel, 34)), glass(24), surface(Color.WHITE, 24))
            setTextColor(if (primary) Color.WHITE else palette.kernel)
            setOnClickListener { action() }
        }

    fun panel(radius: Int = 18) = column().apply {
        background = glass(radius)
        setPadding(dp(16), dp(16), dp(16), dp(16))
    }

    fun artwork(
        title: String, sub: String, hero: Boolean, loadPreview: ((ImageView) -> Unit)? = null,
        loadPoster: ((ImageView) -> Unit)? = null
    ) = FrameLayout(context).apply {
        background = surface(PopcornTokens.dark.velvet, if (hero) 18 else 10)
        clipToOutline = true
        addView(ArtworkView(context, title), FrameLayout.LayoutParams(-1, -1))
        for (load in listOfNotNull(loadPreview, loadPoster)) addView(ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            load(this)
        }, FrameLayout.LayoutParams(-1, -1))
        val info = column().apply {
            setPadding(dp(12), dp(16), dp(12), dp(10))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.TRANSPARENT, 0xDC101011.toInt())
            )
            if (hero) addView(label(sub, 12, PopcornTokens.dark.marquee, true))
            addView(label(title, if (hero) 32 else 20, PopcornTokens.dark.kernel, true).apply {
                maxLines = if (hero) 2 else 3
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        addView(info, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
    }

    fun cardArtwork(
        title: String, type: String, wide: Boolean,
        loadPreview: (ImageView) -> Unit, loadPoster: (ImageView) -> Unit
    ) = object : FrameLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = View.MeasureSpec.getSize(widthMeasureSpec)
            val ratio = if (wide) 9f / 16f else 1.32f
            super.onMeasure(widthMeasureSpec,
                View.MeasureSpec.makeMeasureSpec((width * ratio).toInt(), View.MeasureSpec.EXACTLY))
        }
    }.apply {
        background = surface(PopcornTokens.dark.velvet, 14)
        clipToOutline = true
        addView(ArtworkView(context, title), FrameLayout.LayoutParams(-1, -1))
        for (loader in listOf(loadPreview, loadPoster)) {
            addView(ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                loader(this)
            }, FrameLayout.LayoutParams(-1, -1))
        }
        addView(label(type, 11, Color.WHITE, heading = true).apply {
            background = surface(0xED151419.toInt(), 12)
            setPadding(dp(8), dp(3), dp(8), dp(3))
        }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
            marginStart = dp(8)
            topMargin = dp(8)
        })
    }

    private class ArtworkView(context: Context, title: String) : View(context) {
        private val index = (title.lowercase(java.util.Locale.ROOT).hashCode() and Int.MAX_VALUE) % PopcornTokens.art.size
        private val colors = PopcornTokens.art[index]
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private lateinit var upper: Shader
        private lateinit var lower: Shader

        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            if (w == 0 || h == 0) return
            upper = RadialGradient(w * .76f, h * .24f, minOf(w, h) * .66f, colors[0],
                colors[0] and 0x00FFFFFF, Shader.TileMode.CLAMP)
            lower = RadialGradient(w * .1f, h * .91f, minOf(w, h) * .7f, colors[1],
                colors[1] and 0x00FFFFFF, Shader.TileMode.CLAMP)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (!::upper.isInitialized) return
            canvas.drawColor(colors[2])
            paint.style = Paint.Style.FILL
            paint.shader = upper
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
            paint.shader = lower
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
            paint.shader = null
            val span = minOf(width, height).toFloat()
            paint.color = 0x30F0EEE9
            if (index % 2 == 0) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 1.5f
                for (i in 1..7) canvas.drawCircle(width * .67f, height * .35f, span * .072f * i, paint)
            } else {
                canvas.drawCircle(width * .66f, height * .36f, span * .21f, paint)
                paint.strokeWidth = 2f
                for (i in 1..5) canvas.drawLine(0f, height * (.43f + i * .06f),
                    width.toFloat(), height * (.43f + i * .06f), paint)
            }
        }
    }
}
