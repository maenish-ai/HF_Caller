package com.hfcaller

internal enum class AutoExpiryState { WAITING, ATTEMPTING, CONFIRMED, DECLINED, UNCONFIRMED, CANCELLED }
internal data class AutoExpiryStatus(val days:Int,val state:AutoExpiryState) {
    init { require(days in SharedExpiryPolicy.durations) }
}

/** Automatic requests get one durable claim, before any network activity.
 * An interrupted claim is not silently replayed after process restart. */
internal object AutoExpiryPolicy {
    const val MAX_PER_SCAN=5
    fun validMode(days:Int)=days==0 || days in SharedExpiryPolicy.durations
    fun claimable(state:AutoExpiryState,delivered:Boolean,historical:Boolean,paired:Boolean,mode:Int):Boolean =
        state==AutoExpiryState.WAITING && delivered && !historical && paired && mode in SharedExpiryPolicy.durations
    fun outcome(state:AutoExpiryState,accepted:Boolean?,allowed:Boolean):AutoExpiryState {
        if(state!=AutoExpiryState.ATTEMPTING)return state
        if(!allowed || accepted==null)return AutoExpiryState.UNCONFIRMED
        return if(accepted)AutoExpiryState.CONFIRMED else AutoExpiryState.DECLINED
    }
    fun displayed(state:AutoExpiryState)=if(state==AutoExpiryState.ATTEMPTING)AutoExpiryState.UNCONFIRMED else state
    fun stopped(state:AutoExpiryState)=when(state){
        AutoExpiryState.WAITING->AutoExpiryState.CANCELLED
        AutoExpiryState.ATTEMPTING->AutoExpiryState.UNCONFIRMED
        else->state
    }
}
