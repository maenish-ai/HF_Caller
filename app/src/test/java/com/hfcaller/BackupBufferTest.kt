package com.hfcaller

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class BackupBufferTest {
    private val phrase = "test backup phrase".toCharArray()

    @Test fun allVersionsAndMaximumBound() {
        val block = ByteArray(8192) { (it % 127).toByte() }
        for (version in 1..3) {
            val output = ByteArrayOutputStream()
            BackupCodec.write(output, phrase, version) { it.write(block) }
            BackupCodec.readVersioned(ByteArrayInputStream(output.toByteArray()), phrase) { actual, input ->
                assertEquals(version, actual)
                assertArrayEquals(block, input.readBytes())
            }
        }
        val output = ByteArrayOutputStream()
        assertTrue(runCatching {
            BackupCodec.write(output, phrase, 3) {
                repeat(BackupCodec.MAX_BYTES / block.size) { _ -> it.write(block) }
                it.write(1)
            }
        }.isFailure)
        assertEquals(0, output.size())
        BackupCodec.write(output, phrase, 3) {
            repeat(BackupCodec.MAX_BYTES / block.size) { _ -> it.write(block) }
        }
        val encoded = output.toByteArray()
        assertEquals(BackupCodec.MAX_ENCRYPTED_BYTES, encoded.size)
        BackupCodec.read(ByteArrayInputStream(encoded), phrase) { input ->
            val actual = ByteArray(block.size)
            repeat(BackupCodec.MAX_BYTES / block.size) {
                input.readFully(actual); assertArrayEquals(block, actual)
            }
            assertEquals(-1, input.read())
        }
        var entered = false
        assertTrue(runCatching {
            BackupCodec.read(ByteArrayInputStream(encoded + byteArrayOf(1)), phrase) { entered = true }
        }.isFailure)
        assertFalse(entered)
    }

    @Test fun recordFailureDoesNotWriteDestination() {
        val output = ByteArrayOutputStream()
        assertTrue(runCatching {
            BackupCodec.write(output, phrase, 3) { it.writeUTF("partial"); error("record failure") }
        }.isFailure)
        assertEquals(0, output.size())
    }
}
