package com.hfcaller
import org.junit.Assert.*
import org.junit.Test
class NetworkChangePolicyTest {
    @Test fun duplicateAndStaleLossDoNotOverrideCurrentNetwork(){
        val p=NetworkChangePolicy()
        assertEquals(NetworkObservation.UNKNOWN,p.observation())
        assertFalse(p.lost(1));assertTrue(p.available(1));assertFalse(p.available(1))
        assertTrue(p.available(2));assertFalse(p.lost(1))
        assertEquals(NetworkObservation.AVAILABLE,p.observation())
        assertTrue(p.lost(2));assertFalse(p.lost(2))
        assertEquals(NetworkObservation.UNAVAILABLE,p.observation())
        assertTrue(p.available(1))
    }
}
