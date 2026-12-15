package com.hfcaller

import org.junit.Assert.*
import org.junit.Test
import java.io.*

class VideoCallProtocolTest {
    private fun roundTrip(packet:CallMediaPacket):CallMediaPacket {
        val bytes=ByteArrayOutputStream()
        VideoCallProtocol.write(DataOutputStream(bytes),packet)
        return VideoCallProtocol.read(DataInputStream(ByteArrayInputStream(bytes.toByteArray())))
    }
    @Test fun boundedAudioAndVideoFraming(){
        val pcm=ByteArray(VideoCallProtocol.PCM_SIZE){it.toByte()}
        assertArrayEquals(pcm,(roundTrip(CallMediaPacket.Audio(pcm)) as CallMediaPacket.Audio).pcm)
        val jpeg=byteArrayOf(0xff.toByte(),0xd8.toByte(),0xff.toByte(),0xd9.toByte())
        val video=(roundTrip(CallMediaPacket.Video(VideoImage(jpeg,90))) as CallMediaPacket.Video).image
        assertEquals(90,video.rotation);assertArrayEquals(jpeg,video.jpeg)
        assertEquals(CallMediaPacket.CameraOff,roundTrip(CallMediaPacket.CameraOff))
    }
    @Test fun rejectsOversizeAndUnknownFramesBeforeAllocation(){
        for((type,size) in listOf(1 to 641,2 to VideoCallProtocol.MAX_JPEG+2,3 to 1,99 to 0,2 to -1)){
            val bytes=ByteArrayOutputStream()
            DataOutputStream(bytes).use{it.writeByte(type);it.writeInt(size)}
            assertTrue(runCatching{VideoCallProtocol.read(DataInputStream(ByteArrayInputStream(bytes.toByteArray())))}.isFailure)
        }
    }
}
