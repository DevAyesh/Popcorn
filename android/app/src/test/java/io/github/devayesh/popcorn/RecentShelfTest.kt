package io.github.devayesh.popcorn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RecentShelfTest {
    private data class File(val uri: String, val show: String?, val stamp: Long)
    private fun items(files: List<File>, limit: Int) = recentShelf(files, File::show, File::uri, File::stamp, limit)

    @Test fun groupsBeforeLimitAndPreservesDistinctSources() {
        val arcane = (1..18).map { File("a$it", "Arcane/folder-a", 50L + it) }
        val edited = File("another-show", "Arcane/folder-b", 30)
        val sameNameMovie = File("Arcane.mp4", null, 20)
        val shelf = items(arcane + edited + sameNameMovie, 3)
        assertEquals(listOf("a18", "another-show", "Arcane.mp4"), shelf.map { it.representative.uri })
        assertEquals(18, shelf.first().members.size)
        assertFalse(shelf.last().series)
    }

    @Test fun tiesAreStableAcrossScanOrdering() {
        val input = listOf(File("z", null, 0), File("b", "one", 0), File("a", "one", 0))
        assertEquals(items(input, 2), items(input.reversed(), 2))
        assertEquals("a", items(input, 2).last().representative.uri)
    }
}
