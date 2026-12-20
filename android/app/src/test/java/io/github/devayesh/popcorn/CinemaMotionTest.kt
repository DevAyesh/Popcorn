package io.github.devayesh.popcorn

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaMotionTest {
    @Test fun lensAtAnIconReachesTheOppositeCornerInEitherOrientation() {
        assertEquals(500f, cinemaLensRadius(Offset(300f, 0f), 300f, 400f), .001f)
        assertEquals(500f, cinemaLensRadius(Offset(0f, 300f), 400f, 300f), .001f)
    }

    @Test fun offCenterLensCoversAllFourCorners() {
        val origin = Offset(379f, 24f)
        val radius = cinemaLensRadius(origin, 393f, 852f)
        for (x in listOf(0f, 393f)) for (y in listOf(0f, 852f)) {
            assertTrue(radius >= (Offset(x, y) - origin).getDistance() - .001f)
        }
    }
}
