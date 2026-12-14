package com.hfcaller

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PcmMutePolicyTest {
    @Test fun muteSilencesOnlyBytesBeingSent() {
        val frame = byteArrayOf(1, -1, 3, 4)
        PcmMutePolicy.apply(frame, 2, true)
        assertArrayEquals(byteArrayOf(0, 0, 3, 4), frame)
    }

    @Test fun unmutedFrameIsUnchanged() {
        val frame = byteArrayOf(1, -1, 3, 4)
        PcmMutePolicy.apply(frame, frame.size, false)
        assertArrayEquals(byteArrayOf(1, -1, 3, 4), frame)
    }

    @Test fun invalidLengthRejectedAndZeroLengthAllowed() {
        val frame = byteArrayOf(1, 2)
        PcmMutePolicy.apply(frame, 0, true)
        assertArrayEquals(byteArrayOf(1, 2), frame)
        assertTrue(runCatching { PcmMutePolicy.apply(frame, 3, true) }.isFailure)
        assertTrue(runCatching { PcmMutePolicy.apply(frame, -1, true) }.isFailure)
    }
}
