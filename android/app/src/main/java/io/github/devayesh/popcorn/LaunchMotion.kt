package io.github.devayesh.popcorn

import android.animation.ValueAnimator
import android.graphics.Typeface
import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.animation.doOnEnd
import androidx.core.view.doOnPreDraw
import kotlin.math.ceil

/** Brief first-frame brand treatment. Scanning and rendering continue behind it. */
internal fun addLaunchReveal(host: FrameLayout, ui: PopcornUi) {
    val context = host.context
    val name = context.getString(R.string.app_name)
    val type = ui.label("", 28, PopcornTokens.dark.kernel).apply {
        typeface = Typeface.MONOSPACE
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        letterSpacing = .015f
    }
    val caret = "▏"
    val titleWidth = ceil(type.paint.measureText(name + caret)).toInt() + ui.dp(8)
    fun typeTo(count: Int) {
        val fragment = name.take(count)
        type.text = if (count == name.length) fragment else SpannableString(fragment + caret).apply {
            setSpan(ForegroundColorSpan(PopcornTokens.dark.marquee), fragment.length, length,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    typeTo(0)

    val backdrop = FrameLayout(context).apply {
        setBackgroundColor(PopcornTokens.dark.velvet)
        isClickable = true
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val lockup = ui.column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(ImageView(context).apply { setImageResource(R.drawable.popcorn_logo) },
                LinearLayout.LayoutParams(ui.dp(140), ui.dp(140)))
            addView(type, LinearLayout.LayoutParams(titleWidth, -2).apply { topMargin = ui.dp(8) })
        }
        addView(lockup, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
    }
    host.addView(backdrop, FrameLayout.LayoutParams(-1, -1))
    backdrop.doOnPreDraw {
        if (!ui.motionEnabled()) {
            host.removeView(backdrop)
        } else {
            ValueAnimator.ofInt(0, name.length).apply {
                duration = 380
                interpolator = LinearInterpolator()
                addUpdateListener { typeTo(it.animatedValue as Int) }
                doOnEnd {
                    backdrop.animate().alpha(0f).setStartDelay(85).setDuration(160)
                        .setInterpolator(DecelerateInterpolator())
                        .withEndAction { host.removeView(backdrop) }.start()
                }
                start()
            }
        }
    }
}
