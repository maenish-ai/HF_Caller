package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.cancel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class DirectConnectionTest {
    @Test
    fun pairedDevicesTransferTextAndImageButRejectANewIdentity() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sender = "sender-${UUID.randomUUID()}"
        val receiver = "receiver-${UUID.randomUUID()}"
        val stranger = "stranger-${UUID.randomUUID()}"
        try {
            ChatStore(context, sender).use { sendingStore ->
                ChatStore(context, receiver).use { receivingStore ->
                    val sendingIdentity = PeerIdentity(sender)
                    val receivingIdentity = PeerIdentity(receiver)
                    val peer = Peer("Receiver", "+12025550114", "127.0.0.1", receivingIdentity.pin)
                    receivingStore.pair(Peer("Sender", "+12025550115", "127.0.0.1", sendingIdentity.pin))
                    sendingStore.pair(peer)
                    DirectConnection(receivingIdentity, receivingStore).use { receivingConnection ->
                        receivingConnection.start()
                        eventually { receivingConnection.available.value == true }
                        val incomingPeer = kotlinx.coroutines.CompletableDeferred<Peer>()
                        val messageObserver = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch(
                            start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED
                        ) {
                            receivingConnection.receivedMessages.collect { incomingPeer.complete(it) }
                        }
                        try {
                        val text = "مرحبًا".toByteArray()
                        val image = byteArrayOf(1, 2, 3)
                        sendingStore.queue(peer, DirectConnection.TEXT, text)
                        sendingStore.queue(peer, DirectConnection.IMAGE, image)
                        DirectConnection(PeerIdentity(stranger), sendingStore).use { denied ->
                            denied.send(peer)
                            eventually { denied.status.value.isNotEmpty() }
                            assertTrue(receivingStore.messages(sendingIdentity.pin).isEmpty())
                            assertEquals(2, sendingStore.pending(peer.pin).size)
                        }
                        DirectConnection(sendingIdentity, sendingStore).use { sendingConnection ->
                            sendingConnection.send(peer)
                            eventually { sendingStore.pending(peer.pin).isEmpty() }
                        }
                        val notifiedPeer = kotlinx.coroutines.runBlocking {
                            kotlinx.coroutines.withTimeout(20_000) { incomingPeer.await() }
                        }
                        assertEquals(sendingIdentity.pin, notifiedPeer.pin)
                        val received = receivingStore.messages(sendingIdentity.pin)
                        assertEquals(2, received.size)
                        assertArrayEquals(text, received[0].bytes)
                        assertArrayEquals(image, received[1].bytes)
                        assertFalse(received[0].outgoing)
                        } finally {
                            messageObserver.cancel()
                        }
                    }
                }
            }
        } finally {
            context.deleteDatabase(sender)
            context.deleteDatabase(receiver)
            KeyStore.getInstance("AndroidKeyStore").apply {
                load(null)
                listOf(sender, receiver, stranger).forEach(::deleteEntry)
            }
        }
    }

    private fun eventually(condition: () -> Boolean) {
        repeat(200) {
            if (condition()) return
            Thread.sleep(100)
        }
        throw AssertionError("The expected connection state did not arrive")
    }
}
