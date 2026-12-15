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
import java.util.concurrent.atomic.AtomicLong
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
        val video=AtomicReference<Pair<Long,VideoImage>?>(null)
        val adaptation=AdaptiveVideoPolicy()
        val cameraOff=AtomicBoolean(false)
        fun close(){outgoing.close();incoming.close();runCatching{socket.close()}}
    }
    private val links=ConcurrentHashMap<String,Link>()
    private val stopped=AtomicBoolean(false)
    private val stateLock=Any()
    val connected=MutableStateFlow<Set<String>>(emptySet())
    val remoteVideo=MutableStateFlow<Map<String,VideoImage>>(emptyMap())
    val localVideo=MutableStateFlow<VideoImage?>(null)
    val cameraEnabled=MutableStateFlow(false)
    val captureProfile=MutableStateFlow(VideoCaptureProfile.NORMAL)
    private fun currentProfile()=AdaptiveVideoPolicy.conservative(links.values.map{it.adaptation.profile})
    val cameraFacing=MutableStateFlow(VideoCameraSource.defaultFacing(context))
    private val cameraGeneration=AtomicLong(0)
    val running:Boolean get()=!stopped.get()
    fun hasLink(pin:String)=links.containsKey(pin)
    private fun permitted()=running && allowed() && VideoCallMedia.microphonePermitted(context)
    val hasLocalCamera:Boolean get()=VideoCallMedia.hasCamera(context)
    fun disableCamera()=synchronized(stateLock){disableCameraLocked()}
    private fun disableCameraLocked(){
        if(cameraEnabled.value){cameraEnabled.value=false;clearCameraFramesLocked()}
    }
    private fun disableGeneration(token:Long)=synchronized(stateLock){
        if(cameraGeneration.get()==token)disableCameraLocked()
    }
    fun enableCamera(requestedSession:String?):Boolean {
        val permittedNow=permitted() && VideoCallMedia.cameraPermitted(context)
        return synchronized(stateLock){
            val canEnable=CameraConsentPolicy.canEnable(requestedSession,offer.sessionId,permittedNow,
                running,permittedNow,offer.video && connected.value.isNotEmpty())
            if(canEnable && !cameraEnabled.value){clearCameraFramesLocked();cameraEnabled.value=true}
            canEnable
        }
    }
    fun switchCamera(){
        if(!offer.video || !permitted())return
        synchronized(stateLock){
            if(!running)return
            cameraFacing.update{if(it==CameraFacing.FRONT)CameraFacing.BACK else CameraFacing.FRONT}
            clearCameraFramesLocked()
        }
    }
    private fun clearCameraFramesLocked(){
        cameraGeneration.incrementAndGet()
        localVideo.value=null
        links.values.forEach{it.video.set(null);if(offer.video)it.cameraOff.set(true)}
    }

    /** Socket already negotiated the identical locally accepted descriptor and certificate pin. */
    fun link(pin:String,socket:SSLSocket,input:DataInputStream,output:DataOutputStream,confirm:()->Unit={}) {
        require(pin!=ownPin && pin in members && permitted())
        val link=Link(socket)
        synchronized(stateLock){
            require(running && links.putIfAbsent(pin,link)==null)
        }
        try {
            require(permitted())
            confirm()
            socket.soTimeout=12_000
            synchronized(stateLock){require(running && links[pin]===link);connected.update{it+pin}}
            val writer=scope.launch {
                try {
                    for(pcm in link.outgoing) {
                        if(!permitted())break
                        val started=SystemClock.elapsedRealtime()
                        VideoCallProtocol.write(output,CallMediaPacket.Audio(pcm))
                        if(link.cameraOff.getAndSet(false) && offer.video)VideoCallProtocol.write(output,CallMediaPacket.CameraOff)
                        val image=link.video.getAndSet(null)
                        var sentVideo=false
                        if(offer.video && cameraEnabled.value && VideoCallMedia.cameraPermitted(context) &&
                            image!=null && image.first==cameraGeneration.get() && permitted()){
                            VideoCallProtocol.write(output,CallMediaPacket.Video(image.second));sentVideo=true
                        }
                        output.flush()
                        val before=link.adaptation.profile
                        link.adaptation.observe((SystemClock.elapsedRealtime()-started).coerceAtLeast(0),sentVideo)
                        if(link.adaptation.profile!=before)captureProfile.value=currentProfile()
                    }
                }catch(_:Exception){}finally{link.close()}
            }
            try {
                while(permitted() && !socket.isClosed) {
                    val packet=VideoCallProtocol.read(input)
                    if(!permitted())break
                    when(packet) {
                        is CallMediaPacket.Audio -> link.incoming.trySend(packet.pcm)
                        is CallMediaPacket.Video -> {
                            require(offer.video && VideoCallMedia.boundedImage(packet.image))
                            synchronized(stateLock){
                                if(running && links[pin]===link)remoteVideo.update{it+(pin to packet.image)}
                            }
                        }
                        CallMediaPacket.CameraOff -> {
                            require(offer.video)
                            synchronized(stateLock){if(running && links[pin]===link)remoteVideo.update{it-pin}}
                        }
                    }
                }
            }finally{link.close();runBlocking{writer.join()}}
        }finally{
            link.close()
            synchronized(stateLock){
                if(links.remove(pin,link)){
                    connected.update{it-pin}
                    remoteVideo.update{it-pin}
                    if(connected.value.isEmpty())disableCameraLocked()
                    captureProfile.value=currentProfile()
                }
            }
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
            var previousCamera:CameraFacing?=null
            var previousGeneration=-1L
            var recording=true
            var disconnectedAt=0L
            while(permitted()) {
                val now=SystemClock.elapsedRealtime()
                if(connected.value.isEmpty()) {
                    if(disconnectedAt==0L)disconnectedAt=now
                    if(recording){rec.stop();recording=false}
                    // Require explicit camera re-enable after loss of all accepted links.
                    disableCamera()
                    if(camera!=null){camera?.close();camera=null;previousCamera=null;previousGeneration=-1L}
                    if(now-disconnectedAt>15_000L)break
                    delay(100);continue
                } else {
                    disconnectedAt=0L
                    if(!recording){require(permitted());rec.startRecording();recording=true}
                }
                val permission=VideoCallMedia.cameraPermitted(context)
                val change=synchronized(stateLock){
                    if(!permission)disableCameraLocked()
                    val want=if(running && connected.value.isNotEmpty() && offer.video && cameraEnabled.value && permission)cameraFacing.value else null
                    if(want!=previousCamera || previousGeneration!=cameraGeneration.get()){
                        clearCameraFramesLocked()
                        cameraGeneration.get() to want
                    }else null
                }
                if(change!=null){
                    val (token,want)=change
                    previousGeneration=token
                    camera?.close();camera=null;previousCamera=want
                    if(want!=null && permitted() && cameraEnabled.value && cameraGeneration.get()==token){
                        try{
                            val opened=VideoCameraSource.open(context,want,{currentProfile()},{image->
                                if(permitted() && VideoCallMedia.cameraPermitted(context))synchronized(stateLock){
                                    if(running && cameraGeneration.get()==token && connected.value.isNotEmpty() && cameraEnabled.value && cameraFacing.value==want){
                                        localVideo.value=image
                                        links.values.forEach{it.video.set(token to image)}
                                    }
                                }
                            },{disableGeneration(token)})
                            if(running && cameraGeneration.get()==token && cameraEnabled.value)camera=opened
                            else opened.close()
                        }catch(_:Exception){disableGeneration(token)}
                    }
                }
                val pcm=ByteArray(VideoCallProtocol.PCM_SIZE)
                fun live()=permitted() && connected.value.isNotEmpty()
                if(!CallMediaPolicy.complete(pcm.size,::live){offset,count->rec.read(pcm,offset,count)}){
                    if(permitted() && connected.value.isEmpty())continue
                    break
                }
                PcmMutePolicy.apply(pcm,pcm.size,muted())
                // Bounded queues drop stale audio rather than blocking microphone on a slow link.
                links.values.forEach{it.outgoing.trySend(pcm)}
                val remote=links.values.mapNotNull{it.incoming.tryReceive().getOrNull()}
                val mixed=GroupPcmMixer.mix(remote)
                if(!CallMediaPolicy.complete(mixed.size,::live){offset,count->play.write(mixed,offset,count)}){
                    if(permitted() && connected.value.isEmpty())continue
                    break
                }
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
            val closing=synchronized(stateLock){
                cameraEnabled.value=false;clearCameraFramesLocked()
                val snapshot=links.values.toList()
                links.clear()
                connected.value=emptySet();remoteVideo.value=emptyMap();localVideo.value=null;captureProfile.value=VideoCaptureProfile.NORMAL
                snapshot
            }
            closing.forEach{it.close()}
        }
    }
}
