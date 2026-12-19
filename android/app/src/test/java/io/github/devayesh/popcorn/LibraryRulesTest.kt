package io.github.devayesh.popcorn

import org.junit.Assert.*
import org.junit.Test

class LibraryRulesTest {
    @Test fun recognizesMimeAndCaseInsensitiveExtension() {
        assertTrue(LibraryRules.isVideo("Film.MKV", "application/octet-stream"))
        assertTrue(LibraryRules.isVideo("untitled", "video/mp4"))
        assertFalse(LibraryRules.isVideo("movie.mp4.txt", "text/plain"))
        assertFalse(LibraryRules.isVideo("Episode.srt", null))
    }

    @Test fun formatsFileNamesWithoutDroppingEpisodeNumbers() {
        assertEquals("Great Show S01E02", LibraryRules.title("Great.Show_S01E02.mkv"))
        assertEquals("Unlabelled", LibraryRules.title("Unlabelled"))
    }

    @Test fun detectsEpisodeFileNamesWithoutGuessingTitleMetadata() {
        assertTrue(LibraryRules.isEpisode("Great.Show.S01E02.mkv"))
        assertTrue(LibraryRules.isEpisode("Great Show 1x02 1080p.mp4"))
        assertFalse(LibraryRules.isEpisode("Film 1920x1080.mkv"))
        assertFalse(LibraryRules.isEpisode("S02E02special.mkv"))
    }
}
