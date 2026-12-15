package com.hfcaller

import org.junit.Assert.*
import org.junit.Test

class AdaptiveVideoPolicyTest {
    @Test fun slowWritesReduceQualityAndFastAudioAloneCannotRecover() {
        val policy=AdaptiveVideoPolicy()
        repeat(3){policy.observe(40,true);repeat(10){policy.observe(1,false)}}
        assertEquals(VideoCaptureProfile.REDUCED,policy.profile)
        repeat(3){policy.observe(100,false)}
        assertEquals(VideoCaptureProfile.MINIMAL,policy.profile)
        repeat(500){policy.observe(0,false)}
        assertEquals(VideoCaptureProfile.MINIMAL,policy.profile)
        repeat(19){policy.observe(8,true)}
        assertEquals(VideoCaptureProfile.MINIMAL,policy.profile)
        policy.observe(8,true)
        assertEquals(VideoCaptureProfile.REDUCED,policy.profile)
        repeat(20){policy.observe(0,true)}
        assertEquals(VideoCaptureProfile.NORMAL,policy.profile)
    }

    @Test fun groupUsesMostConservativeActiveLink() {
        assertEquals(VideoCaptureProfile.NORMAL,AdaptiveVideoPolicy.conservative(emptyList()))
        assertEquals(VideoCaptureProfile.MINIMAL,AdaptiveVideoPolicy.conservative(
            listOf(VideoCaptureProfile.REDUCED,VideoCaptureProfile.MINIMAL,VideoCaptureProfile.NORMAL)))
    }
}
