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

    @Test fun parsesFilenameBasedSeriesSeasonAndEpisodeTitles() {
        assertEquals(
            LibraryRules.EpisodeInfo("Night Shift (2023)", 2, 3, "Second Watch"),
            LibraryRules.episodeInfo("Night.Shift.(2023).S02E03.Second.Watch.2160p.mkv")
        )
        assertEquals(
            LibraryRules.EpisodeInfo("Archive", 0, 2, null),
            LibraryRules.episodeInfo("Archive - 0x02 - 720p WEB-DL.mp4")
        )
        assertNull(LibraryRules.episodeInfo("S01E02.mp4"))
        assertNull(LibraryRules.episodeInfo("The Show S01E02-E03.mkv"))
        assertNull(LibraryRules.episodeInfo("The Show S01E02 S01E03.mkv"))
        assertTrue(LibraryRules.isEpisode("The Show S01E02-E03.mkv"))
        assertTrue(LibraryRules.isEpisode("The Show S01E02E03.mkv"))
        assertNull(LibraryRules.episodeInfo("The Show S01E02E03.mkv"))
    }

    @Test fun ordersSeasonsAndEpisodesWithoutDroppingDuplicatesOrUnmatchedFiles() {
        val later = "Night Shift S02E11.mkv"
        val earliest = "Night.Shift.S01E02.1080p.mkv"
        val alternate = "night shift S01E02 720p.mp4"
        val other = "Night Shift S01E11.mkv"
        val ungrouped = "S01E03.mkv"
        val multi = "Night Shift S01E11-E12.mkv"
        val grouped = LibraryRules.groupEpisodes(listOf(later, earliest, ungrouped, other, alternate, multi), nameOf = { it })
        assertEquals(listOf(ungrouped, multi), grouped.ungrouped)
        assertEquals("Night Shift", grouped.series.single().title)
        assertEquals(listOf(1, 2), grouped.series.single().seasons.map { it.number })
        assertEquals(listOf(alternate, earliest, other), grouped.series.single().seasons.first().episodes)
        assertEquals(listOf(later), grouped.series.single().seasons.last().episodes)
    }

    @Test fun avoidsMergingRemakesPunctuationVariantsOrSeparateSources() {
        val sources = listOf(
            "Disk A" to "Night Shift S01E02.mp4",
            "Disk B" to "Night Shift S01E03.mp4",
            "Disk A" to "Night Shift (2018) S01E04.mp4",
            "Disk A" to "Night-Shift S01E05.mp4"
        )
        val grouped = LibraryRules.groupEpisodes(sources, nameOf = { it.second }, localScopeOf = { it.first })
        assertEquals(4, grouped.series.size)
        assertEquals(sources.toSet(), grouped.series.flatMap { it.seasons.flatMap { season -> season.episodes } }.toSet())
        assertTrue(grouped.ungrouped.isEmpty())
    }
}
