package com.hfcaller

/** Count connection failures during an outage, not time spent in healthy media. */
internal class GroupReconnectBudget(private val limit:Int=20,private val stableMs:Long=10_000L) {
    init { require(limit>0 && stableMs>0) }
    private var attempts=0
    fun canAttempt()=attempts<limit
    fun started(){check(canAttempt());attempts++}
    fun finished(connectedMs:Long){
        require(connectedMs>=0)
        if(connectedMs>=stableMs)attempts=0
    }
}
