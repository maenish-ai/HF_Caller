package com.hfcaller

import org.junit.Assert.*
import org.junit.Test

class AutoExpiryPolicyTest {
    @Test fun onlyDeliveredLiveWaitingRowsCanBeClaimed(){
        for(state in AutoExpiryState.values())for(delivered in listOf(false,true))
            for(historical in listOf(false,true))for(paired in listOf(false,true))for(mode in listOf(0,1,7,30,2)){
                assertEquals(state==AutoExpiryState.WAITING && delivered && !historical && paired && mode in SharedExpiryPolicy.durations,
                    AutoExpiryPolicy.claimable(state,delivered,historical,paired,mode))
            }
    }

    @Test fun ambiguousAttemptsNeverReturnToWaiting(){
        assertEquals(AutoExpiryState.UNCONFIRMED,AutoExpiryPolicy.displayed(AutoExpiryState.ATTEMPTING))
        assertEquals(AutoExpiryState.UNCONFIRMED,AutoExpiryPolicy.stopped(AutoExpiryState.ATTEMPTING))
        assertEquals(AutoExpiryState.CANCELLED,AutoExpiryPolicy.stopped(AutoExpiryState.WAITING))
        for(state in listOf(AutoExpiryState.CONFIRMED,AutoExpiryState.DECLINED,
            AutoExpiryState.UNCONFIRMED,AutoExpiryState.CANCELLED)){
            assertEquals(state,AutoExpiryPolicy.stopped(state))
            assertEquals(state,AutoExpiryPolicy.displayed(state))
        }
        for(days in -100..100)assertEquals(days in listOf(0,1,7,30),AutoExpiryPolicy.validMode(days))
        assertTrue(runCatching{AutoExpiryStatus(0,AutoExpiryState.WAITING)}.isFailure)
    }
    @Test fun receiptOutcomeRequiresAnActiveClaimAndConfirmedCommit(){
        for(state in AutoExpiryState.values()){
            for(allowed in listOf(false,true))for(receipt in listOf<Boolean?>(null,false,true)){
                val expected=if(state!=AutoExpiryState.ATTEMPTING)state
                    else if(!allowed || receipt==null)AutoExpiryState.UNCONFIRMED
                    else if(receipt)AutoExpiryState.CONFIRMED else AutoExpiryState.DECLINED
                assertEquals(expected,AutoExpiryPolicy.outcome(state,receipt,allowed))
            }
        }
    }

}
