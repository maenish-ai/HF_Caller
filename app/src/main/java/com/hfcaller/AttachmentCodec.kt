package com.hfcaller

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.security.MessageDigest

/** Bounded, versioned file envelope. No paths, execution, or external storage permissions. */
internal object AttachmentCodec {
    const val MAX_FILE = 512 * 1024
    const val MAX_ENVELOPE = MAX_FILE + 2048
    private const val MAGIC = 0x48464131

    data class Attachment(val name: String, val mime: String, val bytes: ByteArray)

    fun safeName(name: String?): String {
        val value = name?.trim().orEmpty()
        return if (value.length in 1..180 && value != "." && value != ".." &&
            !value.endsWith(".") && value.none {
                it in "/\\:*?\"<>|" || Character.isISOControl(it) ||
                    Character.getType(it) == Character.FORMAT.toInt()
            }) value else "attachment.bin"
    }

    fun safeMime(mime: String?): String {
        val value = mime?.lowercase(java.util.Locale.ROOT).orEmpty()
        return if (value.length <= 100 && value.matches(Regex("[a-z0-9!#$&^_.+-]+/[a-z0-9!#$&^_.+-]+")))
            value else "application/octet-stream"
    }

    fun readBounded(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (n == 0) {
                val value = input.read()
                if (value < 0) break
                require(out.size() < MAX_FILE)
                out.write(value)
            } else {
                require(n <= MAX_FILE - out.size())
                out.write(buffer, 0, n)
            }
        }
        return out.toByteArray()
    }

    fun encode(name: String?, mime: String?, bytes: ByteArray): ByteArray {
        require(bytes.size <= MAX_FILE)
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use {
            it.writeInt(MAGIC)
            it.writeUTF(safeName(name))
            it.writeUTF(safeMime(mime))
            it.writeInt(bytes.size)
            it.write(MessageDigest.getInstance("SHA-256").digest(bytes))
            it.write(bytes)
        }
        return out.toByteArray().also { require(it.size <= MAX_ENVELOPE) }
    }

    fun decode(envelope: ByteArray): Attachment {
        require(envelope.size in 1..MAX_ENVELOPE)
        return DataInputStream(ByteArrayInputStream(envelope)).use {
            require(it.readInt() == MAGIC)
            val name = it.readUTF()
            val mime = it.readUTF()
            require(name == safeName(name) && mime == safeMime(mime))
            val size = it.readInt()
            require(size in 0..MAX_FILE && it.available() == 32 + size)
            val digest = ByteArray(32).apply(it::readFully)
            val bytes = ByteArray(size).apply(it::readFully)
            require(MessageDigest.isEqual(digest, MessageDigest.getInstance("SHA-256").digest(bytes)))
            require(it.read() == -1)
            Attachment(name, mime, bytes)
        }
    }
}

internal fun validPayloadSize(kind: Int, size: Int): Boolean = when (kind) {
    1 -> size in 1..MAX_TEXT
    2 -> size in 1..MAX_IMAGE
    3 -> size in 1..AttachmentCodec.MAX_ENVELOPE
    else -> false
}

internal fun requireValidPayload(kind: Int, bytes: ByteArray) {
    require(validPayloadSize(kind, bytes.size))
    if (kind == 3) AttachmentCodec.decode(bytes)
}
