package io.github.devayesh.popcorn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerGestureRulesTest {
    @Test fun deadzoneAndDiagonalMotionDoNotSelectAGesture() {
        assertNull(PlayerGestureRules.direction(3f, 6f, 8f, true))
        assertNull(PlayerGestureRules.direction(30f, -28f, 8f, false))
    }

    @Test fun dominantAxisAndStartingSideDefineIntent() {
        assertEquals(PlaybackDrag.SEEK, PlayerGestureRules.direction(-42f, 7f, 8f, true))
        assertEquals(PlaybackDrag.BRIGHTNESS, PlayerGestureRules.direction(7f, 42f, 8f, true))
        assertEquals(PlaybackDrag.VOLUME, PlayerGestureRules.direction(7f, -42f, 8f, false))
    }

    @Test fun seekClampsToDurationAndSupportsShortClips() {
        assertEquals(30_000L, PlayerGestureRules.seekTarget(20_000L, 40_000L, 250f, 1000))
        assertEquals(0L, PlayerGestureRules.seekTarget(20_000L, 400_000L, -1000f, 1000))
        assertEquals(40_000L, PlayerGestureRules.seekTarget(30_000L, 40_000L, 1000f, 1000))
        assertEquals(3000L, PlayerGestureRules.seekTarget(3000L, -1L, -20f, 1000))
    }

    @Test fun brightnessVolumeAndZoomStayWithinBounds() {
        assertEquals(1f, PlayerGestureRules.level(.5f, -400f, 500), .001f)
        assertEquals(0f, PlayerGestureRules.level(.5f, 400f, 500), .001f)
        assertEquals(3f, PlayerGestureRules.scaled(2f, 4f), .001f)
        assertEquals(1f, PlayerGestureRules.scaled(2f, .2f), .001f)
        assertEquals(2f, PlayerGestureRules.scaled(2f, Float.NaN), .001f)
    }
}
