package io.github.devayesh.popcorn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TabSwipeTest {
    @Test fun leftAndRightSelectOnlyAdjacentTabs() {
        assertEquals(2, adjacentTabAfterSwipe(1, 4, -170f, 15f, 90f))
        assertEquals(0, adjacentTabAfterSwipe(1, 4, 170f, -15f, 90f))
        assertNull(adjacentTabAfterSwipe(0, 4, 170f, 0f, 90f))
        assertNull(adjacentTabAfterSwipe(3, 4, -170f, 0f, 90f))
    }

    @Test fun shortVerticalOrDiagonalMotionDoesNotNavigate() {
        assertNull(adjacentTabAfterSwipe(1, 4, -70f, 0f, 90f))
        assertNull(adjacentTabAfterSwipe(1, 4, -120f, 260f, 90f))
        assertNull(adjacentTabAfterSwipe(1, 4, -120f, -105f, 90f))
    }
}
