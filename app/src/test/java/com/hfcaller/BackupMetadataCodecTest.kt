package com.hfcaller

import org.junit.Assert.*
import org.junit.Test
import java.io.*

class BackupMetadataCodecTest {
    private val peer="a".repeat(64)
    private val id="00000000-0000-0000-0000-000000000001"
    private val rows=listOf(BackupMetadata.Conversation(peer,true,false,true,true),BackupMetadata.Draft(peer,"مرحبا 😀"),
        BackupMetadata.Pin(peer,id,true),BackupMetadata.Call(id,peer,false,"VIDEO","ANSWERED",1,0))
    private fun encode(records:List<BackupMetadata>)=ByteArrayOutputStream().let{out->
        DataOutputStream(out).use{d->BackupMetadataCodec.start(d);records.forEach{BackupMetadataCodec.write(d,it)};BackupMetadataCodec.end(d)}
        out.toByteArray()
    }
    private fun read(bytes:ByteArray,allow:Boolean=true)=buildList {
        BackupMetadataCodec.read(DataInputStream(ByteArrayInputStream(bytes)),allow){add(it)}
    }
    @Test fun validatesOrderDuplicatesBoundsAndTail() {
        val bytes=encode(rows)
        assertEquals(rows,read(bytes))
        assertTrue(read(encode(emptyList()),false).isEmpty())
        for(bad in listOf(bytes+byteArrayOf(0),bytes.copyOf(bytes.size-1),encode(rows.reversed()),
            encode(listOf(rows[0],rows[0]))))assertTrue(runCatching{read(bad)}.isFailure)
        assertTrue(runCatching{read(bytes,false)}.isFailure)
        assertTrue(runCatching{encode(listOf(BackupMetadata.Draft(peer,"a".repeat(16385))))}.isFailure)
    }
    @Test fun authenticatedVersionFourAndLegacyVersions() {
        val phrase="test recovery phrase".toCharArray()
        for(version in 1..4) {
            val out=ByteArrayOutputStream()
            val data=encode(rows)
            BackupCodec.write(out,phrase,version){it.write(data)}
            BackupCodec.readVersioned(ByteArrayInputStream(out.toByteArray()),phrase){actual,input->
                assertEquals(version,actual);assertEquals(rows,read(input.readBytes()))
            }
            if(version==4) {
                val altered=out.toByteArray().also{it[3]=0x33}
                var entered=false
                assertTrue(runCatching{BackupCodec.readVersioned(ByteArrayInputStream(altered),phrase){_,_->entered=true}}.isFailure)
                assertFalse(entered)
            }
        }
    }
}
