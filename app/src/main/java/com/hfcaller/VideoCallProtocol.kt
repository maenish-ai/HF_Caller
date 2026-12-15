package com.hfcaller

import java.io.DataInputStream
import java.io.DataOutputStream

internal data class VideoImage(val jpeg:ByteArray,val rotation:Int)
internal sealed interface CallMediaPacket {
    data class Audio(val pcm:ByteArray):CallMediaPacket
    data class Video(val image:VideoImage):CallMediaPacket
    data object CameraOff:CallMediaPacket
}

/** Framing only. Media authenticity/confidentiality comes from the existing pinned mutual TLS. */
internal object VideoCallProtocol {
    const val OPERATION=7
    const val READY=0x56
    const val VERSION=1
    const val PCM_SIZE=640 // 20 ms at 16 kHz, mono, signed 16-bit PCM
    const val MAX_JPEG=128*1024
    private const val AUDIO=1
    private const val VIDEO=2
    private const val OFF=3

    private fun validate(image:VideoImage) {
        require(image.rotation in listOf(0,90,180,270))
        val b=image.jpeg
        require(b.size in 4..MAX_JPEG)
        require(b[0]==0xff.toByte() && b[1]==0xd8.toByte() &&
            b[b.lastIndex-1]==0xff.toByte() && b.last()==0xd9.toByte())
    }

    fun write(output:DataOutputStream,packet:CallMediaPacket) {
        when(packet) {
            is CallMediaPacket.Audio -> {
                require(packet.pcm.size==PCM_SIZE)
                output.writeByte(AUDIO);output.writeInt(PCM_SIZE);output.write(packet.pcm)
            }
            is CallMediaPacket.Video -> {
                validate(packet.image)
                output.writeByte(VIDEO);output.writeInt(packet.image.jpeg.size+1)
                output.writeByte(packet.image.rotation/90);output.write(packet.image.jpeg)
            }
            CallMediaPacket.CameraOff -> {output.writeByte(OFF);output.writeInt(0)}
        }
    }

    fun read(input:DataInputStream):CallMediaPacket {
        val type=input.readUnsignedByte()
        val size=input.readInt()
        return when(type) {
            AUDIO -> {
                require(size==PCM_SIZE)
                CallMediaPacket.Audio(ByteArray(size).apply(input::readFully))
            }
            VIDEO -> {
                require(size in 5..MAX_JPEG+1)
                val rotation=input.readUnsignedByte()*90
                val image=VideoImage(ByteArray(size-1).apply(input::readFully),rotation)
                validate(image)
                CallMediaPacket.Video(image)
            }
            OFF -> {require(size==0);CallMediaPacket.CameraOff}
            else -> error("Unknown media frame")
        }
    }
}
