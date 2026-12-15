package com.hfcaller

import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.UUID

/** Separate negotiated HFC1 operation. Legacy video/group/audio peers are unchanged. */
internal object ScreenShareProtocol {
    const val OPERATION=13
    const val READY=0x52
    const val VERSION=1
    const val ACCEPTED=1
    const val REJECTED=0
    const val MAX_JPEG=256*1024
    const val MAX_SIDE=960
    const val HEARTBEAT=0
    const val FRAME=1
    private const val ACK=0x41

    fun validId(id:String)=runCatching{UUID.fromString(id).toString()==id}.getOrDefault(false)
    fun writeOffer(output:DataOutputStream,id:String){require(validId(id));output.writeUTF(id);output.flush()}
    fun readOffer(input:DataInputStream)=input.readUTF().also{require(validId(it))}
    fun validJpeg(bytes:ByteArray)=bytes.size in 4..MAX_JPEG && bytes[0]==0xff.toByte() &&
        bytes[1]==0xd8.toByte() && bytes[bytes.lastIndex-1]==0xff.toByte() && bytes.last()==0xd9.toByte()
    fun validDimensions(width:Int,height:Int)=width in 1..MAX_SIDE && height in 1..MAX_SIDE
    fun writePacket(output:DataOutputStream,sequence:Long,jpeg:ByteArray?){
        require(sequence>0)
        if(jpeg!=null)require(validJpeg(jpeg))
        output.writeByte(if(jpeg==null)HEARTBEAT else FRAME);output.writeLong(sequence)
        output.writeInt(jpeg?.size?:0);if(jpeg!=null)output.write(jpeg);output.flush()
    }
    fun readPacket(input:DataInputStream,expected:Long):ByteArray? {
        require(expected>0)
        val type=input.readUnsignedByte();require(input.readLong()==expected)
        val size=input.readInt()
        return when(type){
            HEARTBEAT->{require(size==0);null}
            FRAME->{require(size in 4..MAX_JPEG);ByteArray(size).apply(input::readFully).also{require(validJpeg(it))}}
            else->error("Invalid screen packet")
        }
    }
    fun acknowledge(output:DataOutputStream,sequence:Long){require(sequence>0);output.writeByte(ACK);output.writeLong(sequence);output.flush()}
    fun requireAck(input:DataInputStream,sequence:Long){require(sequence>0 && input.readUnsignedByte()==ACK && input.readLong()==sequence)}
}

/** Process-local, short-lived, single-use binding of an OS consent result to its selected peer. */
internal class ScreenShareConsent {
    data class Request(val id:String,val pin:String,val issuedAt:Long)
    private var pending:Request?=null
    @Synchronized fun issue(pin:String,now:Long):Request {
        require(pin.matches(Regex("[0-9a-f]{64}")) && now>=0)
        return Request(UUID.randomUUID().toString(),pin,now).also{pending=it}
    }
    @Synchronized fun consume(id:String,pin:String,now:Long):Boolean {
        val request=pending?:return false
        if(request.id!=id)return false
        pending=null
        return request.pin==pin && now>=request.issuedAt && now-request.issuedAt<=120_000L
    }
    @Synchronized fun cancel(id:String){if(pending?.id==id)pending=null}
    @Synchronized fun clear(){pending=null}
}
