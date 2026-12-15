package com.hfcaller

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.util.UUID

internal data class SharedExpiryRequest(val id:String,val kind:Int,val days:Int,val originalHash:String)

/** Optional HFC1 operation: no content, no fallback to unnegotiated deletion. */
internal object SharedExpiryWire {
    const val OPERATION=14
    private const val READY=0x45
    private const val VERSION=1
    private const val MAX_FRAME=512
    private val pinPattern=Regex("[0-9a-f]{64}")

    fun hash(bytes:ByteArray):String=MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString(""){"%02x".format(it.toInt() and 255)}

    fun encode(request:SharedExpiryRequest,sender:String,recipient:String):ByteArray {
        require(pinPattern.matches(sender)&&pinPattern.matches(recipient)&&sender!=recipient)
        require(UUID.fromString(request.id).toString()==request.id && request.kind in 1..3 &&
            request.days in SharedExpiryPolicy.durations && pinPattern.matches(request.originalHash))
        return ByteArrayOutputStream().also{out->DataOutputStream(out).use{
            it.writeByte(VERSION);it.writeUTF(sender);it.writeUTF(recipient)
            it.writeUTF(request.id);it.writeByte(request.kind);it.writeByte(request.days)
            it.writeUTF(request.originalHash)
        }}.toByteArray().also{require(it.size<=MAX_FRAME)}
    }

    fun decode(frame:ByteArray,sender:String,recipient:String):SharedExpiryRequest {
        require(frame.size in 1..MAX_FRAME)
        return DataInputStream(ByteArrayInputStream(frame)).use{
            require(it.readUnsignedByte()==VERSION && it.readUTF()==sender && it.readUTF()==recipient)
            val request=SharedExpiryRequest(it.readUTF(),it.readUnsignedByte(),it.readUnsignedByte(),it.readUTF())
            require(it.read()==-1 && encode(request,sender,recipient).contentEquals(frame))
            request
        }
    }

    fun request(input:DataInputStream,output:DataOutputStream,frame:ByteArray,allowed:()->Boolean):Boolean {
        require(input.readUnsignedByte()==READY && input.readUnsignedByte()==VERSION)
        require(frame.size in 1..MAX_FRAME && allowed())
        output.writeInt(frame.size);output.write(frame);output.flush()
        val result=input.readUnsignedByte()
        require(result in 0..1)
        val receipt=ExactTransferInput.read(input,32,32)
        require(MessageDigest.isEqual(receipt,MessageDigest.getInstance("SHA-256").digest(frame)))
        return result==1
    }

    fun receive(input:DataInputStream,output:DataOutputStream,commit:(ByteArray)->Boolean) {
        output.writeByte(READY);output.writeByte(VERSION);output.flush()
        val size=input.readInt()
        val frame=ExactTransferInput.read(input,size,MAX_FRAME)
        val accepted=commit(frame)
        output.writeByte(if(accepted)1 else 0)
        output.write(MessageDigest.getInstance("SHA-256").digest(frame));output.flush()
    }
}
