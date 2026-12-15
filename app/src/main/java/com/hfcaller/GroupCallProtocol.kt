package com.hfcaller

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.util.UUID

/** A descriptor is authenticated on each pinned TLS connection, not a bearer invitation. */
internal data class GroupCallOffer(val groupId:String,val sessionId:String,val revision:Long,
    val rosterHash:String,val initiator:String,val video:Boolean) {
    fun matches(roster:VerifiedGroupRoster):Boolean {
        val r=roster.roster
        return r.groupId==groupId && r.revision==revision && initiator in r.memberPins &&
            r.memberPins.size in 2..GroupCallProtocol.MAX_PARTICIPANTS &&
            rosterHash==GroupCallProtocol.hex(roster.rosterDigest())
    }
}
internal object GroupCallProtocol {
    const val INVITE=8
    const val LINK=9
    const val READY=0x47
    const val VERSION=1
    const val MAX_PARTICIPANTS=4
    private const val MAX_OFFER=512
    private val pin=Regex("[0-9a-f]{64}")
    fun hex(bytes:ByteArray)=bytes.joinToString(""){"%02x".format(it.toInt() and 255)}
    fun create(roster:VerifiedGroupRoster,initiator:String,video:Boolean):GroupCallOffer {
        val r=roster.roster
        return GroupCallOffer(r.groupId,UUID.randomUUID().toString(),r.revision,
            hex(roster.rosterDigest()),initiator,video).also { require(it.matches(roster));encode(it) }
    }
    private fun encode(o:GroupCallOffer):ByteArray {
        require(UUID.fromString(o.groupId).toString()==o.groupId &&
            UUID.fromString(o.sessionId).toString()==o.sessionId)
        require(o.revision>0 && pin.matches(o.rosterHash) && pin.matches(o.initiator))
        return ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use {
                it.writeUTF(o.groupId);it.writeUTF(o.sessionId);it.writeLong(o.revision)
                it.writeUTF(o.rosterHash);it.writeUTF(o.initiator);it.writeBoolean(o.video)
            }
        }.toByteArray().also{require(it.size<=MAX_OFFER)}
    }
    fun write(output:DataOutputStream,offer:GroupCallOffer) {
        val bytes=encode(offer)
        output.writeInt(bytes.size);output.write(bytes);output.flush()
    }
    fun read(input:DataInputStream):GroupCallOffer {
        val size=input.readInt();require(size in 1..MAX_OFFER)
        val bytes=ByteArray(size).apply(input::readFully)
        return DataInputStream(ByteArrayInputStream(bytes)).use {
            val o=GroupCallOffer(it.readUTF(),it.readUTF(),it.readLong(),it.readUTF(),it.readUTF(),it.readBoolean())
            require(it.read()==-1 && MessageDigest.isEqual(bytes,encode(o)))
            o
        }
    }
    fun opensLink(local:String,remote:String)=local<remote
}
internal object GroupPcmMixer {
    fun mix(frames:List<ByteArray>):ByteArray {
        require(frames.size<GroupCallProtocol.MAX_PARTICIPANTS)
        require(frames.all{it.size==VideoCallProtocol.PCM_SIZE})
        val result=ByteArray(VideoCallProtocol.PCM_SIZE)
        if(frames.isEmpty())return result
        for(i in result.indices step 2) {
            var sum=0
            for(frame in frames)sum+=((frame[i].toInt() and 255) or (frame[i+1].toInt() shl 8)).toShort().toInt()
            val sample=(sum/frames.size).coerceIn(-32768,32767)
            result[i]=sample.toByte();result[i+1]=(sample shr 8).toByte()
        }
        return result
    }
}
