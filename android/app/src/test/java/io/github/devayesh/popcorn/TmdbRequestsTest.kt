package io.github.devayesh.popcorn

import io.github.devayesh.popcorn.TmdbRequests.Priority.Card
import io.github.devayesh.popcorn.TmdbRequests.Priority.Detail
import org.junit.Assert.*
import org.junit.Test

class TmdbRequestsTest {
    @Test fun newestDemandAndDetailsBeatOldQueuedCards() {
        val queue = TmdbRequests<Int, String, Int>()
        val received = mutableListOf<Int>()
        (1..30).forEach { queue.subscribe(it, "movie", Card, received::add) }
        queue.subscribe(31, "details", Detail, received::add)
        val first = requireNotNull(queue.next())
        assertEquals(31, first.key)
        assertNull(queue.next())
        queue.finish(first, first.key)
        while (true) {
            val next = queue.next() ?: break
            queue.finish(next, next.key)
        }
        assertEquals((31 downTo 1).toList(), received)
    }

    @Test fun fastScrollDoesNotStartFullyUnsubscribedRequests() {
        val queue = TmdbRequests<Int, Int, Int>()
        val received = mutableListOf<Int>()
        val old = (1..100).map { queue.subscribe(it, it, Card, received::add) }
        val inFlight = requireNotNull(queue.next())
        old.forEach { it.invoke() }
        assertFalse(inFlight.wanted)
        (101..104).forEach { queue.subscribe(it, it, Card, received::add) }
        queue.finish(inFlight, 100)
        while (true) {
            val next = queue.next() ?: break
            queue.finish(next, next.key)
        }
        // Simulated active native request completed but no intermediate work began.
        assertEquals(listOf(104, 103, 102, 101), received)
    }

    @Test fun duplicateConsumersShareWorkWithoutSharingCancellation() {
        val queue = TmdbRequests<String, String, String>()
        val received = mutableListOf<String>()
        val dispose = queue.subscribe("arcane", "first", Card) { received += "obsolete" }
        queue.subscribe("arcane", "second", Card, received::add)
        dispose()
        val next = requireNotNull(queue.next())
        assertEquals("first", next.input)
        assertTrue(next.wanted)
        queue.finish(next, "shared")
        assertEquals(listOf("shared"), received)
        assertNull(queue.next())
    }

    @Test fun reenteringWhileAnAbandonedRequestFinishesCanRetry() {
        val queue = TmdbRequests<Int, Int, Int>()
        val received = mutableListOf<Int>()
        val dispose = queue.subscribe(1, 1, Card, received::add)
        val first = requireNotNull(queue.next())
        dispose()
        assertFalse(first.wanted)
        queue.subscribe(1, 2, Card, received::add)
        queue.finish(first, null)
        val retry = requireNotNull(queue.next())
        assertEquals(1, retry.key)
        queue.finish(retry, 1)
        assertEquals(listOf(1), received)
    }

    @Test fun oldGenerationCannotCompleteAReplacementForTheSameKey() {
        val queue = TmdbRequests<Int, Int, Int>()
        val received = mutableListOf<Int>()
        queue.subscribe(1, 1, Card, received::add)
        val first = requireNotNull(queue.next())
        queue.clear()
        queue.subscribe(1, 2, Card, received::add)
        queue.finish(first, 1)
        val next = requireNotNull(queue.next())
        assertEquals(2, next.input)
        queue.finish(next, 2)
        assertEquals(listOf(2), received)
    }

    @Test fun generationChangeWhileDeliveringStopsOtherSubscribers() {
        val queue = TmdbRequests<Int, Int, Int>()
        val received = mutableListOf<Int>()
        queue.subscribe(1, 1, Card) { queue.clear() }
        queue.subscribe(1, 1, Card, received::add)
        queue.finish(requireNotNull(queue.next()), 1)
        assertTrue(received.isEmpty())
    }
}
