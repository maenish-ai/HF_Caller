package com.hfcaller

import org.junit.Assert.*
import org.junit.Test
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.CancellationException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException

class TransferRetryBudgetTest {
    @Test fun retryIsBoundedAcrossAllExchangesOfOneUserAction() {
        val retryable = listOf(EOFException(), SocketTimeoutException(), SocketException(),
            ConnectException(), NoRouteToHostException())
        for (limit in 0..12) for (failure in retryable) {
            val budget = TransferRetryBudget(limit)
            repeat(limit) { attempt ->
                assertEquals(250L shl attempt.coerceAtMost(4), budget.nextDelay(failure))
            }
            repeat(3) { assertNull(budget.nextDelay(failure)) }
        }
    }

    @Test fun securityAndProtocolFailuresNeverRetryOrConsumeBudget() {
        val budget = TransferRetryBudget(1)
        for (failure in listOf(SSLHandshakeException("pin"), SSLException("protocol"),
            IllegalArgumentException(), IOException(), IllegalStateException(),
            CancellationException(), UnknownHostException())) {
            assertNull(budget.nextDelay(failure))
        }
        assertEquals(250L, budget.nextDelay(EOFException()))
        assertNull(budget.nextDelay(SocketException()))
    }

    @Test fun invalidBudgetRejected() {
        for (limit in listOf(-1,13,Int.MAX_VALUE)) {
            assertTrue(runCatching { TransferRetryBudget(limit) }.isFailure)
        }
    }
}
