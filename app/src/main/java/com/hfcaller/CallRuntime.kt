package com.hfcaller

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import java.util.UUID

internal enum class CallKind { AUDIO, VIDEO }
internal enum class CallOutcome { ANSWERED, MISSED, NOT_ACCEPTED, FAILED, BUSY }
internal data class CallRecord(val id:String,val peerPin:String,val outgoing:Boolean,val kind:CallKind,
                               val outcome:CallOutcome,val startedAt:Long,val durationMs:Long)

/** Duration uses a monotonic clock; wall clock is only a display timestamp. */
internal class CallAttempt(private val peer:String,private val outgoing:Boolean,private val kind:CallKind) {
    private val id=UUID.randomUUID().toString()
    private val start=System.currentTimeMillis()
    private var acceptedAt:Long?=null
    var outcome=CallOutcome.FAILED
    fun answered(){if(acceptedAt==null)acceptedAt=SystemClock.elapsedRealtime();outcome=CallOutcome.ANSWERED}
    fun record()=CallRecord(id,peer,outgoing,kind,outcome,start,
        acceptedAt?.let{(SystemClock.elapsedRealtime()-it).coerceAtLeast(0L)}?:0L)
}

/** Avoid querying SQLite on every 20 ms media frame while still rechecking a revoked local pairing. */
internal class MediaAuthorization(private val check:()->Boolean) {
    private var checkedAt=Long.MIN_VALUE
    private var allowed=false
    @Synchronized fun permitted():Boolean {
        val now=SystemClock.elapsedRealtime()
        if(checkedAt==Long.MIN_VALUE || now-checkedAt>=500L) {
            allowed=runCatching(check).getOrDefault(false)
            checkedAt=now
        }
        return allowed
    }
}
internal enum class CallQuality { UNKNOWN, STEADY, DELAYED }

/** Observes receive gaps, not RTT, bandwidth or a guarantee of call quality. */
internal class CallGapMonitor(private val publish:(CallQuality)->Unit) {
    private var last=0L
    private var steady=0
    fun audioArrived() {
        val now=SystemClock.elapsedRealtime()
        if(last!=0L) {
            if(now-last>500L) {steady=0;publish(CallQuality.DELAYED)}
            else {steady=(steady+1).coerceAtMost(20);if(steady==20)publish(CallQuality.STEADY)}
        }
        last=now
    }
}

internal enum class AudioRouteChoice { DEFAULT, SPEAKER, BLUETOOTH }

/** System audio routing only while an accepted call owns the route. */
internal class CallAudioRoute(context:Context) {
    private val manager=requireNotNull(context.getSystemService(AudioManager::class.java))
    private var oldMode:Int?=null
    private var oldSpeaker=false
    private var oldDevice:AudioDeviceInfo?=null

    @Suppress("DEPRECATION")
    @Synchronized fun begin() {
        if(oldMode!=null)return
        oldMode=manager.mode
        oldSpeaker=manager.isSpeakerphoneOn
        if(Build.VERSION.SDK_INT>=31)oldDevice=manager.communicationDevice
        try {manager.mode=AudioManager.MODE_IN_COMMUNICATION}
        catch(failure:Exception){end();throw failure}
    }

    @Suppress("DEPRECATION")
    @Synchronized fun choose(choice:AudioRouteChoice):Boolean {
        if(oldMode==null)return false
        return try {
            if(Build.VERSION.SDK_INT>=31) {
                if(choice==AudioRouteChoice.DEFAULT) {
                    manager.clearCommunicationDevice();true
                } else {
                    val types=if(choice==AudioRouteChoice.SPEAKER) setOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
                    else setOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO,AudioDeviceInfo.TYPE_BLE_HEADSET,AudioDeviceInfo.TYPE_BLE_SPEAKER)
                    val target=manager.availableCommunicationDevices.firstOrNull{it.type in types}
                    target!=null && manager.setCommunicationDevice(target)
                }
            } else {
                if(choice==AudioRouteChoice.BLUETOOTH)false
                else {manager.isSpeakerphoneOn=choice==AudioRouteChoice.SPEAKER;true}
            }
        } catch(_:Exception){false}
    }

    @Suppress("DEPRECATION")
    @Synchronized fun end() {
        val mode=oldMode?:return
        oldMode=null
        if(Build.VERSION.SDK_INT>=31) {
            runCatching {
                manager.clearCommunicationDevice()
                oldDevice?.let{manager.setCommunicationDevice(it)}
            }
        } else runCatching{manager.isSpeakerphoneOn=oldSpeaker}
        oldDevice=null
        runCatching{manager.mode=mode}
    }
}
