package io.github.devayesh.popcorn

import org.junit.Assert.*
import org.junit.Test

class VideoThumbnailWorkTest {
    @Test fun demandAboveOldCapacityIsNotDroppedAndVisibleWins() {
        val work = VideoThumbnailWork<Int, String>()
        val delivered = mutableListOf<Int>()
        for (key in 0..30) work.subscribe(key, ThumbnailPriority.PREFETCH) { delivered += key }
        work.subscribe(31, ThumbnailPriority.VISIBLE) { delivered += 31 }
        assertEquals(32, work.pendingCount)
        val visible = work.next()!!
        assertEquals(31, visible.key)
        assertNull(work.next())
        work.finish(visible.key, "frame")
        repeat(31) {
            val next = work.next()!!
            assertEquals(it, next.key)
            work.finish(next.key, "frame")
        }
        assertEquals(listOf(31) + (0..30).toList(), delivered)
        assertNull(work.next())
    }

    @Test fun oneSubscriptionCantCancelAnotherVisibleSubscriber() {
        val work = VideoThumbnailWork<String, String>()
        val delivered = mutableListOf<String?>()
        val a = work.subscribe("clip", ThumbnailPriority.PREFETCH) { fail("stale callback") }
        val b = work.subscribe("clip", ThumbnailPriority.VISIBLE, delivered::add)
        assertFalse(a.second)
        assertTrue(b.second)
        val active = work.next()!!
        assertTrue(work.cancel("clip", a.first))
        assertTrue(active.wanted.get())
        work.finish("clip", "frame")
        assertEquals(listOf("frame"), delivered)
    }

    @Test fun cancellationRemovesPendingMediaAndCanSkipNativeWork() {
        val work = VideoThumbnailWork<String, String>()
        val current = work.subscribe("current", ThumbnailPriority.VISIBLE) { fail("stale callback") }
        val prev = work.subscribe("prev", ThumbnailPriority.VISIBLE) { fail("stale callback") }
        val active = work.next()!!
        assertTrue(work.cancel("prev", prev.first))
        assertTrue(work.cancel("current", current.first))
        assertFalse(active.wanted.get())
        assertFalse(work.finish("current", "stale"))
        assertNull(work.next())
    }

    @Test fun skipRacingAReappearanceDoesNotLoseDemand() {
        val work = VideoThumbnailWork<String, String>()
        val previous = work.subscribe("clip", ThumbnailPriority.PREFETCH) { fail("stale callback") }
        val active = work.next()!!
        assertTrue(work.cancel("clip", previous.first))
        assertFalse(active.wanted.get())
        val delivered = mutableListOf<String?>()
        work.subscribe("clip", ThumbnailPriority.VISIBLE, delivered::add)
        assertTrue(active.wanted.get())
        assertFalse(work.finish("clip", null, skipped = true))
        assertEquals("clip", work.next()?.key)
        assertTrue(work.finish("clip", "frame"))
        assertEquals(listOf("frame"), delivered)
    }
}
