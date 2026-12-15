package com.hfcaller

import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.security.MessageDigest
import java.util.UUID

class GroupWireTest {
    private val group = UUID.randomUUID().toString()
    private val pending = PendingGroupText(UUID.randomUUID().toString(), 1, byteArrayOf(1, 2, 3))
    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
    private fun input(bytes: ByteArray) = DataInputStream(ByteArrayInputStream(bytes))
    private fun frame(block: DataOutputStream.() -> Unit): ByteArray =
        ByteArrayOutputStream().also { DataOutputStream(it).use(block) }.toByteArray()

    @Test fun senderWaitsForNegotiationAndExactAck() {
        val out = ByteArrayOutputStream()
        var loaded = false
        var acked = false
        val response = byteArrayOf(0x47, 1, 0x41) + hash(pending.frame)
        assertTrue(GroupWire.send(input(response), DataOutputStream(out), group, {
            loaded = true; pending
        }) { p, digest ->
            assertEquals(pending.messageId, p.messageId)
            assertArrayEquals(hash(pending.frame), digest)
            acked = true
        })
        assertTrue(loaded && acked)
        input(out.toByteArray()).use {
            assertEquals(group, it.readUTF())
            assertEquals(3, it.readInt())
            assertArrayEquals(pending.frame, ByteArray(3).apply(it::readFully))
            assertEquals(-1, it.read())
        }
        loaded = false
        acked = false
        out.reset()
        assertTrue(runCatching { GroupWire.send(input(byteArrayOf(0)), DataOutputStream(out), group, {
            loaded = true; pending
        }) { _, _ -> acked = true } }.isFailure)
        assertFalse(loaded || acked)
        assertEquals(0, out.size())
        assertTrue(runCatching { GroupWire.send(input(byteArrayOf(0x47, 1, 0x41) + ByteArray(32)),
            DataOutputStream(out), group, { pending }) { _, _ -> acked = true } }.isFailure)
        assertFalse(acked)
    }

    @Test fun receiverAcknowledgesOnlyAfterCommitAndRejectsOversize() {
        val body = frame { writeUTF(group); writeInt(3); write(pending.frame) }
        val out = ByteArrayOutputStream()
        GroupWire.receive(input(body), DataOutputStream(out)) { id, bytes ->
            assertEquals(group, id)
            assertArrayEquals(pending.frame, bytes)
            assertArrayEquals(byteArrayOf(0x47, 1), out.toByteArray())
        }
        assertArrayEquals(byteArrayOf(0x47, 1, 0x41) + hash(pending.frame), out.toByteArray())
        out.reset()
        assertTrue(runCatching { GroupWire.receive(input(body), DataOutputStream(out)) { _, _ ->
            error("transaction failed")
        } }.isFailure)
        assertArrayEquals(byteArrayOf(0x47, 1), out.toByteArray())
        out.reset()
        var committed = false
        assertTrue(runCatching {
            GroupWire.receive(input(frame { writeUTF(group); writeInt(GroupPacketCodec.MAX_PACKET + 1) }),
                DataOutputStream(out)) { _, _ -> committed = true }
        }.isFailure)
        assertFalse(committed)
    }
}
