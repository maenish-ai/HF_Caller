package com.hfcaller

import android.app.Application

/** Owns the peer identity, local database and socket listener for the process lifetime. */
class HfCallerApplication : Application() {
    internal lateinit var identity: PeerIdentity
        private set
    internal lateinit var store: ChatStore
        private set
    internal lateinit var connection: DirectConnection
        private set

    override fun onCreate() {
        super.onCreate()
        identity = PeerIdentity()
        store = ChatStore(applicationContext)
        connection = DirectConnection(identity, store).also { it.start() }
    }
}
