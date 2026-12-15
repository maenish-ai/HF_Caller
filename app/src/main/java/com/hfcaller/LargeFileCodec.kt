package com.hfcaller

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID

/** HFL1 manifest and HFC2 chunk frames. Used only inside a future authenticated direct operation. */
internal data class LargeFileManifest(
    val transferId: String, val senderPin: String, val recipientPin: String,
    val name: String, val mime: String, val size: Long, val wholeHash: String,
    val chunkHashes: List<String>
)

internal object LargeFileCodec {
    const val CHUNK_SIZE = 64 * 1024
    const val MAX_FILE = 32L * 1024 * 1024
    const val MAX_CHUNKS = 512
    const val MAX_MANIFEST = 20 * 1024
    const val MAX_FRAME = CHUNK_SIZE + 128
    private const val MANIFEST_MAGIC = 0x48464c31
    private const val CHUNK_MAGIC = 0x48464332
    private val hex = Regex("[0-9a-f]{64}")

    private fun hash(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
    private fun hexOf(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun decodeHex(value: String): ByteArray {
        require(hex.matches(value))
        return ByteArray(32) { index -> value.substring(index * 2, index * 2 + 2).toInt(16).toByte() }
    }
    private fun chunkCount(size: Long): Int {
        require(size in 1..MAX_FILE)
        return ((size + CHUNK_SIZE - 1) / CHUNK_SIZE).toInt()
    }

    fun chunkLength(size: Long, index: Int): Int {
        require(index in 0 until chunkCount(size))
        return minOf(CHUNK_SIZE.toLong(), size - index.toLong() * CHUNK_SIZE).toInt()
    }

    private fun validate(m: LargeFileManifest) {
        require(UUID.fromString(m.transferId).toString() == m.transferId)
        require(hex.matches(m.senderPin) && hex.matches(m.recipientPin) && m.senderPin != m.recipientPin)
        require(m.name == AttachmentCodec.safeName(m.name) && m.name.toByteArray(Charsets.UTF_8).toString(Charsets.UTF_8) == m.name)
        require(m.mime == AttachmentCodec.safeMime(m.mime))
        require(hex.matches(m.wholeHash) && m.chunkHashes.size == chunkCount(m.size) &&
            m.chunkHashes.all(hex::matches))
    }

    /** Read the selected source once with bounded memory. Caller must later verify each transmitted chunk. */
    fun build(input: InputStream, size: Long, name: String?, mime: String?,
              senderPin: String, recipientPin: String): LargeFileManifest {
        val count = chunkCount(size)
        val whole = MessageDigest.getInstance("SHA-256")
        val hashes = List(count) { i ->
            val bytes = ExactTransferInput.read(input, chunkLength(size, i), CHUNK_SIZE)
            try {
                whole.update(bytes)
                hexOf(hash(bytes))
            } finally { bytes.fill(0) }
        }
        ExactTransferInput.requireEnd(input)
        return LargeFileManifest(UUID.randomUUID().toString(), senderPin, recipientPin,
            AttachmentCodec.safeName(name), AttachmentCodec.safeMime(mime), size,
            hexOf(whole.digest()), hashes).also(::validate)
    }

    fun encodeManifest(m: LargeFileManifest): ByteArray {
        validate(m)
        return ByteArrayOutputStream().also { out ->
            DataOutputStream(out).use {
                it.writeInt(MANIFEST_MAGIC)
                it.writeUTF(m.transferId)
                it.writeUTF(m.senderPin)
                it.writeUTF(m.recipientPin)
                it.writeUTF(m.name)
                it.writeUTF(m.mime)
                it.writeLong(m.size)
                it.write(decodeHex(m.wholeHash))
                it.writeShort(m.chunkHashes.size)
                m.chunkHashes.forEach { digest -> it.write(decodeHex(digest)) }
            }
        }.toByteArray().also { require(it.size <= MAX_MANIFEST) }
    }

    /** The sender pin is from the TLS certificate; never trust an envelope-supplied identity. */
    fun decodeManifest(frame: ByteArray, authenticatedSenderPin: String, localPin: String): LargeFileManifest {
        require(frame.size in 1..MAX_MANIFEST)
        return DataInputStream(ByteArrayInputStream(frame)).use {
            require(it.readInt() == MANIFEST_MAGIC)
            val id = it.readUTF()
            val sender = it.readUTF()
            val recipient = it.readUTF()
            require(sender == authenticatedSenderPin && recipient == localPin)
            val name = it.readUTF()
            val mime = it.readUTF()
            val size = it.readLong()
            val whole = hexOf(ByteArray(32).apply(it::readFully))
            val count = it.readUnsignedShort()
            require(count in 1..MAX_CHUNKS && count == chunkCount(size) && it.available() == count * 32)
            val hashes = List(count) { _ -> hexOf(ByteArray(32).apply(it::readFully)) }
            LargeFileManifest(id, sender, recipient, name, mime, size, whole, hashes).also { manifest ->
                require(encodeManifest(manifest).contentEquals(frame))
            }
        }
    }

    fun manifestDigest(m: LargeFileManifest): ByteArray = hash(encodeManifest(m))

    private fun verifyChunk(m: LargeFileManifest, index: Int, bytes: ByteArray) {
        require(bytes.size == chunkLength(m.size, index))
        require(MessageDigest.isEqual(hash(bytes), decodeHex(m.chunkHashes[index])))
    }

    /** A chunk can be retried independently. It is bound to one exact manifest and recipient. */
    fun encodeChunk(m: LargeFileManifest, index: Int, bytes: ByteArray, localPin: String): ByteArray {
        require(m.senderPin == localPin)
        verifyChunk(m, index, bytes)
        return ByteArrayOutputStream().also { out ->
            DataOutputStream(out).use {
                it.writeInt(CHUNK_MAGIC)
                it.write(manifestDigest(m))
                it.writeInt(index)
                it.writeInt(bytes.size)
                it.write(bytes)
            }
        }.toByteArray().also { require(it.size <= MAX_FRAME) }
    }

    data class Chunk(val index: Int, val bytes: ByteArray)

    fun decodeChunk(m: LargeFileManifest, frame: ByteArray, authenticatedSenderPin: String, localPin: String): Chunk {
        require(m.senderPin == authenticatedSenderPin && m.recipientPin == localPin)
        require(frame.size in 1..MAX_FRAME)
        return DataInputStream(ByteArrayInputStream(frame)).use {
            require(it.readInt() == CHUNK_MAGIC)
            require(MessageDigest.isEqual(ByteArray(32).apply(it::readFully), manifestDigest(m)))
            val index = it.readInt()
            val length = it.readInt()
            require(length == chunkLength(m.size, index) && it.available() == length)
            val bytes = ExactTransferInput.read(it,length,CHUNK_SIZE)
            try {
                verifyChunk(m, index, bytes)
                Chunk(index, bytes)
            } catch (failure: Throwable) {
                bytes.fill(0)
                throw failure
            }
        }
    }
}
