package com.hfcaller

/** Preserve the negotiated PCM stream length while replacing muted samples with silence.
 * A frame already written to the TLS socket cannot be recalled. */
internal object PcmMutePolicy {
    fun apply(buffer: ByteArray, count: Int, muted: Boolean) {
        require(count in 0..buffer.size)
        if (muted) buffer.fill(0, 0, count)
    }
}
