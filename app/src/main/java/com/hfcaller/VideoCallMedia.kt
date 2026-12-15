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
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLSocket

internal object VideoCallMedia {
    fun hasCamera(context:Context)=context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    fun cameraPermitted(context:Context)=hasCamera(context) && context.checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED
    fun microphonePermitted(context:Context)=context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED
    fun permitted(context:Context)=cameraPermitted(context) && microphonePermitted(context)

    /** A frame may be decoded only after dimensions are checked, not merely its encoded length. */
    fun boundedImage(image:VideoImage):Boolean {
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(image.jpeg,0,image.jpeg.size,bounds)
        return bounds.outWidth in 1..640 && bounds.outHeight in 1..640 &&
            bounds.outWidth.toLong()*bounds.outHeight<=640L*480L
    }

    @SuppressLint("MissingPermission")
    fun run(context:Context,socket:SSLSocket,scope:CoroutineScope,allowed:()->Boolean,
            muted:()->Boolean,cameraEnabled:()->Boolean,cameraFacing:()->CameraFacing,cameraRevision:()->Long,disableCamera:()->Unit,
            local:(VideoImage?)->Unit,remote:(VideoImage?)->Unit,audioArrived:()->Unit,profileChanged:(VideoCaptureProfile)->Unit) {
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
                val adaptation=AdaptiveVideoPolicy()
                profileChanged(adaptation.profile)
                val generation=AtomicLong(0)
                fun live()=allowed() && microphonePermitted(context) && !socket.isClosed
                val writer=scope.launch {
                    var camera:VideoCameraSource?=null
                    var previous:CameraFacing?=null
                    var previousRevision=-1L
                    try {
                        val pcm=ByteArray(VideoCallProtocol.PCM_SIZE)
                        while(live()) {
                            if(cameraEnabled() && !cameraPermitted(context))disableCamera()
                            val wanted=if(cameraEnabled() && cameraPermitted(context))cameraFacing()else null
                            val revision=cameraRevision()
                            if(wanted!=previous || previousRevision!=revision) {
                                val token=generation.incrementAndGet()
                                previousRevision=revision
                                camera?.close();camera=null;latest.set(null);local(null)
                                if(previous!=null)VideoCallProtocol.write(output,CallMediaPacket.CameraOff)
                                previous=wanted
                                if(wanted!=null) {
                                    try {
                                        camera=VideoCameraSource.open(context,wanted,{adaptation.profile},{image->
                                            if(generation.get()==token && cameraRevision()==revision && live() && cameraPermitted(context) && cameraEnabled() && cameraFacing()==wanted) {latest.set(image);local(image)}
                                        },{if(generation.get()==token && cameraRevision()==revision)disableCamera()})
                                    } catch(_:Exception){disableCamera()}
                                }
                            }
                            if(!CallMediaPolicy.complete(pcm.size,::live){offset,count->recorder.read(pcm,offset,count)})break
                            PcmMutePolicy.apply(pcm,pcm.size,muted())
                            val started=SystemClock.elapsedRealtime()
                            VideoCallProtocol.write(output,CallMediaPacket.Audio(pcm))
                            val image=latest.getAndSet(null)
                            var sentVideo=false
                            if(image!=null && cameraEnabled() && cameraPermitted(context) && cameraFacing()==previous && cameraRevision()==previousRevision && live()){
                                VideoCallProtocol.write(output,CallMediaPacket.Video(image));sentVideo=true
                            }
                            output.flush()
                            val before=adaptation.profile
                            adaptation.observe((SystemClock.elapsedRealtime()-started).coerceAtLeast(0),sentVideo)
                            if(adaptation.profile!=before)profileChanged(adaptation.profile)
                        }
                    } catch(_:Exception) {
                    } finally {
                        generation.incrementAndGet();camera?.close();latest.set(null);local(null);runCatching{socket.close()}
                    }
                }
                try {
                    while(live()) {
                        val packet=VideoCallProtocol.read(input)
                        if(!live())break
                        when(packet) {
                            is CallMediaPacket.Audio -> {
                                audioArrived()
                                if(!CallMediaPolicy.complete(packet.pcm.size,::live){offset,count->speaker.write(packet.pcm,offset,count)})break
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
