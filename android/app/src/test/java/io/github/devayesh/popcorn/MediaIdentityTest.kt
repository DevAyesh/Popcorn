package io.github.devayesh.popcorn

import org.junit.Assert.*
import org.junit.Test

class MediaIdentityTest {
    private fun location(vararg names: String, root: String = "content://provider/tree/opaque") =
        MediaLocation(root, names.mapIndexed { i, name -> MediaFolder("opaque:$i:$name", name) })

    @Test fun resolvesSeasonFolderAndStandaloneTokenFormats() {
        data class Scenario(val folders: List<String>, val file: String, val season: Int, val episode: Int)
        val cases = listOf(
            Scenario(listOf("Arcane", "Season 1"), "01.mkv", 1, 1),
            Scenario(listOf("Arcane", "Season 2"), "01.mkv", 2, 1),
            Scenario(listOf("Arcane", "Season 01"), "E02.mp4", 1, 2),
            Scenario(listOf("Arcane", "S02"), "Episode 03.mkv", 2, 3),
            Scenario(listOf("Arcane", "Season 2"), "S02E04.mkv", 2, 4),
            Scenario(listOf("Arcane", "sEaSoN_01"), "EP01.mp4", 1, 1),
            Scenario(listOf("Arcane", "Season.01"), "001.mp4", 1, 1),
            Scenario(listOf("Arcane", "S1"), "Episode 1.mp4", 1, 1),
            Scenario(listOf("Arcane", "Specials"), "S00E01.mkv", 0, 1),
            Scenario(listOf("Arcane", "Season 0"), "01.mp4", 0, 1),
            Scenario(listOf("Arcane", "Season 00"), "01.mp4", 0, 1),
            Scenario(listOf("TV Series", "Arcane (2021)", "Season 1"), "Arcane.S01E01.1080p.WEB-DL.mkv", 1, 1),
            Scenario(listOf("Arcane"), "Arcane.s1e1.mkv", 1, 1),
            Scenario(listOf("Arcane"), "Arcane.S01.E01.mkv", 1, 1),
            Scenario(listOf("Arcane"), "Arcane.1x01.mkv", 1, 1),
            Scenario(listOf("Arcane"), "Arcane.01x01.mkv", 1, 1),
        )
        for ((folders, file, season, episode) in cases) {
            val id = MediaResolver.resolve(file, location(*folders.toTypedArray()))
            assertEquals(file, MediaKind.EPISODE, id.kind)
            assertEquals(file, "Arcane", id.seriesTitle)
            assertEquals(file, season, id.season)
            assertEquals(file, episode, id.episodeNumber)
            assertNotNull(file, id.seriesKey)
        }
    }

    @Test fun originalSeriesYearIsNotReplacedWithSeasonReleaseYear() {
        val folders = location("TV Series", "Arcane (2021)", "Season 2")
        val episode = MediaResolver.resolve("01 - Heavy Is the Crown.2160p.HEVC.mkv", folders)
        assertEquals("Heavy Is the Crown", episode.episodeTitle)
        assertEquals("Heavy Is the Crown", episode.displayTitle)
        assertEquals(2021, episode.seriesYear)
        val release = MediaResolver.resolve("Arcane (2024).S02E01.1080p.mkv", folders)
        assertEquals(2021, release.seriesYear)
        assertEquals(episode.seriesKey, release.seriesKey)
        assertEquals("Episode 1", release.displayTitle)
    }

    @Test fun seriesScopeIsolatesSimilarTitlesWhileSeasonsShareIdentity() {
        val first = MediaResolver.resolve("01.mkv", location("TV Series", "Arcane (2021)", "Season 1"))
        val second = MediaResolver.resolve("01.mkv", location("TV Series", "Arcane (2021)", "Season 2"))
        val remake = MediaResolver.resolve("01.mkv", location("TV Series", "Arcane (2031)", "Season 1"))
        val other = MediaResolver.resolve("01.mkv", location("TV Series", "Series B", "Season 1"))
        val root = MediaResolver.resolve("01.mkv", location("TV Series", "Arcane (2021)", "Season 1", root = "second"))
        assertEquals(first.seriesKey, second.seriesKey)
        assertNotEquals(first.season, second.season)
        assertNotEquals(first.seriesKey, remake.seriesKey)
        assertNotEquals(first.seriesKey, other.seriesKey)
        assertNotEquals(first.seriesKey, root.seriesKey)
        assertEquals("Arcane", remake.seriesTitle)
        assertEquals(2031, remake.seriesYear)
    }

