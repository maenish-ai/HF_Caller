package com.hfcaller

/** Identity-bound admission; stale completion cannot release a newer transfer. */
internal class TransferRunGate(private val capacity: Int = 2) {
    init { require(capacity > 0) }
    internal class Lease internal constructor(val pin: String, val id: String)
    private data class Key(val pin: String, val id: String)
    private val active = mutableMapOf<Key, Lease>()
    private val paused = mutableSetOf<Lease>()

    @Synchronized fun begin(pin: String, id: String): Lease? {
        val key = Key(pin,id)
        if (active.size >= capacity || key in active) return null
        return Lease(pin,id).also { active[key] = it }
    }

    @Synchronized fun active(pin: String, id: String) = Key(pin,id) in active

    @Synchronized fun pause(pin: String, id: String) {
        active[Key(pin,id)]?.let { paused.add(it) }
    }

    @Synchronized fun allowed(lease: Lease): Boolean =
        active[Key(lease.pin,lease.id)] === lease && lease !in paused

    @Synchronized fun finish(lease: Lease): Boolean {
        val key = Key(lease.pin,lease.id)
        if (active[key] !== lease) return false
        active.remove(key)
        paused.remove(lease)
        return true
    }

    @Synchronized fun pauseAll() { paused.addAll(active.values) }
}
