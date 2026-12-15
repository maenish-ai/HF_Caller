package com.hfcaller

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.util.UUID

internal data class MessageMutation(val id:String,val revision:Long,val action:Int,
                                    val baseDigest:ByteArray,val body:ByteArray) {
    companion object { const val EDIT=1; const val DELETE=2 }
}

/** Bounded, identity-bound control packet inside an existing pinned TLS session. */
internal object MessageMutationCodec {
    const val OPERATION=6
    const val MAX_FRAME=MAX_TEXT+512
    private const val MAGIC=0x48464d31
    private const val VERSION=1
    private const val READY=0x4d
    private const val ACK=0x41

    private fun validate(m:MessageMutation,sender:String,recipient:String) {
        require(UUID.fromString(m.id).toString()==m.id)
        require(sender.matches(Regex("[0-9a-f]{64}")) && recipient.matches(Regex("[0-9a-f]{64}")) && sender!=recipient)
        require(m.revision in 1L..Long.MAX_VALUE-1 && m.baseDigest.size==32)
        when(m.action) {
            MessageMutation.EDIT -> {
                require(m.body.size in 1..MAX_TEXT)
                val text=m.body.toString(Charsets.UTF_8)
                require(text.isNotBlank() && text.toByteArray(Charsets.UTF_8).contentEquals(m.body))
            }
            MessageMutation.DELETE -> require(m.body.isEmpty())
            else -> error("Unknown message mutation")
        }
    }
    fun encode(m:MessageMutation,sender:String,recipient:String):ByteArray {
        validate(m,sender,recipient)
        return ByteArrayOutputStream().also { out ->
            DataOutputStream(out).use {
                it.writeInt(MAGIC);it.writeByte(VERSION);it.writeUTF(sender);it.writeUTF(recipient)
                it.writeUTF(m.id);it.writeLong(m.revision);it.writeByte(m.action)
                it.write(m.baseDigest);it.writeInt(m.body.size);it.write(m.body)
            }
        }.toByteArray().also{require(it.size<=MAX_FRAME)}
    }
    fun decode(frame:ByteArray,sender:String,recipient:String):MessageMutation {
        require(frame.size in 1..MAX_FRAME)
        return DataInputStream(ByteArrayInputStream(frame)).use {
            require(it.readInt()==MAGIC && it.readUnsignedByte()==VERSION)
            require(it.readUTF()==sender && it.readUTF()==recipient)
            val id=it.readUTF();val revision=it.readLong();val action=it.readUnsignedByte()
            val digest=ByteArray(32).apply(it::readFully)
            val size=it.readInt();require(size in 0..MAX_TEXT && it.available()==size)
            val m=MessageMutation(id,revision,action,digest,ByteArray(size).apply(it::readFully))
            require(encode(m,sender,recipient).contentEquals(frame))
            m
        }
    }
    fun digest(frame:ByteArray)=MessageDigest.getInstance("SHA-256").digest(frame)
    fun send(input:DataInputStream,output:DataOutputStream,load:()->Pair<String,ByteArray>?,
             acknowledge:(String,ByteArray)->Unit):Boolean {
        require(input.readUnsignedByte()==READY && input.readUnsignedByte()==VERSION)
        val (id,frame)=load()?:return false
        require(frame.size in 1..MAX_FRAME)
        output.writeInt(frame.size);output.write(frame);output.flush()
        require(input.readUnsignedByte()==ACK)
        val hash=ByteArray(32).apply(input::readFully)
        require(MessageDigest.isEqual(hash,digest(frame)))
        acknowledge(id,hash)
        return true
    }
    fun receive(input:DataInputStream,output:DataOutputStream,commit:(ByteArray)->Unit) {
        output.writeByte(READY);output.writeByte(VERSION);output.flush()
        val size=input.readInt();require(size in 1..MAX_FRAME)
        val frame=ByteArray(size).apply(input::readFully)
        commit(frame)
        output.writeByte(ACK);output.write(digest(frame));output.flush()
    }
}
