package com.hfcaller
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
class MessageSignalCodecTest {
    private val a="a".repeat(64)
    private val b="b".repeat(64)
    @Test fun bindsActorAndAuthor(){
        val id=UUID.randomUUID().toString()
        val reaction=MessageSignal(id,b,MessageSignalCodec.REACTION,4L,"👍")
        val frame=MessageSignalCodec.encode(reaction,a,b)
        assertEquals(reaction,MessageSignalCodec.decode(frame,a,b))
        assertTrue(runCatching{MessageSignalCodec.decode(frame,b,a)}.isFailure)
        val receipt=MessageSignal(id,a,MessageSignalCodec.READ,1L,"")
        assertTrue(runCatching{MessageSignalCodec.encode(receipt,a,b)}.isFailure)
        assertEquals(receipt,MessageSignalCodec.decode(MessageSignalCodec.encode(receipt,b,a),b,a))
        assertTrue(runCatching{MessageSignalCodec.decode(frame+1.toByte(),a,b)}.isFailure)
    }
}