    @Test fun ambiguousAndMultiEpisodeFilesStayLocalWithoutUnsafeAssociation() {
        val rootSeason = location("Season 1")
        val unknown = MediaResolver.resolve("01.mkv", rootSeason)
        val unknown2 = MediaResolver.resolve("02.mkv", rootSeason)
        assertEquals(MediaKind.UNMATCHED_EPISODE, unknown.kind)
        assertNull(unknown.seriesTitle)
        assertNull(unknown.episodeInfo)
        assertEquals(unknown.matchScope, unknown2.matchScope)
        assertEquals(1, unknown.season)
        assertEquals(1, unknown.episodeNumber)
        assertNull(MediaResolver.resolve("Episode 01.mkv", location("Arcane")).season)
        val season = location("Arcane", "Season 1")
        for (file in listOf("Arcane.S02E01.mkv", "Arcane.S01E01E02.mkv", "Arcane.S01E01-E02.mkv",
            "Arcane.S01E01-02.mkv", "Arcane.S01E01 S01E02.mkv", "Other Show S01E01.mp4")) {
            val id = MediaResolver.resolve(file, season)
            assertEquals(file, MediaKind.UNMATCHED_EPISODE, id.kind)
            assertNull(file, id.episodeInfo)
            assertNull(file, id.episodeNumber)
        }
    }

    @Test fun numericMoviesTechnicalTagsAndUnicodeAreHandledConservatively() {
        for (file in listOf("1917.mp4", "2012.mp4", "Arcane.1080p.mkv", "x264.mkv", "H.265.mkv",
            "2160p.mkv", "720p.mkv", "10bit.mkv", "Blade Runner 2049.mkv", "01.mkv")) {
            assertEquals(file, MediaKind.MOVIE, MediaResolver.resolve(file, location("Media")).kind)
        }
        val unicode = MediaResolver.resolve("01 - ආරම්භය.mkv", location("Media", "සිංහල කතා", "Season 1"))
        assertEquals("සිංහල කතා", unicode.seriesTitle)
        assertEquals("ආරම්භය", unicode.episodeTitle)
    }

    @Test fun providerTraversalPreservesOpaqueScopesAndDuplicateCopies() {
        fun doc(id: String, name: String, folder: Boolean = false) = LibraryScan.Document(id, name,
            if (folder) null else "video/mp4", 5L, folder)
        val root = MediaFolder("a", "TV Series")
        val children = mapOf(
            "a" to listOf(doc("red:p", "Arcane", true), doc("lol", "1917.mp4")),
            "red:p" to listOf(doc("o:10", "Season 10", true), doc("o:2", "Season 2", true)),
            "o:2" to listOf(doc("9", "09.mp4"), doc("10", "10.mp4"), doc("9-copy", "09.mp4")),
            "o:10" to listOf(doc("0", "01.mp4")),
        )
        val seen = LibraryScan.walk("opaque-tree", root) { id, send -> children[id]?.all(send) != null }
        val items = seen.media.associateBy { it.document.id }
        assertEquals(setOf("lol", "9", "9-copy", "10", "0"), items.keys)
        assertEquals(5L, items.getValue("9").document.modified)
        fun inferred(id: String) = items.getValue(id).let { MediaResolver.resolve(it.document.name, it.location, id) }
        assertEquals(listOf("Arcane", "Season 2"), items.getValue("9").location.relativeFolders.map(MediaFolder::name))
        assertEquals("TV Series", items.getValue("9").location.root?.name)
        assertEquals(9, inferred("9").episodeNumber)
        assertEquals(10, inferred("10").episodeNumber)
        assertEquals(2, inferred("10").season)
        assertEquals(10, inferred("0").season)
        assertEquals(inferred("9").seriesKey, inferred("9-copy").seriesKey)
        assertEquals(MediaKind.MOVIE, inferred("lol").kind)
    }

    @Test fun providerTraversalKeepsPartialResultsAndHonorsLimitsAndCancellation() {
        val root = MediaFolder("not:a:path", "Selected folder")
        fun file(id: String) = LibraryScan.Document(id, "01.mp4", "video/mp4", 5L, false)
        val partial = LibraryScan.walk("provider", root) { id, send ->
            if (id != root.id) false else {
                send(LibraryScan.Document("no-access", "Lost", null, 0L, true))
                send(file("okay"))
                true
            }
        }
        assertEquals(listOf("okay"), partial.media.map { it.document.id })
        assertEquals(1, partial.inaccessibleFolders)
        val capped = LibraryScan.walk("provider", root, limit = 1) { _, send ->
            listOf(file("one"), file("two")).all(send)
            true
        }
        assertTrue(capped.truncated)
        assertEquals(listOf("one"), capped.media.map { it.document.id })
        assertThrows(InterruptedException::class.java) {
            LibraryScan.walk("provider", root, cancelled = { true }) { _, _ -> true }
        }
        assertThrows(IllegalStateException::class.java) {
            LibraryScan.walk("provider", root) { _, _ -> false }
        }
    }
}
