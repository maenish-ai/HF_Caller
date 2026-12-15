package com.hfcaller

import org.junit.Assert.*
import org.junit.Test

class CallMediaPolicyTest {
    @Test fun rotationsForFrontAndBack() {
        for(s in listOf(0,90,180,270))for(d in listOf(0,90,180,270)){
            assertEquals((s+d)%360,CallMediaPolicy.rotation(s,d,true))
            assertEquals((s-d+360)%360,CallMediaPolicy.rotation(s,d,false))
        }
        assertTrue(runCatching{CallMediaPolicy.rotation(45,0,true)}.isFailure)
    }
    @Test fun cropMustBeEvenAndWithinFrame() {
        assertTrue(CallMediaPolicy.validCrop(640,480,0,0,640,480))
        assertTrue(CallMediaPolicy.validCrop(640,480,2,4,638,476))
        assertFalse(CallMediaPolicy.validCrop(640,480,1,0,640,480))
        assertFalse(CallMediaPolicy.validCrop(640,480,0,0,642,480))
        assertFalse(CallMediaPolicy.validCrop(640,480,20,20,10,20))
    }
    @Test fun partialTransferAndAuthorizationLoss() {
        val offsets=mutableListOf<Int>()
        assertTrue(CallMediaPolicy.complete(640,{true}){o,n->offsets.add(o);minOf(100,n)})
        assertEquals(listOf(0,100,200,300,400,500,600),offsets)
        assertFalse(CallMediaPolicy.complete(640,{true}){_,_->0})
        assertFalse(CallMediaPolicy.complete(640,{true}){_,n->n+1})
        var calls=0
        assertFalse(CallMediaPolicy.complete(640,{calls<1}){_,_->calls++;10})
        assertEquals(1,calls)
        assertFalse(CallMediaPolicy.complete(640,{false}){_,_->error("must not transfer")})
    }
}
