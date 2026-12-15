package com.hfcaller

import android.app.Application

/** Owns the peer identity, local database and socket listener for the process lifetime. */
class HfCallerApplication : Application() {
    internal lateinit var identity: PeerIdentity
        private set
    internal lateinit var store: ChatStore
        private set
    internal lateinit var groups: GroupStore
        private set
    internal lateinit var files: LargeFileRuntime
        private set
    internal lateinit var connection: DirectConnection
        private set

    private var networkMonitor:DefaultNetworkMonitor?=null

    override fun onCreate() {
        super.onCreate()
        identity = PeerIdentity()
        store = ChatStore(applicationContext)
        groups = GroupStore(applicationContext, identity.pin, { pin -> store.canCommunicate(pin) })
        files = LargeFileRuntime(
            LargeFileSendStore(applicationContext,identity.pin,{ pin -> store.canCommunicate(pin) }),
            LargeFileReceiveStore(applicationContext,identity.pin,{ pin -> store.canCommunicate(pin) })
        )
        connection = DirectConnection(identity, store, groups = groups, files = files, mediaContext=applicationContext, requireForegroundReceiver=true).also {
            val number=getSharedPreferences("profile",MODE_PRIVATE).getString("number",null)
            val localDebug=BuildConfig.DEBUG && PhoneServiceClient.configured()==null
            val session=PhoneSessionStore(applicationContext).load()?.takeIf{it.phoneNumber==number}
            val enabled=number!=null && (localDebug || session!=null)
            it.setAccountEnabled(enabled,if(localDebug)null else session?.expiresAtMillis)
            it.start()
        }
        networkMonitor=DefaultNetworkMonitor(this,connection).also{it.start()}
    }
}
