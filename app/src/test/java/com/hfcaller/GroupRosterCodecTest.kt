package com.hfcaller

import org.junit.Assert.*
import org.junit.Test
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.UUID

class GroupRosterCodecTest {
    private fun key(curve: String = "secp256r1"): KeyPair =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec(curve)) }.generateKeyPair()

    private fun signed(roster: GroupRoster, owner: KeyPair): ByteArray = GroupRosterCodec.sign(roster) {
        val signature = Signature.getInstance("SHA256withECDSA")
        signature.initSign(owner.private)
        signature.update(it)
        signature.sign()
    }

    @Test fun authenticatesOwnerAndRejectsTamperingAndNonCanonicalMembership() {
        val owner = key()
        val other = key()
        val pin = GroupRosterCodec.pin(owner.public.encoded)
        val member = GroupRosterCodec.pin(other.public.encoded)
        val roster = GroupRoster(UUID.randomUUID().toString(), 1, "مجموعة خاصة", pin,
            owner.public.encoded, listOf(pin, member).sorted())
        val envelope = signed(roster, owner)
        assertEquals(roster.memberPins, GroupRosterCodec.verify(envelope, pin).roster.memberPins)
        assertTrue(runCatching { GroupRosterCodec.verify(envelope, member) }.isFailure)
        assertTrue(runCatching { GroupRosterCodec.verify(envelope.copyOf().apply {
            this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte()
        }, pin) }.isFailure)
        assertTrue(runCatching { GroupRosterCodec.verify(envelope + byteArrayOf(0), pin) }.isFailure)
        assertTrue(runCatching { signed(roster, other) }.isFailure)
        assertTrue(runCatching { signed(roster.copy(memberPins = listOf(pin, pin)), owner) }.isFailure)
        assertTrue(runCatching { signed(roster.copy(memberPins = listOf(member)), owner) }.isFailure)
        assertTrue(runCatching { signed(roster.copy(memberPins = roster.memberPins.reversed()), owner) }.isFailure)
    }

    @Test fun rejectsRollbackEquivocationRevisionGapsAndRemovedSenders() {
        val owner = key()
        val pin = GroupRosterCodec.pin(owner.public.encoded)
        val member = "a".repeat(64)
        val roster = GroupRoster(UUID.randomUUID().toString(), 1, "Group", pin,
            owner.public.encoded, listOf(pin, member).sorted())
        fun verified(value: GroupRoster) = GroupRosterCodec.verify(signed(value, owner), pin)
        val first = verified(roster)
        val identical = verified(roster)
        val removed = verified(roster.copy(revision = 2, memberPins = listOf(pin)))
        first.roster.ownerSpki.fill(0)
        (first.roster.memberPins as? MutableList<String>)?.clear()
        assertTrue(GroupRosterCodec.canApply(first, identical))
        assertTrue(GroupRosterCodec.canApply(first, removed))
        assertFalse(GroupRosterCodec.canApply(removed, first))
        assertFalse(GroupRosterCodec.canApply(first, verified(roster.copy(revision = 3))))
        assertFalse(GroupRosterCodec.canApply(first, verified(roster.copy(title = "Changed"))))
        assertTrue(GroupRosterCodec.permitsTraffic(first, pin, member, 1))
        assertFalse(GroupRosterCodec.permitsTraffic(removed, pin, member, 2))
        assertFalse(GroupRosterCodec.permitsTraffic(removed, member, pin, 2))
        assertFalse(GroupRosterCodec.permitsTraffic(removed, pin, pin, 1))
    }

    @Test fun rejectsNonP256OwnerAndOversizedRoster() {
        val owner = key("secp384r1")
        val pin = GroupRosterCodec.pin(owner.public.encoded)
        val roster = GroupRoster(UUID.randomUUID().toString(), 1, "Group", pin, owner.public.encoded, listOf(pin))
        assertTrue(runCatching { signed(roster, owner) }.isFailure)
        val valid = key()
        val validPin = GroupRosterCodec.pin(valid.public.encoded)
        val pins = (1..17).map { "%064x".format(it) }.plus(validPin).sorted()
        assertTrue(runCatching {
            signed(roster.copy(ownerPin = validPin, ownerSpki = valid.public.encoded, memberPins = pins), valid)
        }.isFailure)
    }
}
