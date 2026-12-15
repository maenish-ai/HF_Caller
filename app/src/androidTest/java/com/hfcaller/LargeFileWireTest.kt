package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.*
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class LargeFileWireTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val a = "a".repeat(64)
    private val b = "b".repeat(64)
    private val bytes = ByteArray(LargeFileCodec.CHUNK_SIZE + 19) { (it % 251).toByte() }

    // In-memory duplex streams exercise the exact production framing, not TLS identity itself.
    private fun <T> exchange(receiver: LargeFileReceiveStore,
                             client: (DataInputStream,DataOutputStream)->T): T {
        val serverIn = PipedInputStream(128 * 1024)
        val clientOut = PipedOutputStream(serverIn)
        val clientIn = PipedInputStream(128 * 1024)
        val serverOut = PipedOutputStream(clientIn)
        val executor = Executors.newSingleThreadExecutor()
        val task = executor.submit {
            DataInputStream(serverIn).use { input ->
                DataOutputStream(serverOut).use { output ->
                    LargeFileWire.receive(input,output,receiver,a)
                }
            }
        }
        try {
            val result = DataInputStream(clientIn).use { input ->
                DataOutputStream(clientOut).use { output -> client(input,output) }
            }
            task.get(5,TimeUnit.SECONDS)
            return result
        } finally {
            clientIn.close(); clientOut.close(); serverIn.close(); serverOut.close()
            executor.shutdownNow()
        }
    }

    @Test fun explicitAcceptResumeAndCompleteAcrossSeparateExchanges() {
        val sendDb = "wire-send-${UUID.randomUUID()}"
        val receiveDb = "wire-recv-${UUID.randomUUID()}"
        try {
            LargeFileSendStore(context,a,{ it == b },sendDb).use { sender ->
                LargeFileReceiveStore(context,b,{ it == a },receiveDb).use { receiver ->
                    val m = sender.stage(ByteArrayInputStream(bytes),bytes.size.toLong(),"test.bin",null,b)
                    val id = m.transferId
                    assertEquals(FileReceiveState.OFFERED,exchange(receiver) { i,o -> LargeFileWire.offer(i,o,sender,b,id) })
                    assertEquals(FileSendState.STAGED,sender.progress(b,id)!!.state)
                    assertTrue(receiver.progress(a,id)!!.received.isEmpty())
                    receiver.accept(m)
                    assertEquals(FileReceiveState.ACCEPTED,exchange(receiver) { i,o -> LargeFileWire.offer(i,o,sender,b,id) })
                    assertTrue(exchange(receiver) { i,o -> LargeFileWire.chunk(i,o,sender,b,id) })
                    assertEquals(setOf(0),receiver.progress(a,id)!!.received)
                    assertTrue(exchange(receiver) { i,o -> LargeFileWire.chunk(i,o,sender,b,id) })
                    assertEquals(FileSendState.CHUNKS_ACKED,sender.progress(b,id)!!.state)
                    exchange(receiver) { i,o -> LargeFileWire.finish(i,o,sender,b,id) }
                    assertEquals(FileReceiveState.COMPLETE,receiver.progress(a,id)!!.state)
                    assertEquals(FileSendState.COMPLETE,sender.progress(b,id)!!.state)
                    val out = ByteArrayOutputStream()
                    receiver.export(a,id,out)
                    assertArrayEquals(bytes,out.toByteArray())
                    exchange(receiver) { i,o -> LargeFileWire.finish(i,o,sender,b,id) }
                }
            }
        } finally {
            context.deleteDatabase(sendDb); context.deleteDatabase(receiveDb)
        }
    }

    @Test fun unsupportedNegotiationWritesNoContent() {
        val db = "wire-negotiation-${UUID.randomUUID()}"
        try {
            LargeFileSendStore(context,a,{ it == b },db).use { sender ->
                val m = sender.stage(ByteArrayInputStream(bytes),bytes.size.toLong(),"test",null,b)
                val out = ByteArrayOutputStream()
                assertTrue(runCatching {
                    LargeFileWire.offer(DataInputStream(ByteArrayInputStream(byteArrayOf(0))),DataOutputStream(out),sender,b,m.transferId)
                }.isFailure)
                assertEquals(0,out.size())
            }
        } finally { context.deleteDatabase(db) }
    }

    @Test fun nonProgressingProviderRollsBackOutgoingSnapshot() {
        val db = "wire-stalled-" + UUID.randomUUID()
        try {
            LargeFileSendStore(context,a,{ it == b },db).use { sender ->
                var reads = 0
                val source = object : InputStream() {
                    override fun read() = -1
                    override fun read(out: ByteArray,off: Int,len: Int): Int {
                        check(++reads <= 3) { "Read did not terminate" }
                        if (reads == 1) {
                            out.fill(7,off,off+len)
                            return len
                        }
                        return 0
                    }
                }
                val failure = runCatching {
                    sender.stage(source,LargeFileCodec.CHUNK_SIZE.toLong()+1,"sample",null,b)
                }.exceptionOrNull()
                assertTrue(failure is IOException)
                assertEquals(2,reads)
                assertTrue(sender.list(b).isEmpty())
                assertEquals(0L,sender.storedPayloadBytes())
                val good = sender.stage(ByteArrayInputStream(bytes),bytes.size.toLong(),"valid",null,b)
                assertEquals(FileSendState.STAGED,sender.progress(b,good.transferId)!!.state)
            }
        } finally { context.deleteDatabase(db) }
    }

    @Test fun replayAfterLostChunkAckResumesWithoutDuplicatePayload() {
        val sendDb = "lost-ack-send-" + UUID.randomUUID()
        val receiveDb = "lost-ack-recv-" + UUID.randomUUID()
        try {
            LargeFileSendStore(context,a,{ it == b },sendDb).use { sender ->
                LargeFileReceiveStore(context,b,{ it == a },receiveDb).use { receiver ->
                    val m = sender.stage(ByteArrayInputStream(bytes),bytes.size.toLong(),"retry.bin",null,b)
                    val id = m.transferId
                    assertEquals(FileReceiveState.OFFERED,exchange(receiver) { i,o -> LargeFileWire.offer(i,o,sender,b,id) })
                    receiver.accept(m)
                    assertEquals(FileReceiveState.ACCEPTED,exchange(receiver) { i,o -> LargeFileWire.offer(i,o,sender,b,id) })
                    val first = requireNotNull(sender.nextChunk(b,id))
                    try {
                        assertEquals(0,first.first)
                        assertTrue(receiver.receive(a,id,first.second))
                    } finally { first.second.fill(0) }
                    // Simulate a committed receiver write whose ACK never reached the sender.
                    assertTrue(sender.progress(b,id)!!.acknowledged.isEmpty())
                    assertTrue(exchange(receiver) { i,o -> LargeFileWire.chunk(i,o,sender,b,id) })
                    assertEquals(setOf(0),sender.progress(b,id)!!.acknowledged)
                    assertEquals(setOf(0),receiver.progress(a,id)!!.received)
                    assertTrue(exchange(receiver) { i,o -> LargeFileWire.chunk(i,o,sender,b,id) })
                    exchange(receiver) { i,o -> LargeFileWire.finish(i,o,sender,b,id) }
                    val out = ByteArrayOutputStream()
                    receiver.export(a,id,out)
                    assertArrayEquals(bytes,out.toByteArray())
                }
            }
        } finally { context.deleteDatabase(sendDb); context.deleteDatabase(receiveDb) }
    }

    @Test fun authenticatedRecipientCancellationReleasesIncompleteSnapshot() {
        val sendDb = "declined-send-" + UUID.randomUUID()
        val receiveDb = "declined-recv-" + UUID.randomUUID()
        try {
            LargeFileSendStore(context,a,{ it == b },sendDb).use { sender ->
                LargeFileReceiveStore(context,b,{ it == a },receiveDb).use { receiver ->
                    val m = sender.stage(ByteArrayInputStream(bytes),bytes.size.toLong(),"declined.bin",null,b)
                    val id = m.transferId
                    assertEquals(FileReceiveState.OFFERED,exchange(receiver) { i,o -> LargeFileWire.offer(i,o,sender,b,id) })
                    receiver.cancel(a,id)
                    assertTrue(runCatching { sender.remoteCancelled(b,id,ByteArray(32)) }.isFailure)
                    assertEquals(FileSendState.STAGED,sender.progress(b,id)!!.state)
                    assertEquals(bytes.size.toLong(),sender.storedPayloadBytes())
                    assertEquals(FileReceiveState.CANCELLED,exchange(receiver) { i,o -> LargeFileWire.offer(i,o,sender,b,id) })
                    val final = sender.progress(b,id)!!
                    assertEquals(FileSendState.CANCELLED,final.state)
                    assertTrue(final.remoteCancelConfirmed)
                    assertEquals(0L,sender.storedPayloadBytes())
                    assertTrue(runCatching { sender.nextChunk(b,id) }.isFailure)
                }
            }
        } finally { context.deleteDatabase(sendDb); context.deleteDatabase(receiveDb) }
    }
}
