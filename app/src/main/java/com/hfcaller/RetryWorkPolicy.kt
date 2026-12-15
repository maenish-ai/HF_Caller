package com.hfcaller

/** Nonblocking admission: one worker per key, a fixed global capacity per work type. */
internal class RetryWorkGate<K>(private val capacity: Int) {
    init { require(capacity > 0) }
    private val active = mutableSetOf<K>()
    @Synchronized fun tryStart(key: K): Boolean = active.size < capacity && active.add(key)
    @Synchronized fun finish(key: K) { active.remove(key) }
}

/** Rotate the deterministic order between scans. Removed keys do not accumulate. */
internal class RetryRound<K: Comparable<K>> {
    private var last: K? = null
    @Synchronized fun order(keys: Collection<K>): List<K> {
        val sorted = keys.distinct().sorted()
        if (sorted.isEmpty()) { last = null; return emptyList() }
        val previous = last
        val start = if (previous == null) 0 else sorted.indexOfFirst { it > previous }.let { if (it < 0) 0 else it }
        last = sorted[start]
        return sorted.drop(start) + sorted.take(start)
    }
}

internal object ListenerRetryPolicy {
    fun delayMillis(failures: Int): Long {
        require(failures >= 1)
        return (1000L shl (failures - 1).coerceAtMost(5)).coerceAtMost(30_000L)
    }
}
