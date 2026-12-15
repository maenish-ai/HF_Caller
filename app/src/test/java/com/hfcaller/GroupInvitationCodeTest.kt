package com.hfcaller

import org.junit.Assert.*
import org.junit.Test

class GroupInvitationCodeTest {
    @Test fun canonicalBoundedCode() {
        val bytes=ByteArray(400){it.toByte()}
        val code=GroupInvitationCode.encode(bytes)
        assertArrayEquals(bytes,GroupInvitationCode.decode(code))
        assertTrue(runCatching { GroupInvitationCode.decode(code+"=") }.isFailure)
        assertTrue(runCatching { GroupInvitationCode.decode("HFC1:"+code) }.isFailure)
        assertTrue(runCatching { GroupInvitationCode.encode(ByteArray(GroupRosterCodec.MAX_ENVELOPE+1)) }.isFailure)
    }
}
