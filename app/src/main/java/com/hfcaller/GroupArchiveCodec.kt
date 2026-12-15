package com.hfcaller

import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.UUID

/** Historical group snapshots only. This format contains no roster signatures, trust or wire queues. */
internal data class GroupArchiveHeader(val source:String,val groupId:String,val owner:String,
                                       val revision:Long,val title:String)
internal data class GroupArchiveMessage(val sender:String,val id:String,val revision:Long,val time:Long,val body:String)
internal object GroupArchiveCodec {
    private const val MAGIC=0x48464741 // HFGA, distinct from HFG1 invitations and chat records
    private const val VERSION=1
    const val MAX_MESSAGES=256
    private val pin=Regex("[0-9a-f]{64}")
    private fun id(value:String){require(UUID.fromString(value).toString()==value)}
    private fun stringBytes(value:String,max:Int):ByteArray=value.toByteArray(Charsets.UTF_8).also{
        require(it.size in 1..max && it.toString(Charsets.UTF_8)==value)
    }
    private fun header(h:GroupArchiveHeader){
        require(pin.matches(h.source)&&pin.matches(h.owner));id(h.groupId)
        require(h.revision in 1 until Long.MAX_VALUE && h.title==h.title.trim() && h.title.length in 1..80)
        require(h.title.none{Character.isISOControl(it)||Character.getType(it)==Character.FORMAT.toInt()})
        stringBytes(h.title,320).fill(0)
    }
    private fun message(m:GroupArchiveMessage,h:GroupArchiveHeader){
        require(pin.matches(m.sender));id(m.id)
        require(m.revision in 1..h.revision && m.time>0 && m.body.isNotBlank())
        stringBytes(m.body,16384).fill(0)
    }
    private fun writeString(output:DataOutputStream,value:String,max:Int){
        val bytes=stringBytes(value,max)
        try{output.writeInt(bytes.size);output.write(bytes)}finally{bytes.fill(0)}
    }
    private fun readString(input:DataInputStream,max:Int):String {
        val size=input.readInt();require(size in 1..max)
        val bytes=ByteArray(size).apply(input::readFully)
        return try{bytes.toString(Charsets.UTF_8).also{require(it.toByteArray(Charsets.UTF_8).contentEquals(bytes))}}finally{bytes.fill(0)}
    }
    fun write(output:DataOutputStream,h:GroupArchiveHeader,rows:Sequence<GroupArchiveMessage>){
        header(h)
        output.writeInt(MAGIC);output.writeByte(VERSION)
        output.writeUTF(h.source);output.writeUTF(h.groupId);output.writeUTF(h.owner);output.writeLong(h.revision)
        writeString(output,h.title,320)
        var previous="";var count=0
        for(m in rows){
            message(m,h);val key=m.sender+":"+m.id
            require(++count<=MAX_MESSAGES && key>previous);previous=key
            output.writeByte(1);output.writeUTF(m.sender);output.writeUTF(m.id)
            output.writeLong(m.revision);output.writeLong(m.time);writeString(output,m.body,16384)
        }
        output.writeByte(0)
    }
    /** Caller authenticates the complete envelope before calling and uses one DB transaction. */
    fun read(input:DataInputStream,begin:(GroupArchiveHeader)->Unit,consume:(GroupArchiveHeader,GroupArchiveMessage)->Unit){
        require(input.readInt()==MAGIC && input.readUnsignedByte()==VERSION)
        val h=GroupArchiveHeader(input.readUTF(),input.readUTF(),input.readUTF(),input.readLong(),readString(input,320))
        header(h);begin(h)
        var previous="";var count=0
        while(true){
            val tag=input.readUnsignedByte()
            if(tag==0){require(input.read()==-1);return}
            require(tag==1 && ++count<=MAX_MESSAGES)
            val m=GroupArchiveMessage(input.readUTF(),input.readUTF(),input.readLong(),input.readLong(),readString(input,16384))
            message(m,h);val key=m.sender+":"+m.id
            require(key>previous);previous=key;consume(h,m)
        }
    }
}
