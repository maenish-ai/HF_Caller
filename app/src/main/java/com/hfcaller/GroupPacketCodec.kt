package com.hfcaller

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.UUID

/** Initial group text only. Frames require a separately authenticated, pinned mTLS connection. */
internal data class GroupTextPacket(
    val groupId: String,
    val revision: Long,
    val senderPin: String,
    val recipientPin: String,
    val messageId: String,
    val text: String
)

internal object GroupPacketCodec {
    private const val MAGIC = 0x48464754 // HFGT; never a one-to-one HFC1 operation
    private const val VERSION = 1
    const val MAX_PACKET = MAX_TEXT + 512

    private fun canonicalId(value: String) = UUID.fromString(value).toString() == value

    private fun validate(packet: GroupTextPacket, roster: VerifiedGroupRoster) {
        val current = roster.roster
        require(canonicalId(packet.groupId) && canonicalId(packet.messageId))
        require(packet.groupId == current.groupId && packet.revision == current.revision)
        require(packet.senderPin != packet.recipientPin)
        require(packet.senderPin in current.memberPins && packet.recipientPin in current.memberPins)
        require(packet.text.isNotBlank())
        val bytes = packet.text.toByteArray(Charsets.UTF_8)
        require(bytes.size in 1..MAX_TEXT && bytes.toString(Charsets.UTF_8) == packet.text)
    }

    /** Caller selects each paired recipient; caller must also enforce durable local roster state. */
    fun encode(packet: GroupTextPacket, roster: VerifiedGroupRoster, localPin: String): ByteArray {
        require(packet.senderPin == localPin)
        validate(packet, roster)
        val bytes = packet.text.toByteArray(Charsets.UTF_8)
        return ByteArrayOutputStream().also { out ->
            DataOutputStream(out).use {
                it.writeInt(MAGIC)
                it.writeByte(VERSION)
                it.writeUTF(packet.groupId)
                it.writeLong(packet.revision)
                it.write(roster.rosterDigest())
                it.writeUTF(packet.senderPin)
                it.writeUTF(packet.recipientPin)
                it.writeUTF(packet.messageId)
                it.writeInt(bytes.size)
                it.write(bytes)
            }
        }.toByteArray().also { require(it.size <= MAX_PACKET) }
    }

    /**
     * The authenticatedSenderPin MUST come from the verified TLS certificate.
     * The local pin comes from the existing Keystore identity. The packet is not
     * independently authenticated without that channel. This function is not a listener.
     */
    fun decode(frame: ByteArray, roster: VerifiedGroupRoster,
               authenticatedSenderPin: String, localPin: String): GroupTextPacket {
        require(frame.size in 1..MAX_PACKET)
        return DataInputStream(ByteArrayInputStream(frame)).use {
            require(it.readInt() == MAGIC && it.readUnsignedByte() == VERSION)
            val id = it.readUTF()
            val revision = it.readLong()
            val digest = ByteArray(32).apply(it::readFully)
            require(MessageDigest.isEqual(digest, roster.rosterDigest()))
            val sender = it.readUTF()
            val recipient = it.readUTF()
            require(sender == authenticatedSenderPin && recipient == localPin)
            val message = it.readUTF()
            val size = it.readInt()
            require(size in 1..MAX_TEXT && it.available() == size)
            val bytes = ByteArray(size).apply(it::readFully)
            val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
            require(it.read() == -1)
            GroupTextPacket(id, revision, sender, recipient, message, text).also { packet ->
                validate(packet, roster)
                // Reject alternate modified-UTF encodings and ambiguous framing.
                require(encode(packet, roster, sender).contentEquals(frame))
            }
        }
    }
}
