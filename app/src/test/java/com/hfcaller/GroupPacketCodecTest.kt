package com.hfcaller

import org.junit.Assert.*
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.UUID

class GroupPacketCodecTest {
    private val owner = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()
    private val pin = GroupRosterCodec.pin(owner.public.encoded)
    private val peer = "a".repeat(64)
    private val third = "b".repeat(64)
    private val group = UUID.randomUUID().toString()
    private fun roster(revision: Long = 1, title: String = "Group", members: List<String> = listOf(pin, peer, third)):
        VerifiedGroupRoster {
        val value = GroupRoster(group, revision, title, pin, owner.public.encoded, members.sorted())
        val encoded = GroupRosterCodec.sign(value) {
            val signer = Signature.getInstance("SHA256withECDSA")
            signer.initSign(owner.private)
            signer.update(it)
            signer.sign()
        }
        return GroupRosterCodec.verify(encoded, pin)
    }

    @Test fun packetBindsBothAuthenticatedPeersAndExactRoster() {
        val current = roster()
        val packet = GroupTextPacket(group, 1, pin, peer, UUID.randomUUID().toString(), "مرحبا")
        val frame = GroupPacketCodec.encode(packet, current, pin)
        assertEquals(packet, GroupPacketCodec.decode(frame, current, pin, peer))
        assertTrue(runCatching { GroupPacketCodec.decode(frame, current, third, peer) }.isFailure)
        assertTrue(runCatching { GroupPacketCodec.decode(frame, current, pin, third) }.isFailure)
        assertTrue(runCatching { GroupPacketCodec.decode(frame, roster(title = "Different"), pin, peer) }.isFailure)
        assertTrue(runCatching { GroupPacketCodec.decode(frame, roster(2), pin, peer) }.isFailure)
        assertTrue(runCatching { GroupPacketCodec.encode(packet, current, third) }.isFailure)
        assertTrue(runCatching { GroupPacketCodec.encode(packet.copy(recipientPin = pin), current, pin) }.isFailure)
        assertTrue(runCatching { GroupPacketCodec.encode(packet.copy(recipientPin = third),
            roster(members = listOf(pin, peer)), pin) }.isFailure)
    }

    @Test fun malformedAndOversizedPacketsFailClosed() {
        val current = roster()
        val packet = GroupTextPacket(group, 1, pin, peer, UUID.randomUUID().toString(), "text")
        val frame = GroupPacketCodec.encode(packet, current, pin)
        assertTrue(runCatching { GroupPacketCodec.decode(frame + byteArrayOf(0), current, pin, peer) }.isFailure)
        assertTrue(runCatching { GroupPacketCodec.decode(frame.copyOf(frame.size - 1), current, pin, peer) }.isFailure)
        assertTrue(runCatching { GroupPacketCodec.decode(frame.copyOf().apply { this[lastIndex] = 0xff.toByte() },
            current, pin, peer) }.isFailure)
        assertTrue(runCatching { GroupPacketCodec.encode(packet.copy(text = "x".repeat(MAX_TEXT + 1)), current, pin) }.isFailure)
        assertTrue(runCatching { GroupPacketCodec.encode(packet.copy(text = " "), current, pin) }.isFailure)
        assertTrue(runCatching { GroupPacketCodec.encode(packet.copy(messageId = "invalid"), current, pin) }.isFailure)
    }
}
