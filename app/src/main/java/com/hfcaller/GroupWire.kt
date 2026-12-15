package com.hfcaller

import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.util.UUID

/**
 * One bounded group operation on an already authenticated, pinned TLS stream.
 * This adapter is intentionally not registered in DirectConnection yet.
 */
internal object GroupWire {
    const val OPERATION = 4
    private const val VERSION = 1
    private const val READY = 0x47
    private const val ACK = 0x41

    private fun id(value: String) {
        require(UUID.fromString(value).toString() == value)
    }

    private fun digest(frame: ByteArray) = MessageDigest.getInstance("SHA-256").digest(frame)

    /**
     * Caller has sent the HFC1 header and OPERATION, and has verified the
     * recipient's certificate pin. The loader rechecks membership after
     * negotiation, not before opening the socket. No fallback to old opcodes.
     */
    fun send(input: DataInputStream, output: DataOutputStream, groupId: String,
             load: () -> PendingGroupText?, acknowledge: (PendingGroupText, ByteArray) -> Unit): Boolean {
        id(groupId)
        require(input.readUnsignedByte() == READY && input.readUnsignedByte() == VERSION)
        val pending = load() ?: return false
        id(pending.messageId)
        require(pending.frame.size in 1..GroupPacketCodec.MAX_PACKET)
        val frame = pending.frame.copyOf()
        val expected = digest(frame)
        output.writeUTF(groupId)
        output.writeInt(frame.size)
        output.write(frame)
        output.flush()
        require(input.readUnsignedByte() == ACK)
        val received = ByteArray(32).apply(input::readFully)
        require(MessageDigest.isEqual(expected, received))
        acknowledge(pending, received)
        return true
    }

    /**
     * The caller has verified the sender pin and dispatched OPERATION.
     * commit must return only after validating the exact frame, current group
     * authorization and durable commit (including exact duplicate handling).
     * An exception closes the stream without an ACK.
     */
    fun receive(input: DataInputStream, output: DataOutputStream,
                commit: (String, ByteArray) -> Unit) {
        output.writeByte(READY)
        output.writeByte(VERSION)
        output.flush()
        val groupId = input.readUTF()
        id(groupId)
        val size = input.readInt()
        require(size in 1..GroupPacketCodec.MAX_PACKET)
        val frame = ByteArray(size).apply(input::readFully)
        val hash = digest(frame)
        commit(groupId, frame)
        output.writeByte(ACK)
        output.write(hash)
        output.flush()
    }
}
