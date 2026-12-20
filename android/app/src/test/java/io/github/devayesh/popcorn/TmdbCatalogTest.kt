package io.github.devayesh.popcorn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLEncoder

class TmdbCatalogTest {
    private val tv = TmdbCatalog.Kind.Tv
    private val movie = TmdbCatalog.Kind.Movie
    private fun url(value: String) = URLEncoder.encode(value, "UTF-8")

    @Test
    fun tvSearchUsesOnlyCleanedTitleAndOriginalAirYear() {
        assertEquals("search/tv?query=Arcane&include_adult=false&language=en-US&first_air_date_year=2021",
            TmdbCatalog.searchPath(tv, TmdbQuery.Title("Arcane", 2021), ::url))
        assertEquals("search/movie?query=1917&include_adult=false&language=en-US",
            TmdbCatalog.searchPath(movie, TmdbQuery.Title("1917", null), ::url))
    }

    @Test
    fun exactMatchUsesOriginalNameAndYearNotSearchResultOrder() {
        val apiResults = listOf(
            TmdbCatalog.Candidate(77, "Arcane", "Arcane", 2019),
            TmdbCatalog.Candidate(88, "Arcane Special", "Arcane Special", 2021),
            TmdbCatalog.Candidate(12, "Animated series", "Arcane", 2021),
        )
        assertEquals(12, TmdbCatalog.exact(TmdbQuery.Title("arcane", 2021), apiResults).single().id)
        assertEquals(setOf(12, 77),
            TmdbCatalog.exact(TmdbQuery.Title("Arcane", null), apiResults).map { it.id }.toSet())
        assertTrue(TmdbCatalog.exact(TmdbQuery.Title("Unknown", null), apiResults).isEmpty())
    }

    @Test
    fun resolvedRoutesAreIsolatedAcrossSeasonAndEpisode() {
        val series = TmdbCatalog.Target(tv)
        val season1 = TmdbCatalog.Target(tv, 1)
        val episode1 = TmdbCatalog.Target(tv, 1, 1)
        val episode2 = TmdbCatalog.Target(tv, 2, 1)
        assertEquals("tv/123", series.path(123))
        assertEquals("tv/123/season/1", season1.path(123))
        assertEquals("tv/123/season/1/episode/1", episode1.path(123))
        assertEquals("tv/123/season/2/episode/1", episode2.path(123))
        assertEquals("movie/123", TmdbCatalog.Target(movie).path(123))
        assertEquals("v3:en-US:tv:123:season:1:episode:1", episode1.cacheKey(123))
        assertNotEquals(episode1.cacheKey(123), episode2.cacheKey(123))
        assertNotEquals(episode1.cacheKey(123), episode1.cacheKey(456))
        assertNotEquals(series.cacheKey(123), season1.cacheKey(123))
    }

    @Test
    fun wrongSeriesSeasonAndEpisodeResponsesAreNotAccepted() {
        assertFalse(TmdbCatalog.Target(tv).matches(11, 12, -1, -1))
        assertFalse(TmdbCatalog.Target(tv, 2).matches(11, 33, 1, -1))
        assertFalse(TmdbCatalog.Target(tv, 2, 1).matches(11, 44, 1, 1))
        assertFalse(TmdbCatalog.Target(tv, 2, 1).matches(11, 44, 2, 2))
        assertTrue(TmdbCatalog.Target(tv, 2, 1).matches(11, 44, 2, 1))
        assertTrue(TmdbCatalog.Target(tv, 0, 1).matches(11, 45, 0, 1))
    }

    @Test
    fun localAliasesSeparateIdenticalFilenamesAndHideScopeText() {
        val first = TmdbRefreshPolicy.aliasKey(tv, "tv-dir:provider+folder123")
        val second = TmdbRefreshPolicy.aliasKey(tv, "tv-dir:provider+folder789")
        assertTrue(first.startsWith("v3:alias:en-US:tv:"))
        assertFalse(first.contains("provider"))
        assertNotEquals(first, second)
        assertNotEquals(first, TmdbRefreshPolicy.aliasKey(movie, "tv-dir:provider+folder123"))
        assertEquals(first, TmdbRefreshPolicy.aliasKey(tv, "tv-dir:provider+folder123"))
    }

    @Test
    fun rateLimitDelayUsesRetryAfterWithoutUnboundedWait() {
        assertEquals(30_000L, TmdbRefreshPolicy.retryDelay("30", 0))
        assertEquals(3_600_000L, TmdbRefreshPolicy.retryDelay("999999", 0))
        assertEquals(TmdbRefreshPolicy.RETRY_MS, TmdbRefreshPolicy.retryDelay(null, 0))
        assertEquals(45_000L, TmdbRefreshPolicy.retryDelay("Thu, 01 Jan 1970 00:00:45 GMT", 0))
    }
}
