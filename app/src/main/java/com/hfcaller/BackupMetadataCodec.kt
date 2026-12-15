package com.hfcaller

import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.UUID

/** HFB4 plaintext extension inside the authenticated backup envelope. No credentials,
 * automatic privacy opt-ins, peer trust, or pending wire controls in these records. */
internal sealed interface BackupMetadata {
    data class Conversation(val peer: String, val pinned: Boolean, val archived: Boolean,
                            val blocked: Boolean, val muted: Boolean): BackupMetadata
    data class Draft(val peer: String, val body: String): BackupMetadata
    data class Pin(val peer: String, val id: String, val outgoing: Boolean): BackupMetadata
    data class Call(val id: String, val peer: String, val outgoing: Boolean, val kind: String,
                    val outcome: String, val started: Long, val duration: Long): BackupMetadata
}

internal object BackupMetadataCodec {
    private const val MAGIC = 0x48464d34
    private const val MAX_RECORDS = 100_000
    private const val MAX_DRAFT = 16_384
    private val pinPattern = Regex("[0-9a-f]{64}")
    private val outcomes = setOf("ANSWERED", "MISSED", "NOT_ACCEPTED", "FAILED", "BUSY")

    private fun pin(value: String) { require(pinPattern.matches(value)) }
    private fun id(value: String) { require(UUID.fromString(value).toString() == value) }
    private fun draftBytes(value: String): ByteArray = value.toByteArray(Charsets.UTF_8).also {
        require(it.size in 1..MAX_DRAFT && it.toString(Charsets.UTF_8) == value)
    }
    private fun validate(record: BackupMetadata) {
        when (record) {
            is BackupMetadata.Conversation -> pin(record.peer)
            is BackupMetadata.Draft -> { pin(record.peer); draftBytes(record.body) }
            is BackupMetadata.Pin -> { pin(record.peer); id(record.id) }
            is BackupMetadata.Call -> {
                pin(record.peer); id(record.id)
                require(record.kind in setOf("AUDIO", "VIDEO") && record.outcome in outcomes)
                require(record.started > 0 && record.duration >= 0)
            }
        }
    }
    private fun type(record: BackupMetadata): Int = when (record) {
        is BackupMetadata.Conversation -> 1
        is BackupMetadata.Draft -> 2
        is BackupMetadata.Pin -> 3
        is BackupMetadata.Call -> 4
    }
    private fun key(record: BackupMetadata): String = when (record) {
        is BackupMetadata.Conversation -> record.peer
        is BackupMetadata.Draft -> record.peer
        is BackupMetadata.Pin -> record.peer
        is BackupMetadata.Call -> record.id
    }
    private fun DataInputStream.flag(): Boolean = when (readUnsignedByte()) {
        0 -> false; 1 -> true; else -> error("Invalid flag")
    }
    fun start(output: DataOutputStream) { output.writeInt(MAGIC) }
    fun end(output: DataOutputStream) { output.writeByte(0) }
    fun write(output: DataOutputStream, record: BackupMetadata) {
        validate(record)
        output.writeByte(type(record))
        when (record) {
            is BackupMetadata.Conversation -> {
                output.writeUTF(record.peer); output.writeBoolean(record.pinned); output.writeBoolean(record.archived)
                output.writeBoolean(record.blocked); output.writeBoolean(record.muted)
            }
            is BackupMetadata.Draft -> {
                val bytes = draftBytes(record.body)
                try { output.writeUTF(record.peer); output.writeInt(bytes.size); output.write(bytes) }
                finally { bytes.fill(0) }
            }
            is BackupMetadata.Pin -> {
                output.writeUTF(record.peer); output.writeUTF(record.id); output.writeBoolean(record.outgoing)
            }
            is BackupMetadata.Call -> {
                output.writeUTF(record.id); output.writeUTF(record.peer); output.writeBoolean(record.outgoing)
                output.writeUTF(record.kind); output.writeUTF(record.outcome)
                output.writeLong(record.started); output.writeLong(record.duration)
            }
        }
    }

    /** Caller must authenticate the whole backup first and apply records transactionally. */
    fun read(input: DataInputStream, allowRecords: Boolean, consume: (BackupMetadata) -> Unit) {
        require(input.readInt() == MAGIC)
        var count = 0
        var previousType = 0
        var previousKey = ""
        while (true) {
            val tag = input.readUnsignedByte()
            if (tag == 0) { require(input.read() == -1); return }
            require(allowRecords && ++count <= MAX_RECORDS && tag in 1..4 && tag >= previousType)
            val record = when (tag) {
                1 -> BackupMetadata.Conversation(input.readUTF(), input.flag(), input.flag(), input.flag(), input.flag())
                2 -> {
                    val peer = input.readUTF()
                    val size = input.readInt(); require(size in 1..MAX_DRAFT)
                    val bytes = ByteArray(size).apply(input::readFully)
                    val body = try {
                        bytes.toString(Charsets.UTF_8).also { require(it.toByteArray(Charsets.UTF_8).contentEquals(bytes)) }
                    } finally { bytes.fill(0) }
                    BackupMetadata.Draft(peer, body)
                }
                3 -> BackupMetadata.Pin(input.readUTF(), input.readUTF(), input.flag())
                else -> BackupMetadata.Call(input.readUTF(), input.readUTF(), input.flag(), input.readUTF(),
                    input.readUTF(), input.readLong(), input.readLong())
            }
            validate(record)
            val key = key(record)
            require(tag > previousType || key > previousKey)
            previousType = tag; previousKey = key
            consume(record)
        }
    }
}
