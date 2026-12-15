package com.hfcaller

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.Intent
import android.net.Uri
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable

/** Only an explicit activity-result grant can start this nonexported service. No sticky restart. */
class ScreenShareService:Service() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val connection get()=(application as HfCallerApplication).connection
    @Volatile private var runningId:String?=null
    private val keyguard get()=getSystemService(KeyguardManager::class.java)
    private val power get()=getSystemService(PowerManager::class.java)
    private var registered=false
    private val screenOff=object:BroadcastReceiver(){
        override fun onReceive(context:Context?,intent:Intent?){
            if(intent?.action==Intent.ACTION_SCREEN_OFF)runningId?.let(::stopSession)
        }
    }

    override fun onCreate(){
        super.onCreate()
        registered=runCatching{
            ContextCompat.registerReceiver(this,screenOff,IntentFilter(Intent.ACTION_SCREEN_OFF),ContextCompat.RECEIVER_NOT_EXPORTED)
        }.isSuccess
    }

    private fun stopSession(id:String){
        if(runningId!=id)return
        // Revoke the service grant before closing resources; no asynchronous restart window.
        runningId=null
        connection.screenShare.stopOutgoing(id)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        val id=intent?.getStringExtra(EXTRA_ID)
        if(intent?.action==STOP){
            if(id!=null)stopSession(id)
            return START_NOT_STICKY
        }
        if(runningId!=null){
            if(id!=null)connection.screenShare.cancelConsent(id)
            return START_NOT_STICKY
        }
        val pin=intent?.getStringExtra(EXTRA_PIN)
        @Suppress("DEPRECATION")
        val data=if(Build.VERSION.SDK_INT>=33)intent?.getParcelableExtra(EXTRA_DATA,Intent::class.java)
            else intent?.getParcelableExtra<Intent>(EXTRA_DATA)
        if(id==null || !ScreenShareProtocol.validId(id) || pin==null || !pin.matches(Regex("[0-9a-f]{64}")) || data==null){
            stopSelf();return START_NOT_STICKY
        }
        val manager=requireNotNull(getSystemService(NotificationManager::class.java))
        manager.createNotificationChannel(NotificationChannel(CHANNEL,getString(R.string.screen_share),NotificationManager.IMPORTANCE_LOW))
        if(!NotificationManagerCompat.from(this).areNotificationsEnabled() ||
            (manager.getNotificationChannel(CHANNEL)?.importance?:NotificationManager.IMPORTANCE_NONE)==NotificationManager.IMPORTANCE_NONE){
            connection.screenShare.cancelConsent(id)
            connection.status.value=getString(R.string.screen_notification_required)
            stopSelf();return START_NOT_STICKY
        }
        runningId=id
        try{
            ServiceCompat.startForeground(this,NOTIFICATION_ID,notification(id,false),
                if(Build.VERSION.SDK_INT>=29)ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0)
        }catch(_:Exception){
            runningId=null;connection.screenShare.cancelConsent(id)
            connection.status.value=getString(R.string.screen_service_error)
            stopSelf();return START_NOT_STICKY
        }
        scope.launch{
            try{
                connection.runOutgoingScreenShare(pin,id,{
                    runningId==id && power?.isInteractive==true && keyguard?.isDeviceLocked==false &&
                        NotificationManagerCompat.from(this@ScreenShareService).areNotificationsEnabled() &&
                        (manager.getNotificationChannel(CHANNEL)?.importance?:NotificationManager.IMPORTANCE_NONE)!=NotificationManager.IMPORTANCE_NONE
                }){allowed->
                    ScreenCaptureSource.open(this@ScreenShareService,data,allowed).also{
                        runCatching{manager.notify(NOTIFICATION_ID,notification(id,true))}
                    }
                }
            }catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
            catch(_:Exception){connection.status.value=getString(R.string.screen_ended)}
            finally{
                withContext(NonCancellable+Dispatchers.Main){
                    if(runningId==id){
                        stopSession(id)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun notification(id:String,active:Boolean):Notification{
        val open=PendingIntent.getActivity(this,601,Intent(this,MainActivity::class.java).apply{
            flags=Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        },PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop=PendingIntent.getService(this,602,Intent(this,ScreenShareService::class.java).apply{
            action=STOP;data=Uri.parse("hfcaller://screen-share/stop/$id");putExtra(EXTRA_ID,id)
        },PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle(getString(R.string.screen_notification_title))
            .setContentText(if(active)getString(R.string.screen_notification_active) else getString(R.string.screen_notification_waiting))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(open).addAction(android.R.drawable.ic_menu_close_clear_cancel,getString(R.string.ui_stop),stop).build()
    }

    override fun onDestroy(){
        val id=runningId;runningId=null
        if(id!=null)connection.screenShare.stopOutgoing(id)
        if(registered){runCatching{unregisterReceiver(screenOff)};registered=false}
        scope.cancel()
        super.onDestroy()
    }
    override fun onBind(intent:Intent?):IBinder?=null
    companion object{
        private const val CHANNEL="hfcaller_screen_share"
        private const val NOTIFICATION_ID=41698
        private const val EXTRA_ID="share_id"
        private const val EXTRA_PIN="share_pin"
        private const val EXTRA_DATA="projection_result"
        private const val STOP="com.hfcaller.STOP_SCREEN_SHARE"
        internal fun intent(context:Context,request:ScreenShareConsent.Request,data:Intent)=
            Intent(context,ScreenShareService::class.java).putExtra(EXTRA_ID,request.id)
                .putExtra(EXTRA_PIN,request.pin).putExtra(EXTRA_DATA,data)
    }
}
