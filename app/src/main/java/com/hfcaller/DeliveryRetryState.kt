package com.hfcaller

/** Monotonic-time exponential backoff for automatic delivery; explicit sends may retry immediately. */
internal data class DeliveryRetryState(
    val failures: Int = 0,
    val retryAtMillis: Long = 0L
) {
    init { require(failures in 0..6 && retryAtMillis >= 0L) }

    fun canRetry(nowMillis: Long): Boolean = nowMillis >= 0L && nowMillis >= retryAtMillis

    fun failed(nowMillis: Long): DeliveryRetryState {
        require(nowMillis >= 0L)
        val count = (failures + 1).coerceAtMost(6)
        val delay = (15_000L shl (count - 1)).coerceAtMost(300_000L)
        return DeliveryRetryState(count, nowMillis.coerceAtMost(Long.MAX_VALUE - delay) + delay)
    }
}
