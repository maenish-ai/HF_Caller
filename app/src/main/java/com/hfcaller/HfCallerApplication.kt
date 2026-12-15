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

    override fun onCreate() {
        super.onCreate()
        identity = PeerIdentity()
        store = ChatStore(applicationContext)
        groups = GroupStore(applicationContext, identity.pin, { pin -> store.peers().any { it.pin == pin } })
        files = LargeFileRuntime(
            LargeFileSendStore(applicationContext,identity.pin,{ pin -> store.peers().any { it.pin==pin } }),
            LargeFileReceiveStore(applicationContext,identity.pin,{ pin -> store.peers().any { it.pin==pin } })
        )
        connection = DirectConnection(identity, store, groups = groups, files = files).also { it.start() }
    }
}
