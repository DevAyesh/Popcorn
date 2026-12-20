package io.github.devayesh.popcorn

import android.content.Context
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs

/** Locks a gesture to the first deliberate axis. No player seek is committed before UP. */
internal class PlaybackGestures(
    context: Context,
    private val width: () -> Int,
    private val height: () -> Int,
    private val enabled: () -> Boolean,
    private val onTap: () -> Boolean,
    private val onDoubleTap: (Boolean, Float, Float) -> Unit,
    private val onStart: (PlaybackDrag) -> Unit,
    private val onDrag: (PlaybackDrag, Float) -> Unit,
    private val onFinish: (PlaybackDrag, Boolean) -> Unit,
    private val onZoom: (Float) -> Unit,
    private val onFast: (Boolean) -> Unit,
    private val onInteraction: () -> Unit,
) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var downX = 0f
    private var downY = 0f
    private var axis: PlaybackDrag? = null
    private var handledDoubleTap = false
    private var multiTouch = false
    private var holding = false
    private var tracking = false
    private val scale = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector) = multiTouch && enabled()
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            onZoom(detector.scaleFactor)
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    private val tap = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapConfirmed(e: MotionEvent) = enabled() && onTap()
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (!enabled()) return false
            handledDoubleTap = true
            onDoubleTap(e.x >= width() / 2f, e.x, e.y)
            return true
        }
        override fun onLongPress(e: MotionEvent) {
            if (enabled() && tracking && !multiTouch && axis == null && !handledDoubleTap) {
                holding = true
                onFast(true)
            }
        }
    })

    fun touch(view: View, event: MotionEvent): Boolean {
        if (!enabled()) {
            cancel()
            return false
        }

        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            cancelGesture(commit = false)
            // Leave the bottom gesture region and side Back gesture edges to the OS.
            val edge = slop * 2
            if (event.x < edge || event.x > width() - edge || event.y > height() - edge) return false
            tracking = true
            handledDoubleTap = false
            multiTouch = false
            downX = event.x
            downY = event.y
            onInteraction()
        }
        if (!tracking) return false

        if (action == MotionEvent.ACTION_POINTER_DOWN && !multiTouch) {
            cancelGesture(commit = false)
            multiTouch = true
            cancelTap(event)
        }
        scale.onTouchEvent(event)

        if (!multiTouch) {
            if (action == MotionEvent.ACTION_MOVE && !handledDoubleTap) {
                val dx = event.x - downX
                val dy = event.y - downY
                if (!holding && axis == null) {
                    val next = PlayerGestureRules.direction(dx, dy, slop, downX < width() / 2f)
                    if (next != null) {
                        cancelTap(event)
                        axis = next
                        onStart(next)
                    }
                }
                axis?.let { onDrag(it, if (it == PlaybackDrag.SEEK) dx else dy) }
                if (holding && maxOf(abs(dx), abs(dy)) > slop * 2) {
                    onFast(false)
                    holding = false
                    cancelTap(event)
                }
            }
            if (axis == null && action != MotionEvent.ACTION_CANCEL) tap.onTouchEvent(event)
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (action == MotionEvent.ACTION_CANCEL) cancelTap(event)
            cancelGesture(commit = action == MotionEvent.ACTION_UP)
            tracking = false
            multiTouch = false
            view.parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }

    fun cancel() {
        if (tracking) {
            val now = android.os.SystemClock.uptimeMillis()
            val event = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, downX, downY, 0)
            cancelTap(event)
            scale.onTouchEvent(event)
            event.recycle()
        }
        cancelGesture(commit = false)
        tracking = false
        multiTouch = false
    }

    private fun cancelTap(source: MotionEvent) {
        val cancel = MotionEvent.obtain(source)
        cancel.action = MotionEvent.ACTION_CANCEL
        tap.onTouchEvent(cancel)
        cancel.recycle()
    }

    private fun cancelGesture(commit: Boolean) {
        axis?.let { onFinish(it, commit) }
        axis = null
        if (holding) onFast(false)
        holding = false
    }
}
