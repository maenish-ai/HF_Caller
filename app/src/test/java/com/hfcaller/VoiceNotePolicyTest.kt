package com.hfcaller

import org.junit.Assert.*
import org.junit.Test

class VoiceNotePolicyTest {
    @Test fun voiceNoteReusesAuthenticatedAttachmentEnvelope() {
        val data = byteArrayOf(0, 0, 0, 12, 0x66, 0x74, 0x79, 0x70, 0, 0, 0, 0)
        val envelope = VoiceNotePolicy.encode(data)
        val decoded = AttachmentCodec.decode(envelope)
        assertTrue(VoiceNotePolicy.isVoiceNote(decoded))
        assertArrayEquals(data, decoded.bytes)
        assertFalse(VoiceNotePolicy.isVoiceNote(decoded.copy(name = "other.m4a")))
        assertFalse(VoiceNotePolicy.isVoiceNote(decoded.copy(mime = "application/octet-stream")))
        assertFalse(VoiceNotePolicy.isVoiceNote(decoded.copy(bytes = ByteArray(12))))
        assertTrue(runCatching { VoiceNotePolicy.encode(ByteArray(AttachmentCodec.MAX_FILE + 1)) }.isFailure)
        assertTrue(runCatching { VoiceNotePolicy.encode(ByteArray(0)) }.isFailure)
    }
}
