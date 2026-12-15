package com.hfcaller

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException

/**
 * Keeps the direct listener alive while enabled and notifies the user about incoming calls.
 * Audio and chat data continue to travel directly between the two phones.
 */
class ConnectionForegroundService : Service() {
    private lateinit var connection: DirectConnection
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var observing = false
    private var observingMessages = false
    private var retrying = false

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        connection = (application as HfCallerApplication).connection
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val privacy=getSharedPreferences("hfcaller_privacy",MODE_PRIVATE)
        if (intent?.action == ACTION_STOP)privacy.edit().putBoolean("receive_background",false).apply()
        if (intent?.action == ACTION_STOP || !privacy.getBoolean("receive_background",true) || !connection.isAccountTrafficAllowed()) {
            if(!MainActivity.isForeground)connection.foreground=false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        connection.foreground = true
        promote(activeCall = false, incoming = false)
        if (!observing) {
            observing = true
            scope.launch {
                combine(connection.incoming, connection.callActive) { incoming, callActive ->
                    callActive to (incoming != null)
                }.collect { state ->
                    val activeCall = state.first
                    val incoming = state.second
                    if (activeCall) acquireWakeLock() else releaseWakeLock()
                    if (incoming) showIncomingCallNotification(connection.incoming.value?.peer)
                    else NotificationManagerCompat.from(this@ConnectionForegroundService).cancel(CALL_NOTIFICATION_ID)
                    promote(activeCall, incoming)
                }
            }
        }
        if (!observingMessages) {
            observingMessages = true
            scope.launch {
                connection.receivedMessages.collect { peer ->
                    if (!MainActivity.isForeground) {
                        val muted = try {
                            withContext(Dispatchers.IO) {
                                (application as HfCallerApplication).store.let { !it.canCommunicate(peer.pin) || it.isMessageMuted(peer.pin) }
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // Fail closed for notifications if local preference cannot be read.
                            true
                        }
                        if (!muted && !MainActivity.isForeground) showMessageNotification(peer)
                    }
                }
            }
        }
        if (!retrying) {
            retrying = true
            scope.launch {
                while (isActive) {
                    if(!connection.isAccountTrafficAllowed() || !privacy.getBoolean("receive_background",true)) {
                        if(!MainActivity.isForeground)connection.foreground=false
                        stopSelf();break
                    }
                    if (!MainActivity.isForeground) connection.retryPending()
                    delay(15_000)
                }
            }
        }
        return START_STICKY
    }

    private fun promote(activeCall: Boolean, incoming: Boolean) {
        val openApp = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this, 1, openApp, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentTitle("HF_Caller")
            .setContentText(
                if (activeCall) getString(R.string.notification_active_call)
                else getString(R.string.notification_receiving)
            )
            .setContentIntent(openPending)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)

        if (!activeCall && !incoming) {
            val stopIntent = Intent(this, ConnectionForegroundService::class.java).setAction(ACTION_STOP)
            val stopPending = PendingIntent.getService(
                this, 2, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.notification_stop_receiving),
                stopPending
            )
        }

        var serviceTypes = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            serviceTypes = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && activeCall) {
            serviceTypes = serviceTypes or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, builder.build(), serviceTypes)
    }

    private fun showIncomingCallNotification(peer: Peer?) {
        if (peer == null || !connection.isAccountTrafficAllowed()) return
        val manager = NotificationManagerCompat.from(this)
        if (!manager.areNotificationsEnabled()) return
        val openApp = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pending = PendingIntent.getActivity(
            this, 4, openApp, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CALL_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentTitle(getString(R.string.notification_incoming_call))
            .setContentText(if(hideNotificationNames())getString(R.string.notification_private) else getString(R.string.notification_from,peer.name))
            .setContentIntent(pending)
            .setPublicVersion(NotificationCompat.Builder(this,CALL_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.sym_action_call).setContentTitle("HF_Caller")
                .setContentText(getString(R.string.notification_public_call)).build())
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        try {
            manager.notify(CALL_NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // Notification permission can be revoked between the permission check and posting.
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.channel_background),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.channel_background_description)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
            val callChannel = NotificationChannel(
                CALL_CHANNEL_ID,
                getString(R.string.channel_calls),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = getString(R.string.channel_calls_description)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(callChannel)
            val messageChannel = NotificationChannel(
                MESSAGE_CHANNEL_ID,
                getString(R.string.channel_messages),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = getString(R.string.channel_messages_description)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(messageChannel)
        }
    }

    private fun hideNotificationNames():Boolean = getSharedPreferences("hfcaller_privacy",MODE_PRIVATE).let {
        it.getBoolean("device_lock",false) || it.getBoolean("private_notifications",false)
    }

    private fun showMessageNotification(peer: Peer) {
        if(!connection.isAccountTrafficAllowed())return
        val manager = NotificationManagerCompat.from(this)
        if (!manager.areNotificationsEnabled()) return
        val openApp = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pending = PendingIntent.getActivity(
            this, 3, openApp, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, MESSAGE_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle(getString(R.string.notification_new_message))
            .setContentText(if(hideNotificationNames())getString(R.string.notification_private) else getString(R.string.notification_from,peer.name))
            .setContentIntent(pending)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(NotificationCompat.Builder(this,MESSAGE_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.sym_action_chat).setContentTitle("HF_Caller")
                .setContentText(getString(R.string.notification_public_message)).build())
            .setGroup(MESSAGE_NOTIFICATION_GROUP)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        try {
            manager.notify(MESSAGE_NOTIFICATION_ID xor peer.pin.hashCode(), notification)
        } catch (_: SecurityException) {
            // Notification permission can be revoked between the permission check and posting.
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HF_Caller:ActiveCall")
            .apply {
                setReferenceCounted(false)
                acquire(MAX_CALL_WAKELOCK_MS)
            }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    override fun onDestroy() {
        isRunning = false
        if (!MainActivity.isForeground) connection.foreground = false
        releaseWakeLock()
        NotificationManagerCompat.from(this).cancel(CALL_NOTIFICATION_ID)
        if(!connection.isAccountTrafficAllowed())clearPeerNotifications(this)
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        @Volatile
        var isRunning: Boolean = false
            private set

        /** Remove previously posted peer labels when privacy is enabled or a session ends.
         * Never cancel the receiver's required foreground service notification. */
        internal fun clearPeerNotifications(context:Context) {
            runCatching {
                val manager=requireNotNull(context.getSystemService(NotificationManager::class.java))
                manager.activeNotifications.filter {
                    it.notification.channelId in setOf(CALL_CHANNEL_ID,MESSAGE_CHANNEL_ID)
                }.forEach { manager.cancel(it.tag,it.id) }
            }
        }

        private const val CHANNEL_ID = "hfcaller_background"
        private const val CALL_CHANNEL_ID = "hfcaller_incoming_calls"
        private const val MESSAGE_CHANNEL_ID = "hfcaller_messages"
        private const val NOTIFICATION_ID = 41693
        private const val CALL_NOTIFICATION_ID = 41695
        private const val MESSAGE_NOTIFICATION_ID = 41694
        private const val MESSAGE_NOTIFICATION_GROUP = "hfcaller_messages"
        private const val ACTION_STOP = "com.hfcaller.STOP_BACKGROUND_RECEIVING"
        private const val MAX_CALL_WAKELOCK_MS = 4 * 60 * 60 * 1000L
    }
}
