package com.hfcaller

import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.util.UUID

/** One request per already authenticated direct TLS stream. No legacy fallback. */
internal object LargeFileWire {
    const val OPERATION = 5
    private const val READY = 0x4c
    private const val VERSION = 1
    private const val OFFER = 1
    private const val CHUNK = 2
    private const val FINISH = 3
    // Optional v1 extension. Older receivers reject the unknown command without an ACK.
    private const val CANCEL = 4
    private const val ACK = 0x41

    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
    private fun validId(id: String) { require(UUID.fromString(id).toString() == id) }
    private fun readFrame(input: DataInputStream, max: Int): ByteArray {
        val size = input.readInt()
        require(size in 1..max)
        return ExactTransferInput.read(input,size,max)
    }
    private fun writeFrame(output: DataOutputStream, frame: ByteArray, max: Int) {
        require(frame.size in 1..max)
        output.writeInt(frame.size)
        output.write(frame)
    }
    private fun negotiate(input: DataInputStream) {
        require(input.readUnsignedByte() == READY && input.readUnsignedByte() == VERSION)
    }
    private fun readAck(input: DataInputStream, expected: ByteArray) {
        require(input.readUnsignedByte() == ACK)
        require(MessageDigest.isEqual(expected, ExactTransferInput.read(input,32,32)))
    }
    private fun ack(output: DataOutputStream, hash: ByteArray) {
        output.writeByte(ACK); output.write(hash); output.flush()
    }

    /** Caller must supply the actual authenticated recipient certificate pin. */
    fun offer(input: DataInputStream, output: DataOutputStream, sender: LargeFileSendStore,
              recipient: String, id: String,allowed:()->Boolean={true}): FileReceiveState {
        negotiate(input)
        require(allowed())
        val frame = sender.offer(recipient, id)
        require(allowed())
        output.writeByte(OFFER)
        writeFrame(output, frame, LargeFileCodec.MAX_MANIFEST)
        output.flush()
        val state = when (input.readUnsignedByte()) {
            1 -> FileReceiveState.OFFERED
            2 -> FileReceiveState.ACCEPTED
            3 -> FileReceiveState.COMPLETE
            4 -> FileReceiveState.CANCELLED
            else -> error("Invalid offer response")
        }
        val expected = digest(frame)
        require(MessageDigest.isEqual(expected, ExactTransferInput.read(input,32,32)))
        if (state == FileReceiveState.ACCEPTED || state == FileReceiveState.COMPLETE) {
            sender.remoteAccepted(recipient,id,expected)
        } else if (state == FileReceiveState.CANCELLED) {
            sender.remoteCancelled(recipient,id,expected)
        }
        return state
    }

    /** Send at most one outstanding chunk; no transmission before receiver acceptance. */
    fun chunk(input: DataInputStream, output: DataOutputStream, sender: LargeFileSendStore,
              recipient: String, id: String,allowed:()->Boolean={true}): Boolean {
        negotiate(input)
        require(allowed())
        validId(id)
        val (index,frame) = sender.nextChunk(recipient,id) ?: return false
        try {
            require(allowed())
            output.writeByte(CHUNK)
            output.writeUTF(id)
            writeFrame(output,frame,LargeFileCodec.MAX_FRAME)
            output.flush()
            val expected = digest(frame)
            readAck(input,expected)
            sender.acknowledge(recipient,id,index,expected)
            return true
        } finally { frame.fill(0) }
    }

    /** Completion is distinct from acknowledging the last part. */
    fun finish(input: DataInputStream, output: DataOutputStream, sender: LargeFileSendStore,
               recipient: String, id: String,allowed:()->Boolean={true}) {
        negotiate(input)
        require(allowed())
        val progress = requireNotNull(sender.progress(recipient,id))
        require(progress.state in listOf(FileSendState.CHUNKS_ACKED,FileSendState.COMPLETE))
        val manifest = sender.offer(recipient,id)
        val expected = digest(manifest)
        require(allowed())
        output.writeByte(FINISH)
        output.writeUTF(id)
        output.write(expected)
        output.flush()
        readAck(input,expected)
        sender.complete(recipient,id,expected)
    }

    fun cancel(input: DataInputStream, output: DataOutputStream, sender: LargeFileSendStore,
               recipient: String, id: String,allowed:()->Boolean={true}) {
        negotiate(input)
        require(allowed())
        validId(id)
        val expected = sender.cancellationDigest(recipient,id)
        require(allowed())
        output.writeByte(CANCEL)
        output.writeUTF(id)
        output.write(expected)
        output.flush()
        readAck(input,expected)
        sender.confirmRemoteCancellation(recipient,id,expected)
    }

    /** authenticatedSender comes from the certificate, never from a request field. */
    fun receive(input: DataInputStream, output: DataOutputStream, receiver: LargeFileReceiveStore,
                authenticatedSender: String,allowed:()->Boolean={true},newOffer:()->Unit={}) {
        output.writeByte(READY); output.writeByte(VERSION); output.flush()
        when (input.readUnsignedByte()) {
            OFFER -> {
                val frame = readFrame(input,LargeFileCodec.MAX_MANIFEST)
                require(allowed())
                val result=receiver.offerDetailed(frame,authenticatedSender)
                if(result.created)newOffer()
                output.writeByte(when (result.state) {
                    FileReceiveState.OFFERED -> 1
                    FileReceiveState.ACCEPTED -> 2
                    FileReceiveState.COMPLETE -> 3
                    FileReceiveState.CANCELLED -> 4
                })
                output.write(digest(frame)); output.flush()
            }
            CHUNK -> {
                val id = input.readUTF()
                validId(id)
                val frame = readFrame(input,LargeFileCodec.MAX_FRAME)
                try {
                    require(allowed())
                    receiver.receive(authenticatedSender,id,frame)
                    ack(output,digest(frame))
                } finally { frame.fill(0) }
            }
            FINISH -> {
                val id = input.readUTF()
                validId(id)
                val expected = ExactTransferInput.read(input,32,32)
                val progress = requireNotNull(receiver.progress(authenticatedSender,id))
                require(MessageDigest.isEqual(expected,LargeFileCodec.manifestDigest(progress.manifest)))
                require(allowed())
                receiver.finish(authenticatedSender,id)
                ack(output,expected)
            }
            CANCEL -> {
                val id = input.readUTF()
                validId(id)
                val expected = ExactTransferInput.read(input,32,32)
                require(allowed())
                receiver.cancelFromSender(authenticatedSender,id,expected)
                ack(output,expected)
            }
            else -> error("Unknown file request")
        }
    }
}
