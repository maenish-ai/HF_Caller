package com.hfcaller

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLSocket

/** One microphone and one local mixer; only locally captured media goes out each direct link. */
internal class GroupConference(
    val offer:GroupCallOffer,val title:String,val members:Set<String>,private val ownPin:String,
    private val context:Context,private val scope:CoroutineScope,private val allowed:()->Boolean,
    private val muted:()->Boolean
):Closeable {
    private class Link(val socket:SSLSocket) {
        val outgoing=Channel<ByteArray>(3,BufferOverflow.DROP_OLDEST)
        val incoming=Channel<ByteArray>(3,BufferOverflow.DROP_OLDEST)
        val video=AtomicReference<VideoImage?>(null)
        val cameraOff=AtomicBoolean(false)
        fun close(){outgoing.close();incoming.close();runCatching{socket.close()}}
    }
    private val links=ConcurrentHashMap<String,Link>()
    private val stopped=AtomicBoolean(false)
    val connected=MutableStateFlow<Set<String>>(emptySet())
    val remoteVideo=MutableStateFlow<Map<String,VideoImage>>(emptyMap())
    val localVideo=MutableStateFlow<VideoImage?>(null)
    val cameraEnabled=MutableStateFlow(offer.video)
    val running:Boolean get()=!stopped.get()
    fun hasLink(pin:String)=links.containsKey(pin)
    private fun permitted()=running && allowed()
    fun toggleCamera(){if(offer.video && permitted())cameraEnabled.update{!it}}

    /** Socket already negotiated the identical locally accepted descriptor and certificate pin. */
    fun link(pin:String,socket:SSLSocket,input:DataInputStream,output:DataOutputStream,confirm:()->Unit={}) {
        require(pin!=ownPin && pin in members && permitted())
        val link=Link(socket)
        require(links.putIfAbsent(pin,link)==null)
        try {
            require(permitted())
            confirm()
            socket.soTimeout=12_000
            connected.update{it+pin}
            val writer=scope.launch {
                try {
                    for(pcm in link.outgoing) {
                        if(!permitted())break
                        VideoCallProtocol.write(output,CallMediaPacket.Audio(pcm))
                        if(link.cameraOff.getAndSet(false))VideoCallProtocol.write(output,CallMediaPacket.CameraOff)
                        val image=link.video.getAndSet(null)
                        if(offer.video && cameraEnabled.value && image!=null && permitted())
                            VideoCallProtocol.write(output,CallMediaPacket.Video(image))
                        output.flush()
                    }
                }catch(_:Exception){}finally{link.close()}
            }
            try {
                while(permitted() && !socket.isClosed) {
                    when(val packet=VideoCallProtocol.read(input)) {
                        is CallMediaPacket.Audio -> link.incoming.trySend(packet.pcm)
                        is CallMediaPacket.Video -> {
                            require(offer.video && VideoCallMedia.boundedImage(packet.image))
                            remoteVideo.update{it+(pin to packet.image)}
                        }
                        CallMediaPacket.CameraOff -> {require(offer.video);remoteVideo.update{it-pin}}
                    }
                }
            }finally{link.close();runBlocking{writer.join()}}
        }finally{
            link.close()
            connected.update{it-pin}
            remoteVideo.update{it-pin}
            links.remove(pin,link)
        }
    }

    /** Wait for an accepted peer before opening microphone or camera. Stop after loss of every peer. */
    @SuppressLint("MissingPermission")
    suspend fun runMedia(onStarted:()->Unit) {
        var camera:VideoCameraSource?=null
        var recorder:AudioRecord?=null
        var speaker:AudioTrack?=null
        try {
            val deadline=SystemClock.elapsedRealtime()+35_000L
            while(permitted() && connected.value.isEmpty() && SystemClock.elapsedRealtime()<deadline)delay(100)
            if(!permitted() || connected.value.isEmpty())return
            require(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)
            require(!offer.video || VideoCallMedia.permitted(context))
            val rate=16_000;val encoding=AudioFormat.ENCODING_PCM_16BIT
            val inSize=AudioRecord.getMinBufferSize(rate,AudioFormat.CHANNEL_IN_MONO,encoding)
            val outSize=AudioTrack.getMinBufferSize(rate,AudioFormat.CHANNEL_OUT_MONO,encoding)
            require(inSize>0 && outSize>0)
            val rec=AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION,rate,
                AudioFormat.CHANNEL_IN_MONO,encoding,inSize.coerceAtLeast(1280))
            recorder=rec
            require(rec.state==AudioRecord.STATE_INITIALIZED)
            val play=AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(encoding)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(outSize.coerceAtLeast(1280)).build()
            speaker=play
            require(play.state==AudioTrack.STATE_INITIALIZED)
            require(permitted());onStarted()
            rec.startRecording();play.play()
            var previousCamera=false
            var disconnectedAt=0L
            while(permitted()) {
                val now=SystemClock.elapsedRealtime()
                if(connected.value.isEmpty()) {
                    if(disconnectedAt==0L)disconnectedAt=now
                    if(now-disconnectedAt>15_000L)break
                } else disconnectedAt=0L
                val want=offer.video && cameraEnabled.value && connected.value.isNotEmpty()
                if(want!=previousCamera) {
                    previousCamera=want
                    if(want) {
                        try {
                            camera=VideoCameraSource.open(context,{image->
                                if(permitted() && cameraEnabled.value) {
                                    localVideo.value=image
                                    links.values.forEach{it.video.set(image)}
                                }
                            },{cameraEnabled.value=false})
                        } catch(_:Exception){cameraEnabled.value=false}
                    } else {
                        camera?.close();camera=null;localVideo.value=null
                        links.values.forEach{it.video.set(null);it.cameraOff.set(true)}
                    }
                }
                val pcm=ByteArray(VideoCallProtocol.PCM_SIZE)
                var offset=0
                while(offset<pcm.size && permitted()){
                    val count=rec.read(pcm,offset,pcm.size-offset)
                    require(count>0);offset+=count
                }
                if(!permitted())break
                PcmMutePolicy.apply(pcm,pcm.size,muted())
                // Bounded queues drop stale audio rather than blocking microphone on a slow link.
                links.values.forEach{it.outgoing.trySend(pcm)}
                val remote=links.values.mapNotNull{it.incoming.tryReceive().getOrNull()}
                val mixed=GroupPcmMixer.mix(remote)
                if(play.write(mixed,0,mixed.size)<0)break
            }
        }finally{
            close()
            runCatching{camera?.close()};localVideo.value=null
            runCatching{recorder?.stop()};runCatching{recorder?.release()}
            runCatching{speaker?.stop()};runCatching{speaker?.release()}
        }
    }
    override fun close(){
        if(stopped.compareAndSet(false,true)){
            cameraEnabled.value=false
            links.values.forEach{it.close()}
            connected.value=emptySet();remoteVideo.value=emptyMap();localVideo.value=null
        }
    }
}
