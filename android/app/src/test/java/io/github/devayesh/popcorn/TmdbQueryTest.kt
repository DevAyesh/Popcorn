package io.github.devayesh.popcorn

import org.junit.Assert.*
import org.junit.Test

class TmdbQueryTest {
    @Test fun acceptsBothFormatsButRejectsMultilineOrBrokenCredentials() {
        val sampleKey = "0123456789abcdef".repeat(2)
        val sampleReadToken = "eyJsample.payload.signature"
        assertEquals(sampleKey, TmdbQuery.key(" $sampleKey "))
        assertEquals(sampleReadToken, TmdbQuery.key("Bearer $sampleReadToken"))
        assertTrue(TmdbQuery.isBearer(sampleReadToken))
        assertNull(TmdbQuery.key("abc\ndef"))
    }

    @Test fun sendsCleanTitleAndYearRatherThanFileName() {
        assertEquals(TmdbQuery.Title("Dune Part Two", 2024),
            TmdbQuery.title("Dune.Part.Two.2024.2160p.WEB-DL.mkv", false))
        assertEquals(TmdbQuery.Title("Great Show", null),
            TmdbQuery.title("Great.Show.S01E02.1080p.mkv", true))
        assertEquals(TmdbQuery.Title("1917", null), TmdbQuery.title("1917.mkv", false))
    }
}
