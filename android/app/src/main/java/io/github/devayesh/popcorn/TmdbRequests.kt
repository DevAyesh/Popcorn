package io.github.devayesh.popcorn

/** Main-thread demand registry. Only one claimed request is given to the executor. */
internal class TmdbRequests<K, Input, Result> {
    enum class Priority { Card, Detail }

    internal class Demand<K, Input, Result>(
        val key: K,
        val input: Input,
        val priority: Priority,
    ) {
        @Volatile var wanted = true
            internal set
        internal val listeners = LinkedHashMap<Any, (Result) -> Unit>()
    }

    private val waiting = LinkedHashMap<K, Demand<K, Input, Result>>()
    private var active: Demand<K, Input, Result>? = null
    private var delivering: Demand<K, Input, Result>? = null

    fun subscribe(key: K, input: Input, priority: Priority, listener: (Result) -> Unit): () -> Unit {
        val shared = waiting[key] ?: Demand<K, Input, Result>(key, input, priority).also {
            waiting[key] = it
        }
        val token = Any()
        shared.listeners[token] = listener
        shared.wanted = true
        return {
            shared.listeners.remove(token)
            if (shared.listeners.isEmpty()) {
                shared.wanted = false
                // Retain the one running entry so a newly visible duplicate can join it.
                if (shared !== active && waiting[key] === shared) waiting.remove(key)
            }
        }
    }

    fun next(): Demand<K, Input, Result>? {
        if (active != null) return null
        var newest: Demand<K, Input, Result>? = null
        for (demand in waiting.values) {
            val last = newest
            if (demand.wanted && (last == null || demand.priority >= last.priority)) newest = demand
        }
        return newest.also { active = it }
    }

    /** A cancelled native lookup may have acquired a new subscriber while winding down. Retry it. */
    fun finish(demand: Demand<K, Input, Result>, result: Result?) {
        check(demand === active)
        active = null
        if (waiting[demand.key] !== demand) return
        if (result == null && demand.wanted) return
        waiting.remove(demand.key)
        demand.wanted = false
        val listeners = demand.listeners
        delivering = demand
        try {
            while (listeners.isNotEmpty()) {
                // A callback can dispose a second listener or invalidate the client.
                val token = listeners.keys.first()
                val receive = listeners.remove(token)
                if (result != null) receive?.invoke(result)
            }
        } finally {
            delivering = null
            listeners.clear()
        }
    }

    fun clear() {
        waiting.values.forEach {
            it.wanted = false
            it.listeners.clear()
        }
        active?.wanted = false
        delivering?.listeners?.clear()
        waiting.clear()
    }
}
