package com.hfcaller

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.UUID

internal data class GroupRoster(
    val groupId: String,
    val revision: Long,
    val title: String,
    val ownerPin: String,
    val ownerSpki: ByteArray,
    val memberPins: List<String>
)

internal class VerifiedGroupRoster internal constructor(
    roster: GroupRoster,
    payloadDigest: ByteArray
) {
    private val snapshot = roster.copy(ownerSpki = roster.ownerSpki.copyOf(), memberPins = roster.memberPins.toList())
    private val digest = payloadDigest.copyOf()
    val roster: GroupRoster
        get() = snapshot.copy(ownerSpki = snapshot.ownerSpki.copyOf(), memberPins = snapshot.memberPins.toList())
    internal fun samePayload(other: VerifiedGroupRoster): Boolean = MessageDigest.isEqual(digest, other.digest)
    internal fun rosterDigest(): ByteArray = digest.copyOf()
}

/** Owner-signed membership metadata. No group shared keys or content transport in this batch. */
internal object GroupRosterCodec {
    private const val MAGIC = 0x48464731 // HFG1
    const val MAX_MEMBERS = 16 // including the owner
    const val MAX_ENVELOPE = 8192
    private val pinPattern = Regex("[0-9a-f]{64}")
    private val domain = "HF_Caller group roster v1\u0000".toByteArray(Charsets.UTF_8)

    fun pin(spki: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(spki)
            .joinToString("") { "%02x".format(it.toInt() and 255) }

    private fun key(spki: ByteArray): ECPublicKey {
        require(spki.size in 1..1024)
        val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(spki)) as ECPublicKey
        require(key.encoded.contentEquals(spki))
        val expected = AlgorithmParameters.getInstance("EC").apply {
            init(ECGenParameterSpec("secp256r1"))
        }.getParameterSpec(ECParameterSpec::class.java)
        val actual = key.params
        require(actual.curve == expected.curve && actual.generator == expected.generator &&
            actual.order == expected.order && actual.cofactor == expected.cofactor)
        return key
    }

    private fun titleBytes(title: String): ByteArray {
        require(title == title.trim() && title.length in 1..80)
        require(title.none { Character.isISOControl(it) || Character.getType(it) == Character.FORMAT.toInt() })
        val bytes = title.toByteArray(Charsets.UTF_8)
        require(bytes.size in 1..320 && bytes.toString(Charsets.UTF_8) == title)
        return bytes
    }

    internal fun payload(roster: GroupRoster): ByteArray {
        require(UUID.fromString(roster.groupId).toString() == roster.groupId)
        require(roster.revision in 1..Long.MAX_VALUE - 1)
        require(pinPattern.matches(roster.ownerPin) && roster.ownerPin == pin(roster.ownerSpki))
        key(roster.ownerSpki)
        val title = titleBytes(roster.title)
        val members = roster.memberPins
        require(members.size in 1..MAX_MEMBERS && members == members.sorted().distinct())
        require(roster.ownerPin in members && members.all(pinPattern::matches))
        return ByteArrayOutputStream().also { out ->
            DataOutputStream(out).use { data ->
                data.write(domain)
                data.writeInt(MAGIC)
                data.writeUTF(roster.groupId)
                data.writeLong(roster.revision)
                data.writeShort(title.size)
                data.write(title)
                data.writeUTF(roster.ownerPin)
                data.writeShort(roster.ownerSpki.size)
                data.write(roster.ownerSpki)
                data.writeByte(members.size)
                members.forEach(data::writeUTF)
            }
        }.toByteArray()
    }

    fun sign(roster: GroupRoster, signer: (ByteArray) -> ByteArray): ByteArray {
        val body = payload(roster)
        val signature = signer(body.copyOf())
        require(signature.size in 1..128)
        return ByteArrayOutputStream().also { out ->
            DataOutputStream(out).use {
                it.writeInt(body.size)
                it.write(body)
                it.writeShort(signature.size)
                it.write(signature)
            }
        }.toByteArray().also {
            require(it.size <= MAX_ENVELOPE)
            verify(it, roster.ownerPin)
        }
    }

    /** The expected owner pin comes from a trusted, explicitly paired peer, never the envelope alone. */
    fun verify(envelope: ByteArray, expectedOwnerPin: String): VerifiedGroupRoster {
        require(pinPattern.matches(expectedOwnerPin) && envelope.size in 1..MAX_ENVELOPE)
        val (body, signature) = DataInputStream(ByteArrayInputStream(envelope)).use {
            val size = it.readInt()
            require(size in 1..MAX_ENVELOPE - 6 && size <= it.available() - 2)
            val body = ByteArray(size).apply(it::readFully)
            val sigSize = it.readUnsignedShort()
            require(sigSize in 1..128 && sigSize == it.available())
            body to ByteArray(sigSize).apply(it::readFully)
        }
        val roster = DataInputStream(ByteArrayInputStream(body)).use {
            require(ByteArray(domain.size).apply(it::readFully).contentEquals(domain))
            require(it.readInt() == MAGIC)
            val id = it.readUTF()
            val revision = it.readLong()
            val titleSize = it.readUnsignedShort()
            require(titleSize in 1..320)
            val title = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(ByteArray(titleSize).apply(it::readFully))).toString()
            val owner = it.readUTF()
            require(owner == expectedOwnerPin)
            val spkiSize = it.readUnsignedShort()
            require(spkiSize in 1..1024)
            val spki = ByteArray(spkiSize).apply(it::readFully)
            val count = it.readUnsignedByte()
            require(count in 1..MAX_MEMBERS)
            val pins = List(count) { _ -> it.readUTF() }
            require(it.read() == -1)
            GroupRoster(id, revision, title, owner, spki, pins)
        }
        require(payload(roster).contentEquals(body))
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(key(roster.ownerSpki))
        verifier.update(body)
        require(verifier.verify(signature))
        return VerifiedGroupRoster(roster, MessageDigest.getInstance("SHA-256").digest(body))
    }

    /** Reject rollback, equivocation, ownership change and revision gaps. */
    fun canApply(previous: VerifiedGroupRoster, next: VerifiedGroupRoster): Boolean {
        val before = previous.roster
        val after = next.roster
        if (before.groupId != after.groupId || before.ownerPin != after.ownerPin) return false
        return when (after.revision) {
            before.revision -> previous.samePayload(next)
            before.revision + 1 -> true
            else -> false
        }
    }

    /** Local view only: a removed member must not send or receive new group traffic. */
    fun permitsTraffic(current: VerifiedGroupRoster, localPin: String, senderPin: String, revision: Long): Boolean =
        current.roster.revision == revision &&
            localPin in current.roster.memberPins && senderPin in current.roster.memberPins
}
