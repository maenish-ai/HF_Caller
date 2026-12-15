package com.hfcaller

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class TransferRunGateTest {
    @Test fun capacityPauseAndStaleCompletion() {
        repeat(100) {
            val gate = TransferRunGate()
            val a = requireNotNull(gate.begin("a","id"))
            val b = requireNotNull(gate.begin("b","id"))
            assertNull(gate.begin("a","id"))
            assertNull(gate.begin("c","id"))
            gate.pause("a","id")
            assertFalse(gate.allowed(a))
            assertTrue(gate.allowed(b))
            assertTrue(gate.finish(a))
            val next = requireNotNull(gate.begin("a","id"))
            assertFalse(gate.finish(a))
            assertTrue(gate.allowed(next))
            assertFalse(gate.allowed(a))
            gate.pauseAll()
            assertFalse(gate.allowed(next))
            assertFalse(gate.allowed(b))
            assertTrue(gate.finish(next))
            assertTrue(gate.finish(b))
        }
    }

    @Test fun concurrentDuplicateAdmissionHasOneWinner() {
        val pool = Executors.newFixedThreadPool(4)
        try {
            val gate = TransferRunGate()
            repeat(100) {
                val contenders = (1..8).map {
                    pool.submit<TransferRunGate.Lease?> { gate.begin("peer","transfer") }
                }
                val winners = contenders.mapNotNull { it.get(5,TimeUnit.SECONDS) }
                assertEquals(1,winners.size)
                assertTrue(gate.finish(winners.single()))
            }
        } finally { pool.shutdownNow() }
    }
}
