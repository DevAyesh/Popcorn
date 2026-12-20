package io.github.devayesh.popcorn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WatchHistoryPolicyTest {
    @Test fun completesAtDesktopThresholdAndClearsResume() {
        assertEquals(WatchHistoryPolicy.PlaybackUpdate(89_999L, false),
            WatchHistoryPolicy.applyPlayback(false, 89_999L, 100_000L, false, 0, 0))
        assertEquals(WatchHistoryPolicy.PlaybackUpdate(0L, true),
            WatchHistoryPolicy.applyPlayback(false, 90_000L, 100_000L, false, 0, 0))
    }

    @Test fun retainsExistingWatchedStateWhenReplayingPartOfAFile() {
        assertEquals(WatchHistoryPolicy.PlaybackUpdate(15_000L, true),
            WatchHistoryPolicy.applyPlayback(true, 15_000L, 100_000L, false, 0, 0))
    }

    @Test fun staleSessionCannotOverwriteManualUnwatchOrItsReset() {
        assertNull(WatchHistoryPolicy.applyPlayback(false, 98_000L, 100_000L, true, 4, 3))
        assertEquals(WatchHistoryPolicy.PlaybackUpdate(0L, true),
            WatchHistoryPolicy.applyPlayback(false, 98_000L, 100_000L, true, 4, 4))
    }

    @Test fun unknownDurationOnlyMarksActualFinishedPlayback() {
        assertEquals(WatchHistoryPolicy.PlaybackUpdate(20_000L, false),
            WatchHistoryPolicy.applyPlayback(false, 20_000L, -1, false, 1, 1))
        assertEquals(WatchHistoryPolicy.PlaybackUpdate(0L, true),
            WatchHistoryPolicy.applyPlayback(false, 20_000L, -1, true, 1, 1))
    }
}
