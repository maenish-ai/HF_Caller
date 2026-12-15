package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LargeFileReceiveStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val sender = "a".repeat(64)
    private val local = "b".repeat(64)
    private val content = ByteArray(LargeFileCodec.CHUNK_SIZE + 3) { (it % 251).toByte() }

    private fun manifest() = LargeFileCodec.build(ByteArrayInputStream(content), content.size.toLong(),
        "file.bin", null, sender, local)

    private fun frame(m: LargeFileManifest, index: Int): ByteArray {
        val start = index * LargeFileCodec.CHUNK_SIZE
        return LargeFileCodec.encodeChunk(m, index,
            content.copyOfRange(start, start + LargeFileCodec.chunkLength(m.size, index)), sender)
    }

    @Test fun explicitAcceptResumeVerifyExportAndCancel() {
        val name = "large-receive-${UUID.randomUUID()}"
        val m = manifest()
        val id = m.transferId
        val offer = LargeFileCodec.encodeManifest(m)
        try {
            LargeFileReceiveStore(context, local, { it == sender }, name).use { store ->
                assertEquals(FileOfferResult(FileReceiveState.OFFERED,true),store.offerDetailed(offer,sender))
                assertEquals(FileOfferResult(FileReceiveState.OFFERED,false),store.offerDetailed(offer,sender))
                assertTrue(runCatching { store.receive(sender, id, frame(m, 1)) }.isFailure)
                assertTrue(runCatching { store.accept(m.copy(name = "changed.bin")) }.isFailure)
                store.accept(m)
                assertTrue(store.receive(sender, id, frame(m, 1)))
                assertFalse(store.receive(sender, id, frame(m, 1)))
                assertTrue(runCatching { store.finish(sender, id) }.isFailure)
                assertTrue(runCatching { store.export(sender, id, ByteArrayOutputStream()) }.isFailure)
            }
            LargeFileReceiveStore(context, local, { it == sender }, name).use { store ->
                assertEquals(setOf(1), store.progress(sender, id)!!.received)
                assertTrue(store.receive(sender, id, frame(m, 0)))
                store.finish(sender, id)
                val output = ByteArrayOutputStream()
                store.export(sender, id, output)
                assertArrayEquals(content, output.toByteArray())
                assertEquals(FileReceiveState.COMPLETE, store.offer(offer, sender))
                assertTrue(runCatching { store.offer(LargeFileCodec.encodeManifest(m.copy(name = "changed.bin")), sender) }.isFailure)
                store.cancel(sender, id)
                assertEquals(FileReceiveState.CANCELLED, store.offer(offer, sender))
                assertTrue(store.progress(sender, id)!!.received.isEmpty())
                assertTrue(runCatching { store.accept(m) }.isFailure)
                assertTrue(runCatching { store.receive(sender, id, frame(m, 1)) }.isFailure)
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun remoteCancellationRequiresExactSenderAndManifestAndCannotDeleteCompletedFile() {
        val name = "large-remote-cancel-${UUID.randomUUID()}"
        val m = manifest()
        val complete = manifest()
        try {
            LargeFileReceiveStore(context,local,{it==sender || it=="c".repeat(64)},name).use { store ->
                store.offer(LargeFileCodec.encodeManifest(m),sender)
                store.accept(m)
                store.receive(sender,m.transferId,frame(m,0))
                val digest = LargeFileCodec.manifestDigest(m)
                assertTrue(runCatching { store.cancelFromSender("c".repeat(64),m.transferId,digest) }.isFailure)
                assertTrue(runCatching { store.cancelFromSender(sender,m.transferId,ByteArray(32)) }.isFailure)
                assertEquals(setOf(0),store.progress(sender,m.transferId)!!.received)
                store.cancelFromSender(sender,m.transferId,digest)
                store.cancelFromSender(sender,m.transferId,digest)
                assertEquals(FileReceiveState.CANCELLED,store.progress(sender,m.transferId)!!.state)
                assertTrue(store.progress(sender,m.transferId)!!.received.isEmpty())
                assertTrue(runCatching { store.receive(sender,m.transferId,frame(m,1)) }.isFailure)
                store.offer(LargeFileCodec.encodeManifest(complete),sender)
                store.accept(complete)
                complete.chunkHashes.indices.forEach { store.receive(sender,complete.transferId,frame(complete,it)) }
                store.finish(sender,complete.transferId)
                assertTrue(runCatching { store.cancelFromSender(sender,complete.transferId,LargeFileCodec.manifestDigest(complete)) }.isFailure)
                assertEquals(FileReceiveState.COMPLETE,store.progress(sender,complete.transferId)!!.state)
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun invalidWholeHashCannotCompleteAndUnpairedSenderIsRejected() {
        val name = "large-integrity-${UUID.randomUUID()}"
        val m = manifest().copy(wholeHash = "0".repeat(64))
        try {
            var paired = true
            LargeFileReceiveStore(context, local, { paired && it == sender }, name).use { store ->
                store.offer(LargeFileCodec.encodeManifest(m), sender)
                store.accept(m)
                paired = false
                assertTrue(runCatching { store.receive(sender, m.transferId, frame(m, 0)) }.isFailure)
                paired = true
                store.receive(sender, m.transferId, frame(m, 0))
                store.receive(sender, m.transferId, frame(m, 1))
                assertTrue(runCatching { store.finish(sender, m.transferId) }.isFailure)
                assertEquals(FileReceiveState.ACCEPTED, store.progress(sender, m.transferId)!!.state)
                assertTrue(runCatching { store.export(sender, m.transferId, ByteArrayOutputStream()) }.isFailure)
            }
        } finally { context.deleteDatabase(name) }
    }
}
