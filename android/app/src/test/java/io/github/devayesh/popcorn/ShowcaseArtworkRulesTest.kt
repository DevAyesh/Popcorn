package io.github.devayesh.popcorn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShowcaseArtworkRulesTest {
    private val host = "popcorn-preview.ufs.sh"
    private fun poster(id: String, title: String) =
        ShowcaseAsset(id, title, ShowcaseCategory.Poster, "$id-poster.webp", 400, 600, 1500,
            "https://<APP_ID>.ufs.sh/f/<FILE_KEY>", null)
    private fun preview(id: String, title: String) =
        ShowcaseAsset(id, title, ShowcaseCategory.Preview, "$id-preview.webp", 256, 384, 1200,
            null, "onboarding/$id-preview.webp")

    @Test fun compositesPreserveThePosterAndPreview() {
        val poster = poster("arcane", "Arcane")
        val preview = preview("arcane", "Arcane")
        val index = ShowcaseArtworkRules.index(listOf(poster, preview))
        assertEquals(2, index.size)
        assertEquals(poster, index["arcane" to ShowcaseCategory.Poster])
        assertEquals(preview, index["arcane" to ShowcaseCategory.Preview])
        assertEquals(listOf(preview), ShowcaseArtworkRules.orderedPreviews(index))
    }

    @Test fun unresolvedOrCrossHostUrlsAreNotRequests() {
        listOf(
            null, "https://<APP_ID>.ufs.sh/f/<FILE_KEY>", "http://$host/f/key",
            "https://other.ufs.sh/f/key", "https://$host.attacker.invalid/f/key",
            "https://$host:443/f/key", "https://user@$host/f/key",
            "https://$host/f/../key", "https://$host/f/%2fkey", "https://$host/f/key?q=1",
            "https://$host/f/key#fragment", "https://$host/another/key",
        ).forEach { assertNull(it, ShowcaseArtworkRules.trustedUrl(it, host)) }
        val valid = "https://$host/f/ABC_123-ab"
        assertNull(ShowcaseArtworkRules.trustedUrl(valid, null))
        assertNotNull(ShowcaseArtworkRules.trustedUrl(valid, host))
    }

    @Test fun pathsAndCompositeKeysAreStrict() {
        val good = preview("arcane", "Arcane")
        assertTrue(ShowcaseArtworkRules.validAsset(good))
        assertFalse(ShowcaseArtworkRules.validAsset(good.copy(localPath = "../arcane-preview.webp")))
        assertFalse(ShowcaseArtworkRules.validAsset(good.copy(localPath = "onboarding/../arcane-preview.webp")))
        assertFalse(ShowcaseArtworkRules.validAsset(good.copy(filename = "different-preview.webp")))
        assertFalse(ShowcaseArtworkRules.validAsset(good.copy(width = 400)))
        assertTrue(runCatching { ShowcaseArtworkRules.index(listOf(good)) }.isFailure)
        assertTrue(runCatching { ShowcaseArtworkRules.index(listOf(good, good, poster("arcane", "Arcane"))) }.isFailure)
        assertTrue(runCatching { ShowcaseArtworkRules.index(listOf(good, poster("arcane", "Different"))) }.isFailure)
    }

    @Test fun offlineArrangementKeepsAdjacentColumnsAndLoopEdgesDistinct() {
        val columns = ShowcaseArtworkRules.columns((0..6).toList())
        assertEquals(listOf(2, 2, 3), columns.map(List<Int>::size))
        assertEquals(7, columns.flatten().distinct().size)
        columns.forEach { column ->
            val loop = (0 until 6).map { column[it % column.size] }
            assertTrue(loop.zipWithNext().all { it.first != it.second })
            assertTrue(loop.first() != loop.last())
        }
        val source = listOf(
            poster("the-odyssey", "The Odyssey"), preview("the-odyssey", "The Odyssey"),
            poster("interstellar", "Interstellar"), preview("interstellar", "Interstellar"),
        )
        assertEquals(listOf("interstellar", "the-odyssey"),
            ShowcaseArtworkRules.orderedPreviews(ShowcaseArtworkRules.index(source)).map(ShowcaseAsset::id))
    }
}
