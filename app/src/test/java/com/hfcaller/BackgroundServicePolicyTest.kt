package com.hfcaller

import org.junit.Assert.assertEquals
import org.junit.Test

class BackgroundServicePolicyTest {
    @Test fun enabledStartsStoppedReceiver() {
        assertEquals(BackgroundServiceAction.START, BackgroundServicePolicy.action(true, false))
    }

    @Test fun sessionRefreshKeepsRunningReceiver() {
        assertEquals(BackgroundServiceAction.KEEP, BackgroundServicePolicy.action(true, true))
    }

    @Test fun disabledStopsRunningReceiver() {
        assertEquals(BackgroundServiceAction.STOP, BackgroundServicePolicy.action(false, true))
    }

    @Test fun disabledNeverStartsStoppedReceiver() {
        assertEquals(BackgroundServiceAction.STOP, BackgroundServicePolicy.action(false, false))
    }
}
