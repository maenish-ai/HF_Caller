package com.hfcaller

/** Managed account traffic is bounded by both the access-token wall expiry and a
 * process-local monotonic deadline. Explicit offline/debug grants have no expiry. */
internal data class AccountTrafficGrant private constructor(
    val enabled: Boolean,
    val wallExpiry: Long?,
    val monotonicDeadline: Long?
) {
    fun permits(wallNow: Long, monotonicNow: Long): Boolean = enabled &&
        (wallExpiry == null || (wallNow < wallExpiry && monotonicNow < requireNotNull(monotonicDeadline)))

    companion object {
        private const val MAX_LIFETIME_MS = 86_400_000L
        fun create(enabled: Boolean, expiry: Long?, wallNow: Long, monotonicNow: Long,
                   previous: AccountTrafficGrant? = null): AccountTrafficGrant {
            if (!enabled) return AccountTrafficGrant(false, null, null)
            if (expiry == null) return AccountTrafficGrant(true, null, null)
            require(wallNow >= 0 && monotonicNow in 0..Long.MAX_VALUE - MAX_LIFETIME_MS && expiry > 0)
            val remaining = if (expiry > wallNow) (expiry - wallNow).coerceAtMost(MAX_LIFETIME_MS) else 0L
            val proposed = monotonicNow + remaining
            val deadline = if (previous?.wallExpiry == expiry && previous.monotonicDeadline != null)
                minOf(proposed, previous.monotonicDeadline) else proposed
            return AccountTrafficGrant(true, expiry, deadline)
        }
    }
}
