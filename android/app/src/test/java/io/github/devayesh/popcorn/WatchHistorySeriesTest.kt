package io.github.devayesh.popcorn

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WatchHistorySeriesTest {
    @Test fun bulkAndUndoRestoreTheMixedSetWithoutTouchingAnyPlaybackPositions() {
        val prefs = MemoryPreferences()
        val episodeIds = (1..18).map { "content://videos/local-$it" }
        episodeIds.forEachIndexed { i, id ->
            prefs.values["watched:$id"] = i in 2..7
            prefs.values["resume:$id"] = 2_000L + i
            prefs.values["duration:$id"] = 90_000L
            prefs.values["watch:revision:$id"] = 3L
        }
        prefs.values["resume:unrelated"] = 9_500L
        val original = prefs.values.toMap()
        val history = WatchHistory(prefs.source)
        val undo = history.setSeriesWatched((episodeIds + episodeIds.first()).asSequence(), true)
        assertNotNull(undo)
        checkNotNull(undo)
        assertEquals(12, undo.previous.size)
        assertEquals(18, episodeIds.count { prefs.values["watched:$it"] == true })
        assertEquals(1, prefs.batches)
        assertNull(history.setSeriesWatched(episodeIds.asSequence(), true))
        assertEquals(1, prefs.batches)

        // A new owner of the same preferences still sees persisted values, and the
        // undo mutates just the dirty keys, preserving newer unrelated progress.
        prefs.values["resume:unrelated"] = 15_000L
        WatchHistory(prefs.source).undoSeriesWatched(undo)
        assertEquals(2, prefs.batches)
        assertEquals((original + ("resume:unrelated" to 15_000L)).filterKeys { !it.startsWith("watch:revision:") },
            prefs.values.filterKeys { !it.startsWith("watch:revision:") })
        assertEquals(5L, prefs.values["watch:revision:${episodeIds.first()}"])
        assertEquals(3L, prefs.values["watch:revision:${episodeIds[2]}"])
    }

    @Test fun undoOfMarkUnwatchedDoesNotOverwriteALaterExplicitChange() {
        val prefs = MemoryPreferences()
        val history = WatchHistory(prefs.source)
        prefs.values.putAll(mapOf(
            "watched:one" to true, "watched:two" to true,
            "watch:revision:one" to 9L, "watch:revision:two" to 2L,
            "resume:one" to 4_000L, "resume:two" to 6_500L,
        ))
        val undo = checkNotNull(history.setSeriesWatched(sequenceOf("one", "two"), false))
        assertEquals(false, prefs.values["watched:one"])
        prefs.values["watch:revision:one"] = 11L
        history.undoSeriesWatched(undo)
        assertEquals(false, prefs.values["watched:one"])
        assertEquals(true, prefs.values["watched:two"])
        assertEquals(4_000L, prefs.values["resume:one"])
        assertEquals(6_500L, prefs.values["resume:two"])
        assertEquals(4L, prefs.values["watch:revision:two"])
    }

    @Test fun progressPercentRepresentsActualLocalEpisodeTotals() {
        assertEquals(0, WatchHistoryPolicy.watchedPercentage(0, 0))
        assertEquals(0, WatchHistoryPolicy.watchedPercentage(0, 18))
        assertEquals(33, WatchHistoryPolicy.watchedPercentage(6, 18))
        assertEquals(100, WatchHistoryPolicy.watchedPercentage(18, 18))
        assertEquals(99, WatchHistoryPolicy.watchedPercentage(999, 1_000))
    }

    private class MemoryPreferences {
        val values = mutableMapOf<String, Any>()
        var batches = 0
            private set

        val source = proxy(SharedPreferences::class.java) { _, name, args ->
            when (name) {
                "getBoolean", "getLong" -> values[args[0] as String] ?: args[1]
                "edit" -> {
                    val pending = mutableMapOf<String, Any>()
                    proxy(SharedPreferences.Editor::class.java) { editor, operation, write ->
                        when (operation) {
                            "putBoolean", "putLong" -> editor.also { pending[write[0] as String] = write[1] }
                            "apply" -> {
                                batches++
                                values.putAll(pending)
                                null
                            }
                            else -> error(operation)
                        }
                    }
                }
                else -> error(name)
            }
        }

        private fun <T> proxy(type: Class<T>, run: (Any, String, Array<out Any>) -> Any?): T =
            type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args ->
                run(self, method.name, args ?: emptyArray())
            })
    }
}
