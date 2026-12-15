package com.hfcaller

import org.junit.Assert.*
import org.junit.Test

class RetryWorkPolicyTest {
    @Test fun boundedDistinctWorkersAndRelease() {
        val gate=RetryWorkGate<String>(2)
        assertTrue(gate.tryStart("a"));assertFalse(gate.tryStart("a"))
        assertTrue(gate.tryStart("b"));assertFalse(gate.tryStart("c"))
        gate.finish("a");assertTrue(gate.tryStart("c"))
        gate.finish("a");assertFalse(gate.tryStart("d"))
        gate.finish("b");assertTrue(gate.tryStart("d"))
    }
    @Test fun rotatesAndHandlesRemovedKeys() {
        val round=RetryRound<String>()
        assertEquals(listOf("a","b","c"),round.order(listOf("c","a","b","b")))
        assertEquals(listOf("b","c","a"),round.order(listOf("c","a","b")))
        assertEquals(listOf("c","a"),round.order(listOf("c","a")))
        assertEquals(listOf("a","c"),round.order(listOf("c","a")))
        assertTrue(round.order(emptyList()).isEmpty())
    }
    @Test fun boundedBackoff() {
        assertEquals(listOf(1000L,2000L,4000L,8000L,16000L,30000L,30000L),
            (1..7).map(ListenerRetryPolicy::delayMillis))
        assertEquals(30000L,ListenerRetryPolicy.delayMillis(Int.MAX_VALUE))
    }
}
