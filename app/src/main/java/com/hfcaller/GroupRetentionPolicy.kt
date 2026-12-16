package com.hfcaller

/** Best-effort local retention for group history; it never changes remote copies. */
internal object GroupRetentionPolicy {
    val durations = listOf(1, 7, 30)
    const val DAY_MILLIS = 86_400_000L
    const val MAX_EXPIRED_ROWS = 10_000
    const val MAX_DELETE_PER_SCAN = 25

    fun validDays(days: Int): Boolean = days == 0 || days in durations

    fun deadline(days: Int, now: Long): Long {
        require(days in durations && now >= 0)
        val ttl = days.toLong() * DAY_MILLIS
        require(now <= Long.MAX_VALUE - ttl) { "Group expiry deadline overflow" }
        return now + ttl
    }

    /** Outgoing timers start only after every original recipient has acknowledged delivery. */
    fun initialDeadline(days: Int, now: Long, outgoing: Boolean): Long {
        require(days in durations && now >= 0)
        return if (outgoing) 0L else deadline(days, now)
    }

    fun startOutgoing(days: Int, now: Long, allRecipientsDelivered: Boolean): Long? {
        require(days in durations && now >= 0)
        return if (allRecipientsDelivered) deadline(days, now) else null
    }

    fun canDelete(expiresAt: Long, now: Long, pendingDelivery: Boolean): Boolean =
        now >= 0 && expiresAt > 0 && expiresAt <= now && !pendingDelivery

    /** Never evict replay tombstones silently; stop deleting when the bounded witness store is full. */
    fun batchLimit(existingTombstones: Int): Int {
        require(existingTombstones >= 0)
        return (MAX_EXPIRED_ROWS - existingTombstones).coerceIn(0, MAX_DELETE_PER_SCAN)
    }
}
