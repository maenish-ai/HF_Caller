package com.hfcaller

/** Latest-only camera frame, isolated by the capture generation. Old callbacks
 * cannot replace a newer capture or refill a cleared slot. */
internal class CameraFrameSlot<T> {
    private var generation=0L
    private var value:T?=null
    @Synchronized fun reset():Long {
        generation++
        value=null
        return generation
    }
    @Synchronized fun current(token:Long):Boolean=token==generation
    @Synchronized fun publish(token:Long,frame:T):Boolean {
        if(token!=generation)return false
        value=frame
        return true
    }
    @Synchronized fun take(token:Long):T? {
        if(token!=generation)return null
        return value.also{value=null}
    }
}
