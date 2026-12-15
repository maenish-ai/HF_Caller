package com.hfcaller

internal enum class NetworkObservation { UNKNOWN, AVAILABLE, UNAVAILABLE }

/** Default-network callbacks are hints, not proof of peer reachability. */
internal class NetworkChangePolicy {
    private var active:Long?=null
    private var state=NetworkObservation.UNKNOWN
    @Synchronized fun available(handle:Long):Boolean {
        if(active==handle && state==NetworkObservation.AVAILABLE)return false
        active=handle
        state=NetworkObservation.AVAILABLE
        return true
    }
    @Synchronized fun lost(handle:Long):Boolean {
        if(active!=handle)return false
        active=null
        state=NetworkObservation.UNAVAILABLE
        return true
    }
    @Synchronized fun observation():NetworkObservation=state
}
