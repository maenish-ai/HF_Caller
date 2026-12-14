package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AttachmentStoreTest {
    @Test fun separatesLegacyAndFileQueueAndRestoresEncryptedBackup() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val a = "attach-${UUID.randomUUID()}"
        val b = "restore-${UUID.randomUUID()}"
        val peer = Peer("Peer", "+12025550123", "192.168.1.1", "d".repeat(64))
        val encoded = AttachmentCodec.encode("test.pdf", "application/pdf", byteArrayOf(1, 2, 3))
        val password = "test-only-passphrase".toCharArray()
        try {
            val out = ByteArrayOutputStream()
            ChatStore(context, a).use { store ->
                store.queue(peer, DirectConnection.FILE, encoded)
                store.queue(peer, DirectConnection.TEXT, "hello".toByteArray())
                assertEquals(1, store.pending(peer.pin, attachmentOnly = true).size)
                assertEquals(1, store.pending(peer.pin, attachmentOnly = false).size)
                BackupCodec.write(out, password, formatVersion = 2) { store.writeBackup(it, 3) }
            }
            ChatStore(context, b).use { store ->
                BackupCodec.read(ByteArrayInputStream(out.toByteArray()), password, store::restoreBackup)
                assertArrayEquals(encoded, store.pending(peer.pin, attachmentOnly = true).single().bytes)
                assertEquals(1, store.pending(peer.pin, attachmentOnly = false).size)
            }
        } finally {
            password.fill(' ')
            context.deleteDatabase(a)
            context.deleteDatabase(b)
        }
    }
}
