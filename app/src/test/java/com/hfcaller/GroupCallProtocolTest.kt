package com.hfcaller
import org.junit.Test
import org.junit.Assert.*
import java.io.*
import java.util.UUID

class GroupCallProtocolTest {
    @Test fun roundTripAndBoundedMixer(){
        val offer=GroupCallOffer(UUID.randomUUID().toString(),UUID.randomUUID().toString(),1L,
            "a".repeat(64),"b".repeat(64),true)
        val bytes=ByteArrayOutputStream()
        DataOutputStream(bytes).use{GroupCallProtocol.write(it,offer)}
        assertEquals(offer,GroupCallProtocol.read(DataInputStream(ByteArrayInputStream(bytes.toByteArray()))))
        assertTrue(GroupCallProtocol.opensLink("a","b"))
        assertFalse(GroupCallProtocol.opensLink("b","a"))
        val positive=ByteArray(640){if(it%2==0)0xff.toByte() else 0x7f}
        val negative=ByteArray(640){if(it%2==0)0 else 0x80.toByte()}
        assertArrayEquals(positive,GroupPcmMixer.mix(listOf(positive,positive)))
        assertArrayEquals(ByteArray(640),GroupPcmMixer.mix(listOf(positive,negative)))
        assertArrayEquals(ByteArray(640),GroupPcmMixer.mix(emptyList()))
    }
}
