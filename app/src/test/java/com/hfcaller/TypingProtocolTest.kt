package com.hfcaller
import org.junit.Assert.*
import org.junit.Test
class TypingProtocolTest{
    @Test fun expiryUsesReceiverClockAndBoundedMap(){
        val a="a".repeat(64)
        val b="b".repeat(64)
        val first=TypingProtocol.accept(emptyMap(),a,10)
        assertEquals(5010L,first[a])
        val next=TypingProtocol.accept(first,b,5010)
        assertFalse(next.containsKey(a));assertEquals(10010L,next[b])
    }
}
