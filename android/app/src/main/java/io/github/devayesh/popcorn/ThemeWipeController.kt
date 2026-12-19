package io.github.devayesh.popcorn

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Shader
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import androidx.annotation.MainThread
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * One Compose tree remains live underneath the old frame. This overlay is
 * decorative, never receives input, and never writes its pixels to disk.
 */
internal class ThemeWipeController(
    private val host: FrameLayout,
    private val motionAllowed: () -> Boolean,
) {
    private data class Wipe(val view: ThemeWipeView, val finished: (() -> Unit)?) {
        var animator: ValueAnimator? = null
    }

    private var active: Wipe? = null

    /**
     * Origin is in window coordinates, the same coordinate space Compose's
     * positionInWindow uses. A null origin opts out of capturing sensitive UI.
     */
    @MainThread
    fun reveal(originInWindow: PointF?, apply: () -> Unit, onFinished: (() -> Unit)? = null) {
        val origin = originInWindow?.takeIf { it.x.isFinite() && it.y.isFinite() }
        val w = host.width
        val h = host.height
        if (origin == null || !motionAllowed() || !host.isAttachedToWindow || w < 2 || h < 2) {
            stop(notify = false)
            apply()
            onFinished?.invoke()
            return
        }

        // If the previous wipe is visible, capture the currently visible
        // composite (not its first frame) before replacing that overlay.
        val snapshot = capture(w, h)
        stop(notify = false)
        if (snapshot == null) {
            apply()
            onFinished?.invoke()
            return
        }

        val loc = IntArray(2)
        host.getLocationInWindow(loc)
        val anchorX = (origin.x - loc[0]).coerceIn(0f, w.toFloat())
        val anchorY = (origin.y - loc[1]).coerceIn(0f, h.toFloat())
        val overlay = ThemeWipeView(host, snapshot, w, h, anchorX, anchorY)
        val run = Wipe(overlay, onFinished)
        active = run
        overlay.onLayoutChangeListener = {
            if (active === run) stop(notify = true)
        }
        host.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        try {
            apply()
        } catch (error: Exception) {
            stop(notify = false)
            throw error
        }

        // Let the replacement theme compose before the old frame opens.
        overlay.postOnAnimation {
            if (active !== run) return@postOnAnimation
            if (!motionAllowed()) {
                stop(notify = true)
                return@postOnAnimation
            }
            run.animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = SignatureTiming.ThemeMillis.toLong()
                interpolator = PathInterpolator(0.20f, 0f, 0.22f, 1f)
                addUpdateListener { overlay.progress = it.animatedValue as Float }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (active === run) stop(notify = true)
                    }
                })
            }.also { it.start() }
        }
    }

    @MainThread
    fun close() = stop(notify = true)

    private fun stop(notify: Boolean) {
        val run = active ?: return
        active = null
        run.animator?.removeAllListeners()
        run.animator?.removeAllUpdateListeners()
        run.animator?.cancel()
        host.removeView(run.view)
        run.view.clearSnapshot()
        if (notify) run.finished?.invoke()
    }

    private fun capture(width: Int, height: Int): Bitmap? {
        val scale = minOf(1.0, sqrt(MAX_SNAPSHOT_PIXELS / (width.toDouble() * height)),
            MAX_SNAPSHOT_EDGE / maxOf(width, height).toDouble())
        val pixelWidth = (width * scale).roundToInt().coerceAtLeast(1)
        val pixelHeight = (height * scale).roundToInt().coerceAtLeast(1)
        val bitmap = try {
            Bitmap.createBitmap(pixelWidth, pixelHeight, Bitmap.Config.ARGB_8888)
        } catch (_: OutOfMemoryError) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        }
        return try {
            val canvas = Canvas(bitmap)
            canvas.scale(pixelWidth.toFloat() / width, pixelHeight.toFloat() / height)
            host.draw(canvas)
            bitmap
        } catch (_: RuntimeException) {
            // E.g. Android refuses software capture of a hardware-only bitmap.
            bitmap.recycle()
            null
        } catch (_: OutOfMemoryError) {
            bitmap.recycle()
            null
        }
    }

    private class ThemeWipeView(
        host: FrameLayout,
        bitmap: Bitmap,
        private val capturedWidth: Int,
        private val capturedHeight: Int,
        private val centerX: Float,
        private val centerY: Float,
    ) : View(host.context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val outside = Path()
        private val endRadius = ceil(hypot(maxOf(centerX, capturedWidth - centerX).toDouble(),
            maxOf(centerY, capturedHeight - centerY).toDouble())).toFloat() + 1f
        var onLayoutChangeListener: (() -> Unit)? = null
        var progress = 0f
            set(value) {
                field = value
                invalidate()
            }

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            paint.shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply {
                    setScale(capturedWidth.toFloat() / bitmap.width, capturedHeight.toFloat() / bitmap.height)
                })
            }
        }

        override fun onDraw(canvas: Canvas) {
            if (paint.shader == null) return
            if (progress <= 0f) {
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
                return
            }
            // Even-odd fill paints the old frame everywhere except the new
            // theme's growing circle. The shader keeps the edge antialiased.
            outside.rewind()
            outside.fillType = Path.FillType.EVEN_ODD
            outside.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
            outside.addCircle(centerX, centerY, endRadius * progress, Path.Direction.CW)
            canvas.drawPath(outside, paint)
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w != capturedWidth || h != capturedHeight) post { onLayoutChangeListener?.invoke() }
        }

        fun clearSnapshot() {
            onLayoutChangeListener = null
            // Drop the only shader reference. Don't recycle a bitmap while a
            // submitted hardware RenderThread frame can still reference it.
            paint.shader = null
        }
    }

    private companion object {
        const val MAX_SNAPSHOT_PIXELS = 1_200_000.0
        const val MAX_SNAPSHOT_EDGE = 1720
    }
}
