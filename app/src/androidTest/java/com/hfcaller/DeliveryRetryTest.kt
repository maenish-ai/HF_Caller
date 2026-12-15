package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
import java.security.KeyStore
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class DeliveryRetryTest {
    @Test
    fun failedConnectionRetainsQueueAndRetryAcknowledgesAlreadyStoredMessageWithoutDuplicate() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sender = "retry-sender-${UUID.randomUUID()}"
        val receiver = "retry-receiver-${UUID.randomUUID()}"

        try {
            ChatStore(context, sender).use { sendingStore ->
                ChatStore(context, receiver).use { receivingStore ->
                    val sendingIdentity = PeerIdentity(sender)
                    val receivingIdentity = PeerIdentity(receiver)
                    val peer = Peer("Receiver", "+12025550114", "127.0.0.1", receivingIdentity.pin)
                    receivingStore.pair(Peer("Sender", "+12025550115", "127.0.0.1", sendingIdentity.pin))
                    sendingStore.pair(peer)
                    val payload = "retry".toByteArray()
                    sendingStore.queue(peer, DirectConnection.TEXT, payload)
                    val pending = sendingStore.pending(peer.pin).single()

                    // Reserve a loopback port without a TLS listener: handshake must fail.
                    val port = ServerSocket(0).use { unavailable ->
                        val reservedPort = unavailable.localPort
                        DirectConnection(sendingIdentity, sendingStore, reservedPort).use { connection ->
                            connection.send(peer)
                            unavailable.soTimeout = 20_000
                            unavailable.accept().close()
                            eventually { connection.status.value.isNotEmpty() }
                            assertEquals(pending.id, sendingStore.pending(peer.pin).single().id)
                            assertTrue(receivingStore.messages(sendingIdentity.pin).isEmpty())
                        }
                        reservedPort
                    }

                    // Model persistence before a lost acknowledgement, without changing wire protocol.
                    receivingStore.receive(sendingIdentity.pin, pending.id, pending.kind, pending.bytes)
                    // An exact replay is idempotent, but a reused ID with different bytes must fail.
                    receivingStore.receive(sendingIdentity.pin, pending.id, pending.kind, pending.bytes)
                    assertTrue(
                        runCatching {
                            receivingStore.receive(sendingIdentity.pin, pending.id, pending.kind, "tampered".toByteArray())
                        }.isFailure
                    )
                    assertArrayEquals(payload, receivingStore.messages(sendingIdentity.pin).single().bytes)
                    DirectConnection(receivingIdentity, receivingStore, port).use { listener ->
                        listener.start()
                        eventually { listener.available.value == true }
                        DirectConnection(sendingIdentity, sendingStore, port).use { connection ->
                            assertTrue(peer.pin in sendingStore.pendingPeerPins())
                            connection.retryPending()
                            eventually { sendingStore.pending(peer.pin).isEmpty() }
                            assertTrue(peer.pin !in sendingStore.pendingPeerPins())
                            val received = receivingStore.messages(sendingIdentity.pin).single()
                            assertEquals(pending.id, received.id)
                            assertArrayEquals(payload, received.bytes)
                            assertTrue(sendingStore.messages(peer.pin).single().delivered)
                        }
                    }
                }
            }
        } finally {
            context.deleteDatabase(sender)
            context.deleteDatabase(receiver)
            KeyStore.getInstance("AndroidKeyStore").apply {
                load(null)
                listOf(sender, receiver).forEach(::deleteEntry)
            }
        }
    }

    @Test fun listenerRecoversAfterOccupiedPortWithoutSecondStart() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val name="listener-retry-${UUID.randomUUID()}"
        try {
            ChatStore(context,name).use{store->
                ServerSocket(0).use{reserved->
                    DirectConnection(PeerIdentity(name),store,reserved.localPort).use{listener->
                        listener.start();listener.start()
                        eventually{listener.available.value==false}
                        reserved.close()
                        eventually{listener.available.value==true}
                    }
                }
            }
        }finally{
            context.deleteDatabase(name)
            KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(name)}
        }
    }

    @Test fun metadataQueuePreservesOrderAndAcknowledgementScope() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "metadata-queue-" + UUID.randomUUID()
        val a = Peer("A", "+12025550101", "127.0.0.1", "a".repeat(64))
        val b = Peer("B", "+12025550102", "127.0.0.1", "b".repeat(64))
        try {
            ChatStore(context,name).use { store ->
                store.pair(a)
                store.pair(b)
                store.queue(a, DirectConnection.TEXT, "first".toByteArray())
                store.queue(a, DirectConnection.IMAGE, byteArrayOf(1,2,3))
                store.queue(a, DirectConnection.FILE, AttachmentCodec.encode("file.bin",null,byteArrayOf(4)))
                store.queue(b, DirectConnection.TEXT, "other".toByteArray())
                val originals = store.pending(a.pin, attachmentOnly=false)
                val refs = store.pendingRefs(a.pin, attachmentOnly=false)
                assertEquals(originals.map { PendingMessageRef(it.id,it.kind) },refs)
                assertEquals(refs.take(1),store.pendingRefs(a.pin,false,1))
                assertEquals(1,store.pendingRefs(a.pin,true).size)
                val first = refs.first()
                assertArrayEquals(originals.first().bytes,store.pendingOriginal(a.pin,first.id,first.kind))
                store.acknowledge(b.pin,first.id)
                assertEquals(refs,store.pendingRefs(a.pin,false))
                store.acknowledge(a.pin,first.id)
                assertEquals(refs.drop(1),store.pendingRefs(a.pin,false))
                assertEquals(1,store.pendingRefs(b.pin,false).size)
                assertTrue(store.pendingOriginal(a.pin,first.id,first.kind)==null)
            }
        } finally { context.deleteDatabase(name) }
    }

    private fun eventually(condition: () -> Boolean) {
        repeat(200) {
            if (condition()) return
            Thread.sleep(100)
        }
        throw AssertionError("The expected delivery state did not arrive")
    }
}
