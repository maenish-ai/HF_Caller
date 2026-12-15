package com.hfcaller

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import java.io.Closeable

/** Process-owned callback. No probing, public IP discovery, or Internet requirement for direct LAN. */
internal class DefaultNetworkMonitor(context:Context,private val connection:DirectConnection):Closeable {
    private val manager=context.getSystemService(ConnectivityManager::class.java)
    private val policy=NetworkChangePolicy()
    private val lock=Any()
    private var registered=false
    private val callback=object:ConnectivityManager.NetworkCallback(){
        override fun onAvailable(network:Network)=synchronized(lock){
            if(registered && policy.available(network.networkHandle))
                connection.onDefaultNetworkChanged(policy.observation())
        }
        override fun onLost(network:Network)=synchronized(lock){
            if(registered && policy.lost(network.networkHandle))
                connection.onDefaultNetworkChanged(policy.observation())
        }
    }
    fun start()=synchronized(lock){
        if(registered)return@synchronized
        registered=true
        try{requireNotNull(manager).registerDefaultNetworkCallback(callback)}
        catch(_:Exception){registered=false}
    }
    override fun close()=synchronized(lock){
        if(registered){registered=false;runCatching{manager?.unregisterNetworkCallback(callback)}}
    }
}
