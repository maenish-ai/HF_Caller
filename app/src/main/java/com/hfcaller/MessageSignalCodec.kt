package com.hfcaller

import java.io.*
import java.security.MessageDigest
import java.util.UUID

/** Actor's own reaction, read receipt or structured reply reference; never changes the original payload. */
internal data class MessageSignal(val id:String,val author:String,val kind:Int,val revision:Long,val value:String)
internal object MessageSignalCodec {
    const val OPERATION=10
    const val REACTION=1
    const val READ=2
    const val REPLY=3
    const val MAX_FRAME=512
    const val READY=0x53
    const val VERSION=1
    const val ACK=0x41
    val reactions=listOf("","👍","❤️","😂","😮","😢","🙏")
    private fun uuid(s:String)=UUID.fromString(s).toString()==s
    private fun pin(s:String)=s.matches(Regex("[0-9a-f]{64}"))
    fun encode(s:MessageSignal,actor:String,peer:String):ByteArray {
        require(pin(actor)&&pin(peer)&&actor!=peer&&s.author in listOf(actor,peer)&&uuid(s.id))
        require(s.revision in 1L..Long.MAX_VALUE-1)
        when(s.kind){
            REACTION->require(s.value in reactions)
            READ->require(s.author==peer && s.revision==1L && s.value=="")
            REPLY->{
                require(s.author==actor && s.revision==1L)
                val parts=s.value.split(':')
                require(parts.size==2 && parts[0] in listOf(actor,peer) && uuid(parts[1]))
                require(parts[0]!=s.author || parts[1]!=s.id)
            }
            else->error("Unknown signal")
        }
        return ByteArrayOutputStream().also{out->DataOutputStream(out).use{
            it.writeByte(VERSION);it.writeUTF(actor);it.writeUTF(peer);it.writeUTF(s.id)
            it.writeUTF(s.author);it.writeByte(s.kind);it.writeLong(s.revision);it.writeUTF(s.value)
        }}.toByteArray().also{require(it.size<=MAX_FRAME)}
    }
    fun decode(frame:ByteArray,actor:String,peer:String):MessageSignal {
        require(frame.size in 1..MAX_FRAME)
        return DataInputStream(ByteArrayInputStream(frame)).use{
            require(it.readUnsignedByte()==VERSION&&it.readUTF()==actor&&it.readUTF()==peer)
            val s=MessageSignal(it.readUTF(),it.readUTF(),it.readUnsignedByte(),it.readLong(),it.readUTF())
            require(it.read()==-1&&encode(s,actor,peer).contentEquals(frame));s
        }
    }
    fun digest(frame:ByteArray)=MessageDigest.getInstance("SHA-256").digest(frame)
    fun send(input:DataInputStream,output:DataOutputStream,load:()->ByteArray?,ack:(ByteArray)->Unit):Boolean {
        require(input.readUnsignedByte()==READY&&input.readUnsignedByte()==VERSION)
        val frame=load()?:return false
        require(frame.size in 1..MAX_FRAME)
        output.writeInt(frame.size);output.write(frame);output.flush()
        require(input.readUnsignedByte()==ACK)
        val receipt=ByteArray(32).apply(input::readFully)
        require(MessageDigest.isEqual(receipt,digest(frame)))
        ack(frame);return true
    }
    fun receive(input:DataInputStream,output:DataOutputStream,commit:(ByteArray)->Unit){
        output.writeByte(READY);output.writeByte(VERSION);output.flush()
        val size=input.readInt();require(size in 1..MAX_FRAME)
        val frame=ByteArray(size).apply(input::readFully)
        commit(frame);output.writeByte(ACK);output.write(digest(frame));output.flush()
    }
}
