package com.hfcaller

import org.junit.Assert.*
import org.junit.Test
import java.io.*

class SegmentedBackupTest {
    @Test fun rejectsDamagedArchiveAndRequiresParserEof(){
        val password="test only password".toCharArray()
        val raw=ByteArray(65537){it.toByte()}
        val bytes=ByteArrayOutputStream().also{out->SegmentedBackup.write(out,password){it.write(raw)}}.toByteArray()
        SegmentedBackup.readTransactional(ByteArrayInputStream(bytes),password){
            val restored=ByteArray(raw.size).apply(it::readFully)
            assertArrayEquals(raw,restored)
            assertEquals(-1,it.read())
        }
        for(corrupt in listOf(bytes.copyOf(bytes.size-1),bytes+byteArrayOf(1),
            bytes.copyOf().also{it[it.lastIndex]=(it.last().toInt() xor 1).toByte()})){
            assertTrue(runCatching{SegmentedBackup.readTransactional(ByteArrayInputStream(corrupt),password){it.readBytes()}}.isFailure)
        }
        assertTrue(runCatching{SegmentedBackup.readTransactional(ByteArrayInputStream(bytes),password){it.readByte()}}.isFailure)
        assertTrue(runCatching{SegmentedBackup.readTransactional(ByteArrayInputStream(bytes),"wrong password".toCharArray()){it.readBytes()}}.isFailure)
    }
}
