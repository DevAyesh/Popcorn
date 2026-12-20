package io.github.devayesh.popcorn

import java.util.concurrent.atomic.AtomicBoolean

internal enum class ThumbnailPriority { PREFETCH, VISIBLE }

/**
 * Main-thread demand registry. There is exactly one in-flight work item and
 * no executor backlog. A queued key exists only while it has subscriptions;
 * if the worker is occupied its listeners naturally get another turn.
 */
internal class VideoThumbnailWork<K, V> {
    private data class Listener<V>(val priority: ThumbnailPriority, val receive: (V?) -> Unit)
    private class Group<V> {
        val listeners = linkedMapOf<Long, Listener<V>>()
        val wanted = AtomicBoolean(true)
    }

    data class Request<K>(val key: K, val wanted: AtomicBoolean)

    private val groups = linkedMapOf<K, Group<V>>()
    private var nextToken = 0L
    private var running: K? = null

    val pendingCount get() = groups.size - if (running == null) 0 else 1

    fun subscribe(key: K, priority: ThumbnailPriority, receive: (V?) -> Unit): Pair<Long, Boolean> {
        val merged = key in groups
        val group = groups.getOrPut(key) { Group() }
        group.wanted.set(true)
        val token = nextToken++
        group.listeners[token] = Listener(priority, receive)
        return token to merged
    }

    fun cancel(key: K, token: Long): Boolean {
        val group = groups[key] ?: return false
        val removed = group.listeners.remove(token) != null
        if (removed && group.listeners.isEmpty()) {
            group.wanted.set(false)
            if (running != key) groups.remove(key)
        }
        return removed
    }

    fun next(): Request<K>? {
        if (running != null) return null
        val entry = groups.entries.firstOrNull { it.value.listeners.values.any { listener ->
            listener.priority == ThumbnailPriority.VISIBLE
        } } ?: groups.entries.firstOrNull() ?: return null
        running = entry.key
        return Request(entry.key, entry.value.wanted)
    }

    fun finish(key: K, result: V?, skipped: Boolean = false): Boolean {
        check(running == key)
        running = null
        val group = groups[key] ?: return false
        // A listener may rejoin while the worker is posting a skipped result.
        // Keep that demand enrolled instead of delivering a premature failure.
        if (skipped && group.listeners.isNotEmpty()) return false
        groups.remove(key)
        group.wanted.set(false)
        val listeners = group.listeners
        if (listeners.isEmpty()) return false
        listeners.values.forEach { it.receive(result) }
        return true
    }

    fun isWanted(key: K): Boolean = groups[key]?.listeners?.isNotEmpty() == true

    fun clear() {
        groups.values.forEach { it.wanted.set(false) }
        groups.clear()
        running = null
    }
}
