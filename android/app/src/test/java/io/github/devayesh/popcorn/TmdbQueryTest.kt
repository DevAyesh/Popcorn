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

    @Test fun recognizesEpisodeNumbersAndRejectsUnrelatedTokens() {
        assertEquals(TmdbQuery.Episode(1, 2), TmdbQuery.episodeOf("Night.Shift.S01E02.mkv"))
        assertEquals(TmdbQuery.Episode(2, 105), TmdbQuery.episodeOf("Night Shift - 2x105.mp4"))
        assertNull(TmdbQuery.episodeOf("Night Shift 1080p.mp4"))
    }

    @Test fun rejectsUnvotedScoresAndUnsafeExternalIds() {
        assertEquals(8.4, TmdbQuery.rating(8.4, 21)!!, 0.0)
        assertNull(TmdbQuery.rating(0.0, 0))
        assertNull(TmdbQuery.rating(Double.NaN, 21))
        assertNull(TmdbQuery.rating(11.1, 21))
        assertEquals("tt1234567", TmdbQuery.imdbId("tt1234567"))
        assertNull(TmdbQuery.imdbId("tt1234567/redirect"))
    }

    @Test fun preservesAnExplicitSeriesYearAndDoesNotGuessAmbiguousEpisodes() {
        assertEquals(TmdbQuery.Title("Night Shift", 2023), TmdbQuery.title("Night.Shift.(2023).S01E02.1080p.mp4", true))
        assertEquals(TmdbQuery.Title("Space 1999", null), TmdbQuery.title("Space.1999.S01E02.mp4", true))
        assertEquals(TmdbQuery.Title("", null), TmdbQuery.title("S01E02.mp4", true))
        assertNull(TmdbQuery.episodeOf("Night.Shift.S01E02-E03.1080p.mp4"))
    }
    @Test fun keepsMeaningfulMovieNumbersButReadsExplicitReleaseYears() {
        assertEquals(TmdbQuery.Title("Blade Runner 2049", null), TmdbQuery.movieTitle("Blade Runner 2049.mkv"))
        assertEquals(TmdbQuery.Title("Wonder Woman 1984", null), TmdbQuery.movieTitle("Wonder Woman 1984.mp4"))
        assertEquals(TmdbQuery.Title("2012", null), TmdbQuery.movieTitle("2012.mkv"))
        assertEquals(TmdbQuery.Title("Dune", 2021), TmdbQuery.movieTitle("Dune (2021).mkv"))
        assertEquals(TmdbQuery.Title("Dune Part Two", 2024),
            TmdbQuery.movieTitle("Dune.Part.Two.2024.2160p.WEB-DL.mkv"))
    }
}
