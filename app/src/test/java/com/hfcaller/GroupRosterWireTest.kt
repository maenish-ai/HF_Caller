package com.hfcaller

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest

class GroupRosterWireTest {
    @Test fun ackOnlyAfterSuccessfulCommitAndExactDigest() {
        val frame=byteArrayOf(1,2,3)
        val request=ByteArrayOutputStream().also{DataOutputStream(it).apply{writeInt(frame.size);write(frame)}}.toByteArray()
        val reply=ByteArrayOutputStream()
        GroupRosterWire.receive(DataInputStream(ByteArrayInputStream(request)),DataOutputStream(reply)){assertArrayEquals(frame,it)}
        var ack=false
        val written=ByteArrayOutputStream()
        val pending=PendingRoster("group","peer",1,frame)
        assertTrue(GroupRosterWire.send(DataInputStream(ByteArrayInputStream(reply.toByteArray())),DataOutputStream(written),{pending}){p,d->
            assertSame(pending,p);assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(frame),d);ack=true
        })
        assertTrue(ack);assertArrayEquals(request,written.toByteArray())
        val rejected=ByteArrayOutputStream()
        assertTrue(runCatching{GroupRosterWire.receive(DataInputStream(ByteArrayInputStream(request)),DataOutputStream(rejected)){error("reject")}}.isFailure)
        assertEquals(2,rejected.size())
        val corrupt=reply.toByteArray().also{it[it.lastIndex]=(it.last().toInt() xor 1).toByte()}
        assertTrue(runCatching{GroupRosterWire.send(DataInputStream(ByteArrayInputStream(corrupt)),DataOutputStream(ByteArrayOutputStream()),{pending}){_,_->error("must not acknowledge")}}.isFailure)
    }
}
