package com.hfcaller

import org.junit.Assert.*
import org.junit.Test
import java.io.*

class BackupV5PolicyTest {
    private val local="a".repeat(64)
    private val peer="b".repeat(64)
    private val id="00000000-0000-0000-0000-000000000001"
    @Test fun earlierDeadlineWinsAndNoAckTimeIsInvented() {
        val early=BackupExpiry(1,100);val late=BackupExpiry(7,700)
        assertEquals(early,BackupExpiryPolicy.merge(early,late,true,true,false))
        assertEquals(early,BackupExpiryPolicy.merge(late,early,true,true,false))
        assertNull(BackupExpiryPolicy.merge(null,BackupExpiry(1,0),true,false,true))
        assertTrue(BackupExpiryPolicy.due(early,100,false,true,false))
        assertFalse(BackupExpiryPolicy.due(early,100,true,false,true))
    }
    @Test fun v5MetadataAndCategoryScope() {
        val expiry=BackupMetadata.Expiry(peer,id,true,BackupExpiry(1,100))
        val signal=BackupMetadata.Signal(peer,peer,MessageSignal(id,local,MessageSignalCodec.REACTION,1,"👍"))
        fun bytes(rows:List<BackupMetadata>)=ByteArrayOutputStream().also{out->
            DataOutputStream(out).use{d->BackupMetadataCodec.start(d,5);rows.forEach{BackupMetadataCodec.write(d,it,5,local)};BackupMetadataCodec.end(d)}
        }.toByteArray()
        val rows=mutableListOf<BackupMetadata>()
        BackupMetadataCodec.read(DataInputStream(ByteArrayInputStream(bytes(listOf(expiry,signal)))),true,5,local){rows.add(it)}
        assertEquals(listOf(expiry,signal),rows)
        assertTrue(runCatching{BackupMetadataCodec.read(DataInputStream(ByteArrayInputStream(bytes(listOf(expiry,signal)))),false,5,local){}}.isFailure)
        assertTrue(runCatching{BackupMetadataCodec.read(DataInputStream(ByteArrayInputStream(bytes(listOf(expiry,expiry)))),true,5,local){}}.isFailure)
        BackupMetadataCodec.read(DataInputStream(ByteArrayInputStream(bytes(listOf(expiry)))),false,5,local){assertEquals(expiry,it)}
    }
}
