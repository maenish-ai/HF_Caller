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
}
