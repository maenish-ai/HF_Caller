package com.hfcaller

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLSocket

internal object VideoCallMedia {
    fun hasCamera(context:Context)=context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    fun permitted(context:Context)=hasCamera(context) &&
        context.checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED &&
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED

    /** A frame may be decoded only after dimensions are checked, not merely its encoded length. */
    fun boundedImage(image:VideoImage):Boolean {
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(image.jpeg,0,image.jpeg.size,bounds)
        return bounds.outWidth in 1..640 && bounds.outHeight in 1..640 &&
            bounds.outWidth.toLong()*bounds.outHeight<=640L*480L
    }

    @SuppressLint("MissingPermission")
    fun run(context:Context,socket:SSLSocket,scope:CoroutineScope,allowed:()->Boolean,
            muted:()->Boolean,cameraEnabled:()->Boolean,disableCamera:()->Unit,
            local:(VideoImage?)->Unit,remote:(VideoImage?)->Unit,audioArrived:()->Unit) {
        require(permitted(context) && allowed())
        val rate=16_000;val encoding=AudioFormat.ENCODING_PCM_16BIT
        val inSize=AudioRecord.getMinBufferSize(rate,AudioFormat.CHANNEL_IN_MONO,encoding)
        val outSize=AudioTrack.getMinBufferSize(rate,AudioFormat.CHANNEL_OUT_MONO,encoding)
        require(inSize>0 && outSize>0)
        val recorder=AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION,rate,
            AudioFormat.CHANNEL_IN_MONO,encoding,inSize.coerceAtLeast(1280))
        try {
            require(recorder.state==AudioRecord.STATE_INITIALIZED)
            val speaker=AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(encoding)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(outSize.coerceAtLeast(1280)).build()
            try {
                require(speaker.state==AudioTrack.STATE_INITIALIZED)
                socket.soTimeout=12_000
                val input=DataInputStream(socket.inputStream)
                val output=DataOutputStream(socket.outputStream)
                recorder.startRecording();speaker.play()
                val latest=AtomicReference<VideoImage?>(null)
                val writer=scope.launch {
                    var camera:VideoCameraSource?=null
                    var previous=false
                    try {
                        val pcm=ByteArray(VideoCallProtocol.PCM_SIZE)
                        while(!socket.isClosed && allowed()) {
                            val wanted=cameraEnabled()
                            if(wanted!=previous) {
                                previous=wanted
                                if(wanted) {
                                    try {
                                        camera=VideoCameraSource.open(context,{image->
                                            if(allowed() && cameraEnabled()) {latest.set(image);local(image)}
                                        },{disableCamera()})
                                    } catch(_:Exception){disableCamera()}
                                } else {
                                    camera?.close();camera=null;latest.set(null);local(null)
                                    VideoCallProtocol.write(output,CallMediaPacket.CameraOff)
                                }
                            }
                            var offset=0
                            while(offset<pcm.size) {
                                val count=recorder.read(pcm,offset,pcm.size-offset)
                                if(count<=0)error("Audio capture stopped")
                                offset+=count
                            }
                            if(!allowed())break
                            PcmMutePolicy.apply(pcm,pcm.size,muted())
                            VideoCallProtocol.write(output,CallMediaPacket.Audio(pcm))
                            val image=latest.getAndSet(null)
                            if(image!=null && cameraEnabled() && allowed())VideoCallProtocol.write(output,CallMediaPacket.Video(image))
                            output.flush()
                        }
                    } catch(_:Exception) {
                    } finally {
                        camera?.close();latest.set(null);local(null);runCatching{socket.close()}
                    }
                }
                try {
                    while(!socket.isClosed && allowed()) {
                        when(val packet=VideoCallProtocol.read(input)) {
                            is CallMediaPacket.Audio -> {
                                audioArrived()
                                if(speaker.write(packet.pcm,0,packet.pcm.size)<0)break
                            }
                            is CallMediaPacket.Video -> {
                                require(boundedImage(packet.image))
                                remote(packet.image)
                            }
                            CallMediaPacket.CameraOff -> remote(null)
                        }
                    }
                } finally {
                    runCatching{socket.close()};runCatching{recorder.stop()}
                    runBlocking{writer.join()}
                    remote(null)
                }
            } finally{speaker.release()}
        } finally{recorder.release()}
    }
}
