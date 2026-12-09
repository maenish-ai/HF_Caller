package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class BackupRestoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val peer = Peer("Contact", "+12025550114", "192.168.1.4", "a".repeat(64))
    private val phrase = "test-only recovery phrase".toCharArray()

    @Test fun restoresTwiceWithoutDuplicatesOrLosingPendingMessages() = withStores { source, target ->
        source.pair(peer)
        val text = "رسالة محفوظة".toByteArray()
        val image = byteArrayOf(1, 2, 3, 4)
        source.queue(peer, DirectConnection.TEXT, text)
        source.receive(peer.pin, UUID.randomUUID().toString(), DirectConnection.IMAGE, image)
        val backup = encrypted { source.writeBackup(it, 3) }
        repeat(2) { restore(target, backup) }
        assertEquals(listOf(peer), target.peers())
        val messages = target.messages(peer.pin)
        assertEquals(2, messages.size)
        val outgoing = messages.single { it.outgoing }
        val incoming = messages.single { !it.outgoing }
        assertArrayEquals(text, outgoing.bytes)
        assertFalse(outgoing.delivered)
        assertArrayEquals(image, incoming.bytes)
        assertTrue(incoming.delivered)
        assertEquals(listOf(outgoing.id), target.pending(peer.pin).map { it.id })
    }

    @Test fun textOnlyAndImageOnlyBackupsFilterCorrectly() = withStores { source, target ->
        source.pair(peer)
        source.queue(peer, DirectConnection.TEXT, "text".toByteArray())
        source.queue(peer, DirectConnection.IMAGE, byteArrayOf(1, 2, 3))
        restore(target, encrypted { source.writeBackup(it, 1) })
        assertEquals(listOf(DirectConnection.TEXT), target.messages(peer.pin).map { it.kind })
        restore(target, encrypted { source.writeBackup(it, 2) })
        assertEquals(setOf(DirectConnection.TEXT, DirectConnection.IMAGE),
            target.messages(peer.pin).map { it.kind }.toSet())
        assertEquals(2, target.messages(peer.pin).size)
    }

    @Test fun restoreDoesNotOverwriteExistingTrustedIdentity() = withStores { source, target ->
        val trusted = peer.copy(pin = "b".repeat(64))
        target.pair(trusted)
        source.pair(peer)
        restore(target, encrypted { source.writeBackup(it, 3) })
        assertEquals(listOf(trusted), target.peers())
    }

    @Test fun malformedAuthenticatedBackupRollsBackAllRecords() = withStores { _, target ->
        val backup = encrypted {
            it.writeByte(1)
            it.writeUTF(peer.invitation())
            it.writeByte(99)
            it.writeByte(0)
        }
        try {
            restore(target, backup)
            fail("Malformed authenticated records must not be imported")
        } catch (_: IllegalStateException) {
            // Unknown record must fail within the database transaction.
        }
        assertTrue(target.peers().isEmpty())
        assertTrue(target.messages(peer.pin).isEmpty())
    }

    private fun encrypted(records: (java.io.DataOutputStream) -> Unit): ByteArray =
        ByteArrayOutputStream().let { output ->
            BackupCodec.write(output, phrase, records)
            output.toByteArray()
        }

    private fun restore(target: ChatStore, backup: ByteArray) {
        BackupCodec.read(ByteArrayInputStream(backup), phrase, target::restoreBackup)
    }

    private fun withStores(test: (ChatStore, ChatStore) -> Unit) {
        val sourceName = "backup-source-${UUID.randomUUID()}.db"
        val targetName = "backup-target-${UUID.randomUUID()}.db"
        try {
            ChatStore(context, sourceName).use { source ->
                ChatStore(context, targetName).use { target ->
                    test(source, target)
                }
            }
        } finally {
            context.deleteDatabase(sourceName)
            context.deleteDatabase(targetName)
        }
    }
}
