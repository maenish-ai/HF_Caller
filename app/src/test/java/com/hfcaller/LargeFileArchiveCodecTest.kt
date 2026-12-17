package com.hfcaller

import org.junit.Assert.*
import org.junit.Test
import java.io.*

class LargeFileArchiveCodecTest {
    @Test fun authenticatedSectionsAndTruncation(){
        val secret="this is a test passphrase".toCharArray()
        val raw=ByteArray(65537){it.toByte()}
        val m=LargeFileCodec.build(ByteArrayInputStream(raw),raw.size.toLong(),"test.bin",null,"a".repeat(64),"b".repeat(64))
        val out=ByteArrayOutputStream()
        LargeFileArchiveCodec.write(out,secret,m){i->raw.copyOfRange(i*65536,minOf(raw.size,(i+1)*65536))}
        val archive=out.toByteArray()
        val restored=ByteArrayOutputStream()
        LargeFileArchiveCodec.read(ByteArrayInputStream(archive),secret,{assertEquals(m,it)},{_,_,bytes->restored.write(bytes)})
        assertArrayEquals(raw,restored.toByteArray())
        val corrupt=archive.copyOf().also{it[it.lastIndex]=(it.last().toInt() xor 1).toByte()}
        for(bytes in listOf(corrupt,archive.copyOf(archive.size-1),archive+byteArrayOf(0))){
            assertTrue(runCatching{LargeFileArchiveCodec.read(ByteArrayInputStream(bytes),secret,{},{_,_,_->})}.isFailure)
        }
        assertTrue(runCatching{LargeFileArchiveCodec.read(ByteArrayInputStream(archive),"wrong password".toCharArray(),{},{_,_,_->})}.isFailure)
    }

    @Test fun authenticatedArchiveCrossesThe128ChunkSectionBoundary(){
        val secret="multi section recovery phrase".toCharArray()
        val raw=ByteArray(128*65536+17){(it*31).toByte()}
        try{
            val manifest=LargeFileCodec.build(ByteArrayInputStream(raw),raw.size.toLong(),
                "boundary.bin",null,"a".repeat(64),"b".repeat(64))
            assertEquals(129,manifest.chunkHashes.size)
            val encoded=ByteArrayOutputStream()
            LargeFileArchiveCodec.write(encoded,secret,manifest){index->
                raw.copyOfRange(index*65536,minOf(raw.size,(index+1)*65536))
            }
            val restored=ByteArrayOutputStream()
            var chunks=0
            LargeFileArchiveCodec.read(ByteArrayInputStream(encoded.toByteArray()),secret,
                {assertEquals(manifest,it)},{_,_,bytes->chunks++;restored.write(bytes)})
            assertEquals(129,chunks)
            assertArrayEquals(raw,restored.toByteArray())
        }finally{
            secret.fill(Char.MIN_VALUE)
            raw.fill(0)
        }
    }


    @Test fun archiveEndpointPinLengthIsRejectedBeforeLargeStringAllocation(){
        val secret="header validation passphrase".toCharArray()
        try{
            val section=ByteArrayOutputStream()
            BackupCodec.write(section,secret,5){payload->
                payload.writeInt(0x48464c48)
                payload.writeUTF("a".repeat(30_000))
            }
            val archive=ByteArrayOutputStream().also{buffer->DataOutputStream(buffer).use{out->
                out.writeInt(0x48464c41);out.writeInt(section.size());out.write(section.toByteArray())
            }}.toByteArray()
            assertTrue(runCatching{
                LargeFileArchiveCodec.read(ByteArrayInputStream(archive),secret,{},{_,_,_->})
            }.isFailure)
        }finally{secret.fill(Char.MIN_VALUE)}
    }


    @Test fun bothArchiveEndpointPinsAreStrictAsciiAndFixedLength(){
        val secret="endpoint pin validation passphrase".toCharArray()
        try {
            for (recipient in listOf("b".repeat(63), "é".repeat(32), "B".repeat(64))) {
                val section=ByteArrayOutputStream()
                BackupCodec.write(section,secret,5){payload->
                    payload.writeInt(0x48464c48)
                    payload.writeUTF("a".repeat(64))
                    payload.writeUTF(recipient)
                }
                val archive=ByteArrayOutputStream().also{buffer->DataOutputStream(buffer).use{out->
                    out.writeInt(0x48464c41);out.writeInt(section.size());out.write(section.toByteArray())
                }}.toByteArray()
                assertTrue(runCatching{
                    LargeFileArchiveCodec.read(ByteArrayInputStream(archive),secret,{},{_,_,_->})
                }.isFailure)
            }
        } finally { secret.fill(Char.MIN_VALUE) }
    }



    @Test fun declaredSectionLengthsAreRejectedBeforeReadingSectionPayload() {
        val secret = "section length validation passphrase".toCharArray()
        try {
            val invalidLengths = listOf(-1, 0, 48, 8 * 1024 * 1024 + 64 + 48 + 1)
            for (length in invalidLengths) {
                val prefix = ByteArrayOutputStream().also { buffer ->
                    DataOutputStream(buffer).use { out ->
                        out.writeInt(0x48464c41)
                        out.writeInt(length)
                    }
                }.toByteArray()
                val payload = ByteArray(32) { it.toByte() }
                var consumed = 0
                val input = object : ByteArrayInputStream(prefix + payload) {
                    override fun read(): Int = super.read().also { if (it >= 0) consumed++ }
                    override fun read(bytes: ByteArray, offset: Int, count: Int): Int =
                        super.read(bytes, offset, count).also { if (it > 0) consumed += it }
                }
                assertTrue(runCatching {
                    LargeFileArchiveCodec.read(input, secret, {}, { _, _, _ -> })
                }.isFailure)
                // Exactly the fixed eight-byte prefix is consumed; no attacker-controlled section is read.
                assertEquals(8, consumed)
            }
        } finally {
            secret.fill(Char.MIN_VALUE)
        }
    }


    @Test fun oversizedHeaderSectionLengthIsRejectedFromTheFixedPrefix() {
        val secret = "oversized header validation passphrase".toCharArray()
        try {
            val invalidLengths = listOf(
                // First value above LargeFileArchiveCodec.MAX_HEADER.
                LargeFileCodec.MAX_MANIFEST + 256 + 48 + 1,
                8 * 1024 * 1024 + 64 + 48 + 1,
                Int.MAX_VALUE
            )
            for (length in invalidLengths) {
                val prefix = ByteArrayOutputStream().also { buffer ->
                    DataOutputStream(buffer).use { out ->
                        out.writeInt(0x48464c41)
                        out.writeInt(length)
                    }
                }.toByteArray()
                val payload = ByteArray(64) { (it xor 0x5a).toByte() }
                var consumed = 0
                val input = object : ByteArrayInputStream(prefix + payload) {
                    override fun read(): Int = super.read().also { if (it >= 0) consumed++ }
                    override fun read(bytes: ByteArray, offset: Int, count: Int): Int =
                        super.read(bytes, offset, count).also { if (it > 0) consumed += it }
                }
                assertTrue(runCatching {
                    LargeFileArchiveCodec.read(input, secret, {}, { _, _, _ -> })
                }.isFailure)
                assertEquals(8, consumed)
            }
        } finally {
            secret.fill(Char.MIN_VALUE)
        }
    }

}
