package io.github.devayesh.popcorn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryTraversalTest {
    @Test fun aliasAndCycleKeepFirstBreadthFirstFolderAndDistinctCopies() {
        fun folder(id: String, name: String) = LibraryScan.Document(id, name, null, 0, true)
        fun media(id: String, size: Long? = null) = LibraryScan.Document(id, "Episode 01.mp4", null, 25, false, size)
        val queried = mutableListOf<String>()
        val scanned = LibraryScan.walk("tree", MediaFolder("root", "Videos")) { id, consume ->
            queried += id
            val rows = when (id) {
                "root" -> listOf(folder("dir", "Season 1"), folder("dir", "Alias"), media("video", 32))
                "dir" -> listOf(folder("root", "Loop"), media("video", 64), media("another-document"))
                else -> error("Unexpected query: $id")
            }
            rows.all(consume)
            true
        }

        assertEquals(listOf("root", "dir"), queried)
        assertEquals(listOf("video", "another-document"), scanned.media.map { it.document.id })
        assertEquals(listOf("Videos"), scanned.media.first().location.folders.map(MediaFolder::name))
        assertEquals(listOf("Videos", "Season 1"), scanned.media.last().location.folders.map(MediaFolder::name))
        assertEquals(32L, scanned.media.first().document.sizeBytes)
    }

    @Test fun duplicateProviderRowsStillCountAgainstEntryLimit() {
        val scanned = LibraryScan.walk("tree", MediaFolder("root", "Videos"), limit = 2) { _, consume ->
            val repeated = LibraryScan.Document("same", "Fictional.mp4", null, 0, false)
            listOf(repeated, repeated, repeated).all(consume)
            true
        }
        assertTrue(scanned.truncated)
        assertEquals(1, scanned.media.size)
    }
}
