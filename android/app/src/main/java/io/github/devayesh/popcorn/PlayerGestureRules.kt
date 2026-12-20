package io.github.devayesh.popcorn

import kotlin.math.abs
import kotlin.math.roundToLong

internal enum class PlaybackDrag { SEEK, BRIGHTNESS, VOLUME }

internal object PlayerGestureRules {
    const val SEEK_INCREMENT_MS = 10_000L
    const val MAX_SWIPE_MS = 90_000L
    const val MIN_ZOOM = 1f
    const val MAX_ZOOM = 3f

    fun direction(dx: Float, dy: Float, slop: Float, leftHalf: Boolean): PlaybackDrag? {
        if (abs(dx) < slop && abs(dy) < slop) return null
        return when {
            abs(dx) > abs(dy) * 1.2f -> PlaybackDrag.SEEK
            abs(dy) > abs(dx) * 1.2f -> if (leftHalf) PlaybackDrag.BRIGHTNESS else PlaybackDrag.VOLUME
            else -> null
        }
    }

    fun seekTarget(start: Long, duration: Long, dx: Float, width: Int): Long {
        if (duration <= 0 || width <= 0) return start.coerceAtLeast(0)
        val range = minOf(duration, MAX_SWIPE_MS)
        return (start + (dx / width * range).roundToLong()).coerceIn(0, duration)
    }

    fun level(start: Float, dy: Float, height: Int): Float =
        if (height <= 0) start.coerceIn(0f, 1f) else (start - dy / (height * .65f)).coerceIn(0f, 1f)

    fun scaled(current: Float, factor: Float): Float =
        if (factor.isFinite() && factor > 0f) (current * factor).coerceIn(MIN_ZOOM, MAX_ZOOM) else current
}
