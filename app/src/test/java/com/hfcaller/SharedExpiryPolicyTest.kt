package com.hfcaller

import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.security.MessageDigest

class SharedExpiryPolicyTest {
    private val a="a".repeat(64)
    private val b="b".repeat(64)
    private val id="12345678-1234-1234-1234-123456789abc"

    @Test fun deadlinesNeverExtendAndClearedAgreementCannotRearm() {
        for(days in SharedExpiryPolicy.durations){
            val now=1_000_000L
            val fresh=SharedExpiryPolicy.proposed(days,now)
            assertEquals(now+days*86_400_000L,fresh.expires)
            assertEquals(BackupExpiry(1,100),SharedExpiryPolicy.choose(BackupExpiry(1,100),days,now))
            assertEquals(fresh,SharedExpiryPolicy.choose(BackupExpiry(days,0),days,now))
            assertTrue(SharedExpiryPolicy.canApply(days,fresh,days))
            assertFalse(SharedExpiryPolicy.canApply(days,null,days))
            assertFalse(SharedExpiryPolicy.canApply(days,BackupExpiry(days,0),days))
            for(other in SharedExpiryPolicy.durations.filter{it!=days})
                assertFalse(SharedExpiryPolicy.canApply(other,fresh,days))
            assertTrue(runCatching{SharedExpiryPolicy.proposed(days,Long.MAX_VALUE)}.isFailure)
        }
    }

    @Test fun exactPeerBoundWireRejectsTruncationAndInvalidReceipts() {
        for(days in SharedExpiryPolicy.durations)for(kind in 1..3){
            val request=SharedExpiryRequest(id,kind,days,SharedExpiryWire.hash(byteArrayOf(1,2,3)))
            val frame=SharedExpiryWire.encode(request,a,b)
            assertEquals(request,SharedExpiryWire.decode(frame,a,b))
            assertTrue(runCatching{SharedExpiryWire.decode(frame,b,a)}.isFailure)
            assertTrue(runCatching{SharedExpiryWire.decode(frame+byteArrayOf(0),a,b)}.isFailure)
            for(i in frame.indices)assertTrue(runCatching{SharedExpiryWire.decode(frame.copyOf(i),a,b)}.isFailure)
            val digest=MessageDigest.getInstance("SHA-256").digest(frame)
            for(result in 0..1){
                val out=ByteArrayOutputStream()
                val response=byteArrayOf(0x45,1,result.toByte())+digest
                assertEquals(result==1,SharedExpiryWire.request(DataInputStream(ByteArrayInputStream(response)),
                    DataOutputStream(out),frame){true})
                val serverOut=ByteArrayOutputStream()
                SharedExpiryWire.receive(DataInputStream(ByteArrayInputStream(out.toByteArray())),DataOutputStream(serverOut)){
                    assertEquals(request,SharedExpiryWire.decode(it,a,b))
                    result==1
                }
                assertArrayEquals(response,serverOut.toByteArray())
            }
            val denied=ByteArrayOutputStream()
            assertTrue(runCatching{SharedExpiryWire.request(DataInputStream(ByteArrayInputStream(byteArrayOf(0x45,1))),
                DataOutputStream(denied),frame){false}}.isFailure)
            assertEquals(0,denied.size())
            assertTrue(runCatching{SharedExpiryWire.request(DataInputStream(ByteArrayInputStream(byteArrayOf(0x45,1,1)+ByteArray(32))),
                DataOutputStream(ByteArrayOutputStream()),frame){true}}.isFailure)
        }
    }
}
