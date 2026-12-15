package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
import java.security.KeyStore
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class DirectConnectionTest {
    @Test
    fun pairedDevicesTransferTextAndImageAndEmitIncomingMessageEventButRejectANewIdentity() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sender = "sender-${UUID.randomUUID()}"
        val receiver = "receiver-${UUID.randomUUID()}"
        val stranger = "stranger-${UUID.randomUUID()}"
        val testPort = ServerSocket(0).use { it.localPort }

        try {
            ChatStore(context, sender).use { sendingStore ->
                ChatStore(context, receiver).use { receivingStore ->
                    val sendingIdentity = PeerIdentity(sender)
                    val receivingIdentity = PeerIdentity(receiver)
                    val peer = Peer("Receiver", "+12025550114", "127.0.0.1", receivingIdentity.pin)
                    receivingStore.pair(Peer("Sender", "+12025550115", "127.0.0.1", sendingIdentity.pin))
                    sendingStore.pair(peer)

                    DirectConnection(receivingIdentity, receivingStore, testPort).use { receivingConnection ->
                        receivingConnection.start()
                        eventually { receivingConnection.available.value == true }

                        val incomingPeer = CompletableDeferred<Peer>()
                        val messageObserver = CoroutineScope(Dispatchers.IO).launch(
                            start = CoroutineStart.UNDISPATCHED
                        ) {
                            receivingConnection.receivedMessages.collect { incomingPeer.complete(it) }
                        }
                        try {
                            val text = "مرحبًا".toByteArray()
                            val image = byteArrayOf(1, 2, 3)
                            val file = AttachmentCodec.encode("test.txt", "text/plain", byteArrayOf(42))
                            // Queue the file first: legacy text/image must still be delivered first.
                            sendingStore.queue(peer, DirectConnection.FILE, file)
                            sendingStore.queue(peer, DirectConnection.TEXT, text)
                            sendingStore.queue(peer, DirectConnection.IMAGE, image)

                            DirectConnection(PeerIdentity(stranger), sendingStore, testPort).use { denied ->
                                denied.send(peer)
                                eventually { denied.status.value.isNotEmpty() }
                                assertTrue(receivingStore.messages(sendingIdentity.pin).isEmpty())
                                assertEquals(3, sendingStore.pending(peer.pin).size)
                            }

                            DirectConnection(sendingIdentity, sendingStore, testPort).use { sendingConnection ->
                                sendingConnection.send(peer)
                                eventually { sendingStore.pending(peer.pin).isEmpty() }
                            }

                            val notifiedPeer = runBlocking {
                                withTimeout(20_000L) { incomingPeer.await() }
                            }
                            assertEquals(sendingIdentity.pin, notifiedPeer.pin)
                            val received = receivingStore.messages(sendingIdentity.pin)
                            assertEquals(3, received.size)
                            assertArrayEquals(text, received[0].bytes)
                            assertArrayEquals(image, received[1].bytes)
                            assertArrayEquals(file, received[2].bytes)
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

    @Test fun managedGrantAndVisibleReceiverGateAllowOnlyCurrentAuthorizedTraffic() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val sender="gate-sender-${UUID.randomUUID()}"
        val receiver="gate-receiver-${UUID.randomUUID()}"
        val port=ServerSocket(0).use{it.localPort}
        try {
            ChatStore(context,sender).use{sending->
                ChatStore(context,receiver).use{receiving->
                    val a=PeerIdentity(sender);val b=PeerIdentity(receiver)
                    val peer=Peer("Receiver","+12025550114","127.0.0.1",b.pin)
                    sending.pair(peer)
                    receiving.pair(Peer("Sender","+12025550115","127.0.0.1",a.pin))
                    DirectConnection(b,receiving,port,requireForegroundReceiver=true).use{server->
                        server.setAccountEnabled(true,System.currentTimeMillis()-1000)
                        server.foreground=true
                        server.start()
                        eventually{server.available.value==true}
                        DirectConnection(a,sending,port).use{client->
                            sending.queue(peer,DirectConnection.TEXT,"one".toByteArray())
                            client.send(peer)
                            eventually{client.status.value.isNotBlank()}
                            assertFalse(server.isAccountTrafficAllowed())
                            assertTrue(receiving.messages(a.pin).isEmpty())
                            assertEquals(1,sending.pending(peer.pin).size)
                            server.setAccountEnabled(true,System.currentTimeMillis()+60_000)
                            server.foreground=false
                            client.status.value=""
                            // Explicit retries do not wait for the automatic backoff.
                            eventually{client.send(peer);client.status.value.isNotBlank()}
                            assertTrue(receiving.messages(a.pin).isEmpty())
                            server.foreground=true
                            eventually{client.send(peer);sending.pending(peer.pin).isEmpty()}
                            assertEquals(1,receiving.messages(a.pin).size)
                        }
                    }
                }
            }
        }finally{
            context.deleteDatabase(sender);context.deleteDatabase(receiver)
            KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(sender);deleteEntry(receiver)}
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
