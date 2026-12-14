package com.hfcaller

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeliveryRetryStateTest {
    @Test fun firstFailureDelaysAutomaticRetry() {
        val state = DeliveryRetryState().failed(1000)
        assertEquals(16_000L, state.retryAtMillis)
        assertFalse(state.canRetry(15_999))
        assertTrue(state.canRetry(16_000))
    }

    @Test fun repeatedFailuresBackOffAndCapAtFiveMinutes() {
        var state = DeliveryRetryState()
        val expected = listOf(15_000L, 30_000L, 60_000L, 120_000L, 240_000L, 300_000L, 300_000L)
        expected.forEach { delay ->
            state = state.failed(1000L)
            assertEquals(1000L + delay, state.retryAtMillis)
        }
        assertEquals(6, state.failures)
    }

    @Test fun successfulDeliveryCanResetBackoff() {
        assertTrue(DeliveryRetryState().canRetry(0L))
    }
}
