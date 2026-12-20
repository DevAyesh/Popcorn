package io.github.devayesh.popcorn

import org.junit.Assert.assertEquals
import org.junit.Test

class EpisodeLayoutRulesTest {
    @Test fun seasonOrderDoesNotFillInMissingSeasons() {
        val sorted = listOf(null, 6, 1, 0).sortedBy(::seasonSortKey)
        assertEquals(listOf("Specials", "Season 1", "Season 6", "Other episodes"), sorted.map(::seasonTitle))
    }

    @Test fun typicalPhonesUseTwoColumnsAndNarrowLargeTextCanUseOne() {
        assertEquals(2, episodeGridColumns(360f, 1f))
        assertEquals(1, episodeGridColumns(320f, 2f))
        assertEquals(4, episodeGridColumns(920f, 1f))
    }

    @Test fun anchorMapsBetweenRowNumbersInsteadOfStickingToAnIndex() {
        assertEquals(4, episodeAnchorRow(2, 2, 1))
        assertEquals(2, episodeAnchorRow(5, 1, 2))
    }
}
