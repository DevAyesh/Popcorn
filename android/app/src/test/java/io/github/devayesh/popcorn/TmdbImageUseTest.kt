package io.github.devayesh.popcorn

import org.junit.Assert.*
import org.junit.Test

class TmdbImageUseTest {
    @Test fun posterAndBannerDoNotDecodeUnneededImage() {
        val poster = TmdbImageUse.Poster.images({ "poster" }, { error("Unexpected backdrop request") })
        assertEquals(TmdbImages("poster", null), poster)
        val banner = TmdbImageUse.Banner.images({ error("Unexpected poster request") }, { "backdrop" })
        assertEquals(TmdbImages(null, "backdrop"), banner)
    }

    @Test fun scopesRetainFallbackAndFullDetailData() {
        assertEquals(TmdbImages(null, "backdrop"), TmdbImageUse.Poster.images({ null }, { "backdrop" }))
        assertEquals(TmdbImages("poster", null), TmdbImageUse.Banner.images({ "poster" }, { null }))
        assertEquals(TmdbImages("poster", "backdrop"), TmdbImageUse.Full.images({ "poster" }, { "backdrop" }))
        assertFalse(TmdbImageUse.Poster.detailQuery.contains("append_to_response"))
        assertFalse(TmdbImageUse.Banner.detailQuery.contains("append_to_response"))
        assertTrue(TmdbImageUse.Full.detailQuery.endsWith("external_ids,credits"))
        assertTrue(TmdbImageUse.CompactEpisode.fromSeason)
        assertFalse(TmdbImageUse.CompactEpisode.detailQuery.contains("append_to_response"))
        assertEquals(5, TmdbImageUse.entries.map { it.suffix }.distinct().size)
    }
}
