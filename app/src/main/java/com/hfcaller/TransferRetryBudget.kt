package com.hfcaller

import java.io.EOFException
import java.net.SocketException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException

/** A bounded retry budget belongs to one explicit user transfer, never to background work. */
internal class TransferRetryBudget(private val maxRetries: Int = 6) {
    init { require(maxRetries in 0..12) }
    private var used = 0

    fun nextDelay(failure: Throwable): Long? {
        if (failure is SSLException ||
            failure !is EOFException && failure !is SocketException && failure !is SocketTimeoutException) return null
        if (used >= maxRetries) return null
        val delay = (250L shl used.coerceAtMost(4)).coerceAtMost(4_000L)
        used++
        return delay
    }
}
