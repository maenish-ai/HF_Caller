package com.hfcaller

import android.app.Application

/** Owns the peer identity, local database and socket listener for the process lifetime. */
class HfCallerApplication : Application() {
    lateinit var identity: PeerIdentity
        private set
    lateinit var store: ChatStore
        private set
    lateinit var connection: DirectConnection
        private set

    override fun onCreate() {
        super.onCreate()
        identity = PeerIdentity()
        store = ChatStore(applicationContext)
        connection = DirectConnection(identity, store).also { it.start() }
    }
}
