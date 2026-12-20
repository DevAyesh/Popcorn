package io.github.devayesh.popcorn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrarySearchIndexTest {
    @Test fun preservesSeasonFolderQueriesAliasesAndEpisodeTitles() {
        val location = MediaLocation("device", listOf(
            MediaFolder("root-id", "Videos"),
            MediaFolder("series-id-opaque", "Arcane"),
            MediaFolder("season-id-opaque", "Season 1"),
        ))
        val name = "Episode 02 - The Storm.mkv"
        val text = LibrarySearchText(name, MediaResolver.resolve(name, location))
        listOf("s01E02", "S1E2", "1x2", "Arcane Season 1", "arcane__storm", "episode-02", "Season 1 Episode 2",
            "  The Storm  ", ".mkv").forEach { term ->
            assertTrue("Expected match for $term", text.matches(LibrarySearchQuery(term)))
        }
        listOf("s01e03", "Season 2", "Episode 1", "Season 2 Episode 2", "imaginary", "opaque").forEach { term ->
            assertFalse("Unexpected match for $term", text.matches(LibrarySearchQuery(term)))
        }
    }

    @Test fun keepsUnicodeAndDottedTitlesCaseInsensitive() {
        val name = "İstanbul...Stories.mp4"
        val text = LibrarySearchText(name, MediaResolver.resolve(name))
        assertTrue(text.matches(LibrarySearchQuery("istanbul")))
        assertTrue(text.matches(LibrarySearchQuery("stanbul--stories")))
        assertTrue(text.matches(LibrarySearchQuery("...")))
        assertTrue(text.matches(LibrarySearchQuery(" ")))
        assertFalse(text.matches(LibrarySearchQuery("____")))
    }

    @Test fun largeFictionalCatalogReturnsOnlyMatchingNames() {
        for (size in listOf(50, 500, 2_000)) {
            val index = List(size) { ordinal ->
                val name = "Fictional Movie ${10000 + ordinal}.mp4"
                LibrarySearchText(name, MediaResolver.resolve(name))
            }
            val query = LibrarySearchQuery("fictional__movie--${9999 + size}")
            assertEquals(listOf(size - 1), index.indices.filter { index[it].matches(query) })
        }
    }
}
