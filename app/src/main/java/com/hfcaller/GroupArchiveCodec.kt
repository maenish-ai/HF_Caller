package com.hfcaller

import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.UUID

/** Historical group snapshots only. This format contains no roster signatures, trust or wire queues. */
internal data class GroupArchiveHeader(val source:String,val groupId:String,val owner:String,
                                       val revision:Long,val title:String)
internal data class GroupArchiveMessage(val sender:String,val id:String,val revision:Long,val time:Long,val body:String)
internal data class GroupArchiveCall(val sessionId:String,val initiator:String,val outgoing:Boolean,
                                     val kind:String,val outcome:String,val startedAt:Long,val durationMs:Long)
internal object GroupArchiveCodec {
    private const val MAGIC=0x48464741 // HFGA, distinct from HFG1 invitations and chat records
    private const val VERSION=2
    const val MAX_MESSAGES=256
    const val MAX_CALLS=500
    private val pin=Regex("[0-9a-f]{64}")
    private fun id(value:String){require(UUID.fromString(value).toString()==value)}
    private fun stringBytes(value:String,max:Int):ByteArray {
        val bytes=value.toByteArray(Charsets.UTF_8)
        try {
            require(bytes.size in 1..max && bytes.toString(Charsets.UTF_8)==value)
            return bytes
        } catch(failure:Throwable) {
            bytes.fill(0)
            throw failure
        }
    }
    private fun validateString(value:String,max:Int) {
        stringBytes(value,max).fill(0)
    }
    private fun header(h:GroupArchiveHeader){
        require(pin.matches(h.source)&&pin.matches(h.owner));id(h.groupId)
        require(h.revision in 1 until Long.MAX_VALUE && h.title==h.title.trim() && h.title.length in 1..80)
        require(h.title.none{Character.isISOControl(it)||Character.getType(it)==Character.FORMAT.toInt()})
        validateString(h.title,320)
    }
    private fun message(m:GroupArchiveMessage,h:GroupArchiveHeader){
        require(pin.matches(m.sender));id(m.id)
        require(m.revision in 1..h.revision && m.time>0 && m.body.isNotBlank())
        validateString(m.body,16384)
    }
    private fun call(c:GroupArchiveCall,h:GroupArchiveHeader){
        id(c.sessionId);require(pin.matches(c.initiator) && c.outgoing==(c.initiator==h.source))
        require(c.kind in setOf("AUDIO","VIDEO") && c.outcome in setOf("ANSWERED","MISSED","NOT_ACCEPTED","FAILED","BUSY"))
        require(c.startedAt>0 && c.durationMs>=0 && (c.outcome=="ANSWERED" || c.durationMs==0L))
    }
    private fun writeString(output:DataOutputStream,value:String,max:Int){
        val bytes=stringBytes(value,max)
        try{output.writeInt(bytes.size);output.write(bytes)}finally{bytes.fill(0)}
    }
    private fun readString(input:DataInputStream,max:Int):String {
        val size=input.readInt();require(size in 1..max)
        val bytes=ByteArray(size).apply(input::readFully)
        return try {
            val decoded=Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
            try { decoded.toString() }
            finally { if(decoded.hasArray())decoded.array().fill(Char.MIN_VALUE) }
        } finally { bytes.fill(0) }
    }
    /** Fixed protocol identifiers are ASCII; bound their encoded length before allocating. */
    private fun readAscii(input:DataInputStream,min:Int,max:Int):String {
        val size=input.readUnsignedShort()
        require(size in min..max)
        val bytes=ByteArray(size).apply(input::readFully)
        return try {
            require(bytes.all{(it.toInt() and 0xff) in 0x21..0x7e})
            String(bytes,Charsets.US_ASCII)
        } finally { bytes.fill(0) }
    }
    private fun readPin(input:DataInputStream)=readAscii(input,64,64).also{require(pin.matches(it))}
    private fun readId(input:DataInputStream)=readAscii(input,36,36).also(::id)
    private fun readToken(input:DataInputStream)=readAscii(input,1,16)

    fun write(output:DataOutputStream,h:GroupArchiveHeader,rows:Sequence<GroupArchiveMessage>,
              calls:Sequence<GroupArchiveCall> = emptySequence()){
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
        previous="";count=0
        for(c in calls){
            call(c,h);val key=c.sessionId+":"+c.initiator
            require(++count<=MAX_CALLS && key>previous);previous=key
            output.writeByte(2);output.writeUTF(c.sessionId);output.writeUTF(c.initiator)
            output.writeBoolean(c.outgoing);output.writeUTF(c.kind);output.writeUTF(c.outcome)
            output.writeLong(c.startedAt);output.writeLong(c.durationMs)
        }
        output.writeByte(0)
    }
    /** Caller authenticates the complete envelope before calling and uses one DB transaction. */
    fun read(input:DataInputStream,begin:(GroupArchiveHeader)->Unit,consume:(GroupArchiveHeader,GroupArchiveMessage)->Unit,
             consumeCall:(GroupArchiveHeader,GroupArchiveCall)->Unit={_,_->}){
        require(input.readInt()==MAGIC)
        val version=input.readUnsignedByte();require(version in 1..VERSION)
        val h=GroupArchiveHeader(readPin(input),readId(input),readPin(input),input.readLong(),readString(input,320))
        header(h);begin(h)
        var previous="";var count=0;var callPhase=false
        while(true){
            when(input.readUnsignedByte()){
                0->{require(input.read()==-1);return}
                1->{
                    require(!callPhase && ++count<=MAX_MESSAGES)
                    val m=GroupArchiveMessage(readPin(input),readId(input),input.readLong(),input.readLong(),readString(input,16384))
                    message(m,h);val key=m.sender+":"+m.id
                    require(key>previous);previous=key;consume(h,m)
                }
                2->{
                    require(version>=2)
                    if(!callPhase){callPhase=true;previous="";count=0}
                    require(++count<=MAX_CALLS)
                    val session=readId(input);val initiator=readPin(input);val outgoing=input.readUnsignedByte()
                    require(outgoing in 0..1)
                    val c=GroupArchiveCall(session,initiator,outgoing==1,readToken(input),readToken(input),input.readLong(),input.readLong())
                    call(c,h);val key=c.sessionId+":"+c.initiator
                    require(key>previous);previous=key;consumeCall(h,c)
                }
                else->error("Invalid archive record")
            }
        }
    }
}
