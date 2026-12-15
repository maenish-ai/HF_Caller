package com.hfcaller
import org.junit.Assert.*
import org.junit.Test
import java.io.*

class ScreenShareProtocolTest {
    private fun bytes(block:(DataOutputStream)->Unit)=ByteArrayOutputStream().also{out->DataOutputStream(out).use(block)}.toByteArray()
    private fun input(bytes:ByteArray)=DataInputStream(ByteArrayInputStream(bytes))
    @Test fun exactSequenceBoundedFramesAndAck(){
        val jpeg=byteArrayOf(-1,-40,1,2,3,-1,-39)
        val frame=bytes{ScreenShareProtocol.writePacket(it,1,jpeg)}
        assertArrayEquals(jpeg,ScreenShareProtocol.readPacket(input(frame),1))
        assertTrue(runCatching{ScreenShareProtocol.readPacket(input(frame),2)}.isFailure)
        for(i in 0 until frame.size)assertTrue(runCatching{ScreenShareProtocol.readPacket(input(frame.copyOf(i)),1)}.isFailure)
        assertNull(ScreenShareProtocol.readPacket(input(bytes{ScreenShareProtocol.writePacket(it,2,null)}),2))
        assertTrue(runCatching{ScreenShareProtocol.writePacket(DataOutputStream(ByteArrayOutputStream()),1,ByteArray(ScreenShareProtocol.MAX_JPEG+1))}.isFailure)
        val ack=bytes{ScreenShareProtocol.acknowledge(it,1)}
        ScreenShareProtocol.requireAck(input(ack),1)
        assertTrue(runCatching{ScreenShareProtocol.requireAck(input(ack),2)}.isFailure)
    }
    @Test fun consentIsBoundToOriginalPeerSingleUseAndDeadline(){
        val a="a".repeat(64);val b="b".repeat(64)
        val gate=ScreenShareConsent()
        val first=gate.issue(a,100)
        assertFalse(gate.consume(first.id,b,100))
        assertFalse(gate.consume(first.id,a,100))
        val second=gate.issue(a,100)
        assertFalse(gate.consume(second.id,a,120101))
        val third=gate.issue(a,100)
        assertTrue(gate.consume(third.id,a,120100))
        assertFalse(gate.consume(third.id,a,120100))
    }
}
