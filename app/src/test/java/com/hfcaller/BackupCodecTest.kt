package com.hfcaller

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.crypto.AEADBadTagException

class BackupCodecTest {
    private val phrase = "backup for two test phones".toCharArray()
    private val message = "صورة ومحادثة".toByteArray()

    @Test
    fun recoversTheSameBytes() {
        BackupCodec.read(ByteArrayInputStream(backup()), phrase) {
            assertArrayEquals(message, it.readBytes())
        }
    }

    @Test
    fun createsDifferentCiphertextForTheSameBackup() {
        assertFalse(backup().contentEquals(backup()))
    }

    @Test(expected = AEADBadTagException::class)
    fun rejectsWrongPasswordBeforeImportingRecords() {
        BackupCodec.read(ByteArrayInputStream(backup()), "wrong password".toCharArray()) {
            throw AssertionError("Wrong password must never expose records")
        }
    }

    @Test(expected = AEADBadTagException::class)
    fun rejectsTamperingBeforeImportingRecords() {
        val altered = backup()
        altered[altered.lastIndex] = (altered.last().toInt() xor 1).toByte()
        BackupCodec.read(ByteArrayInputStream(altered), phrase) {
            throw AssertionError("Altered backup must never expose records")
        }
    }

    private fun backup(): ByteArray = ByteArrayOutputStream().let { output ->
        BackupCodec.write(output, phrase) { it.write(message) }
        output.toByteArray()
    }
}
