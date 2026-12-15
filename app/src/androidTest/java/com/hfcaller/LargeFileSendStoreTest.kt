package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LargeFileSendStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val local = "a".repeat(64)
    private val peer = "b".repeat(64)
    private val other = "c".repeat(64)
    private val bytes = ByteArray(LargeFileCodec.CHUNK_SIZE + 7) { (it % 251).toByte() }
    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

    @Test fun stagedSnapshotResumesOnlyForExactAcceptedPeerAndCompletesAfterAllAcks() {
        val db = "outgoing-${UUID.randomUUID()}"
        try {
            lateinit var m: LargeFileManifest
            LargeFileSendStore(context,local,{ it == peer || it == other },db).use { store ->
                m = store.stage(ByteArrayInputStream(bytes),bytes.size.toLong(),"test.bin",null,peer)
                assertTrue(runCatching { store.nextChunk(peer,m.transferId) }.isFailure)
                assertTrue(runCatching { store.remoteAccepted(other,m.transferId,LargeFileCodec.manifestDigest(m)) }.isFailure)
                assertTrue(runCatching { store.remoteAccepted(peer,m.transferId,ByteArray(32)) }.isFailure)
                store.remoteAccepted(peer,m.transferId,LargeFileCodec.manifestDigest(m))
                val (index,frame) = store.nextChunk(peer,m.transferId)!!
                assertEquals(0,index)
                assertArrayEquals(bytes.copyOfRange(0,LargeFileCodec.CHUNK_SIZE),
                    LargeFileCodec.decodeChunk(m,frame,local,peer).bytes)
                assertTrue(runCatching { store.acknowledge(peer,m.transferId,index,ByteArray(32)) }.isFailure)
                store.acknowledge(peer,m.transferId,index,digest(frame))
                assertTrue(runCatching { store.complete(peer,m.transferId,LargeFileCodec.manifestDigest(m)) }.isFailure)
            }
            LargeFileSendStore(context,local,{ it == peer },db).use { store ->
                assertEquals(setOf(0),store.progress(peer,m.transferId)!!.acknowledged)
                val (index,frame) = store.nextChunk(peer,m.transferId)!!
                assertEquals(1,index)
                store.acknowledge(peer,m.transferId,index,digest(frame))
                assertEquals(FileSendState.CHUNKS_ACKED,store.progress(peer,m.transferId)!!.state)
                assertNull(store.nextChunk(peer,m.transferId))
                store.complete(peer,m.transferId,LargeFileCodec.manifestDigest(m))
                assertEquals(FileSendState.COMPLETE,store.progress(peer,m.transferId)!!.state)
                assertEquals(setOf(0,1),store.progress(peer,m.transferId)!!.acknowledged)
            }
        } finally { context.deleteDatabase(db) }
    }

    @Test fun sourceLengthFailureRollsBackAndUnlinkedPeerCannotResume() {
        val db = "outgoing-failure-${UUID.randomUUID()}"
        try {
            var paired = true
            LargeFileSendStore(context,local,{ paired && it == peer },db).use { store ->
                repeat(10) {
                    assertTrue(runCatching {
                        store.stage(ByteArrayInputStream(bytes),bytes.size.toLong()+1,"bad",null,peer)
                    }.isFailure)
                }
                val m = store.stage(ByteArrayInputStream(bytes),bytes.size.toLong(),"test",null,peer)
                store.remoteAccepted(peer,m.transferId,LargeFileCodec.manifestDigest(m))
                paired = false
                assertTrue(runCatching { store.nextChunk(peer,m.transferId) }.isFailure)
                store.cancel(peer,m.transferId)
                paired = true
                assertTrue(runCatching { store.offer(peer,m.transferId) }.isFailure)
                assertEquals(FileSendState.CANCELLED,store.progress(peer,m.transferId)!!.state)
            }
        } finally { context.deleteDatabase(db) }
    }
}
