package com.hfcaller

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream

class LargeFileCodecTest {
    private val sender = "a".repeat(64)
    private val receiver = "b".repeat(64)
    private val bytes = ByteArray(LargeFileCodec.CHUNK_SIZE + 9) { (it % 251).toByte() }

    private fun manifest() = LargeFileCodec.build(ByteArrayInputStream(bytes), bytes.size.toLong(),
        "../unsafe", "application/octet-stream", sender, receiver)

    @Test fun independentChunksAndManifestBindPeerIdentityAndExactContent() {
        val m = manifest()
        assertEquals("attachment.bin", m.name)
        assertEquals(2, m.chunkHashes.size)
        val frame = LargeFileCodec.encodeManifest(m)
        assertEquals(m, LargeFileCodec.decodeManifest(frame, sender, receiver))
        assertTrue(runCatching { LargeFileCodec.decodeManifest(frame, receiver, sender) }.isFailure)
        assertTrue(runCatching { LargeFileCodec.decodeManifest(frame + byteArrayOf(0), sender, receiver) }.isFailure)
        val final = bytes.copyOfRange(LargeFileCodec.CHUNK_SIZE, bytes.size)
        val chunk = LargeFileCodec.encodeChunk(m, 1, final, sender)
        val decoded = LargeFileCodec.decodeChunk(m, chunk, sender, receiver)
        assertEquals(1, decoded.index)
        assertArrayEquals(final, decoded.bytes)
        assertTrue(runCatching {
            LargeFileCodec.decodeChunk(m, chunk.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }, sender, receiver)
        }.isFailure)
        assertTrue(runCatching { LargeFileCodec.decodeChunk(m.copy(name = "different.bin"), chunk, sender, receiver) }.isFailure)
        assertTrue(runCatching { LargeFileCodec.decodeChunk(m, chunk, sender, "c".repeat(64)) }.isFailure)
        assertTrue(runCatching { LargeFileCodec.encodeChunk(m, 1, ByteArray(9), sender) }.isFailure)
    }

    @Test fun boundsAndSourceLengthAreStrict() {
        assertEquals(LargeFileCodec.CHUNK_SIZE, LargeFileCodec.chunkLength(LargeFileCodec.MAX_FILE, 511))
        assertTrue(runCatching { LargeFileCodec.chunkLength(LargeFileCodec.MAX_FILE, 512) }.isFailure)
        assertTrue(runCatching { LargeFileCodec.chunkLength(Long.MAX_VALUE, 0) }.isFailure)
        for (size in listOf(0L, bytes.size.toLong() - 1, bytes.size.toLong() + 1, LargeFileCodec.MAX_FILE + 1)) {
            assertTrue(runCatching {
                LargeFileCodec.build(ByteArrayInputStream(bytes), size, "test", null, sender, receiver)
            }.isFailure)
        }
    }

    @Test fun nonProgressingProviderFailsBeforeBuildingManifest() {
        var reads = 0
        val input = object : java.io.InputStream() {
            override fun read() = -1
            override fun read(b: ByteArray,off: Int,len: Int): Int {
                check(++reads <= 2) { "Read loop did not stop" }
                return 0
            }
        }
        val result = runCatching {
            LargeFileCodec.build(input,64,"sample.bin",null,sender,receiver)
        }
        assertTrue(result.exceptionOrNull() is java.io.IOException)
        assertEquals(1,reads)
    }
}
