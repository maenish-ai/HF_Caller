package com.hfcaller

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream

class AttachmentCodecTest {
    @Test fun roundTripAndSafeFilename() {
        val bytes = byteArrayOf(0, 1, -1, 42)
        val result = AttachmentCodec.decode(AttachmentCodec.encode("ملف.pdf", "application/pdf", bytes))
        assertEquals("ملف.pdf", result.name)
        assertEquals("application/pdf", result.mime)
        assertArrayEquals(bytes, result.bytes)
        assertEquals("attachment.bin", AttachmentCodec.safeName("../secret.pdf"))
        assertEquals("attachment.bin", AttachmentCodec.safeName("a\\b"))
        assertEquals("application/octet-stream", AttachmentCodec.safeMime("bad/type; x=1"))
    }

    @Test fun rejectsTamperedTruncatedTrailingAndOversized() {
        val encoded = AttachmentCodec.encode("a.txt", "text/plain", byteArrayOf(1, 2, 3))
        val tampered = encoded.copyOf().apply { this[lastIndex] = 9 }
        for (bad in listOf(tampered, encoded.copyOf(encoded.size - 1), encoded + byteArrayOf(0))) {
            assertTrue(runCatching { AttachmentCodec.decode(bad) }.isFailure)
        }
        assertTrue(runCatching { AttachmentCodec.readBounded(ByteArrayInputStream(ByteArray(AttachmentCodec.MAX_FILE + 1))) }.isFailure)
        assertEquals(AttachmentCodec.MAX_FILE, AttachmentCodec.readBounded(ByteArrayInputStream(ByteArray(AttachmentCodec.MAX_FILE))).size)
    }
}
