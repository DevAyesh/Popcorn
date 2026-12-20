package io.github.devayesh.popcorn

import org.junit.Assert.*
import org.junit.Test

class TmdbRefreshPolicyTest {
    @Test fun digestRetainsTheExistingOnDiskIdentifierFormat() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            TmdbRefreshPolicy.digest("abc"))
    }

    @Test fun refreshesAtTheBoundaryAndAfterClockRollback() {
        val now = 2 * TmdbRefreshPolicy.FRESH_MS
        assertTrue(TmdbRefreshPolicy.fresh(now, now))
        assertTrue(TmdbRefreshPolicy.fresh(now - TmdbRefreshPolicy.FRESH_MS + 1, now))
        assertFalse(TmdbRefreshPolicy.fresh(now - TmdbRefreshPolicy.FRESH_MS, now))
        assertFalse(TmdbRefreshPolicy.fresh(now + 1, now))
    }

    @Test fun ignoresReleaseNoiseAndSeparatesRemakesAndMediaTypes() {
        val title = TmdbQuery.title("Dune.2021.1080p.mkv", false)
        assertEquals(TmdbRefreshPolicy.identity(false, title),
            TmdbRefreshPolicy.identity(false, TmdbQuery.title("Dune (2021).mp4", false)))
        assertNotEquals(TmdbRefreshPolicy.identity(false, title),
            TmdbRefreshPolicy.identity(false, TmdbQuery.Title("Dune", 1984)))
        assertNotEquals(TmdbRefreshPolicy.identity(false, title), TmdbRefreshPolicy.identity(true, title))
    }

    @Test fun keepsEpisodeRatingsInSeparateCacheEntries() {
        val title = TmdbQuery.Title("Night Shift", null)
        val first = TmdbRefreshPolicy.identity(true, title, TmdbQuery.Episode(1, 1))
        val second = TmdbRefreshPolicy.identity(true, title, TmdbQuery.Episode(1, 2))
        assertNotEquals(first, second)
        assertEquals("v2:tv::night shift:s1e2", second)
    }
}
