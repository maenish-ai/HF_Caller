package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LinkedMediaTargetTest {
    @Test fun selectedPinNeverFallsBackToAnotherOrReplacementPeer() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "picker-target-${UUID.randomUUID()}"
        val first = Peer("First", "+12025550101", "192.168.1.1", "a".repeat(64))
        val other = Peer("Other", "+12025550102", "192.168.1.2", "b".repeat(64))
        try {
            ChatStore(context, name).use { store ->
                store.pair(first)
                store.pair(other)
                val moved = first.copy(host = "192.168.1.9")
                store.pair(moved)
                val selected = store.queueForLinkedPin(first.pin, DirectConnection.IMAGE, byteArrayOf(1, 2, 3))
                assertEquals(moved.host, selected.host)
                assertEquals(1, store.pending(first.pin).size)
                assertTrue(store.pending(other.pin).isEmpty())
                store.unlink(first.number)
                val replacement = first.copy(pin = "c".repeat(64))
                store.pair(replacement)
                assertTrue(runCatching {
                    store.queueForLinkedPin(first.pin, DirectConnection.IMAGE, byteArrayOf(4))
                }.isFailure)
                assertTrue(store.pending(replacement.pin).isEmpty())
                assertTrue(store.pending(other.pin).isEmpty())
                assertEquals(1, store.pending(first.pin).size)
            }
        } finally { context.deleteDatabase(name) }
    }
}
