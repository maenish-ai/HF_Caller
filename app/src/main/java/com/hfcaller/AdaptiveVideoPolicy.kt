package com.hfcaller

internal enum class VideoCaptureProfile(val intervalMs: Long, val jpegQuality: Int) {
    NORMAL(200, 55), REDUCED(350, 42), MINIMAL(600, 30)
}

/** Backpressure heuristic, not a bandwidth estimate or a measurement of network RTT.
 * Only sustained fast video writes allow recovery; audio-only writes cannot raise quality. */
internal class AdaptiveVideoPolicy {
    @Volatile var profile: VideoCaptureProfile = VideoCaptureProfile.NORMAL
        private set
    private var slow = 0
    private var fast = 0

    @Synchronized fun observe(writeMs: Long, videoSent: Boolean) {
        require(writeMs >= 0)
        if (!videoSent && writeMs < 40) return
        when {
            writeMs >= 40 -> {
                fast = 0
                slow++
                if (slow >= 3) {
                    profile = VideoCaptureProfile.values()[(profile.ordinal + 1).coerceAtMost(2)]
                    slow = 0
                }
            }
            writeMs <= 8 -> {
                slow = 0
                if (videoSent && ++fast >= 20) {
                    profile = VideoCaptureProfile.values()[(profile.ordinal - 1).coerceAtLeast(0)]
                    fast = 0
                }
            }
            else -> { slow = 0; fast = 0 }
        }
    }

    companion object {
        fun conservative(profiles: Collection<VideoCaptureProfile>): VideoCaptureProfile =
            profiles.maxByOrNull { it.ordinal } ?: VideoCaptureProfile.NORMAL
    }
}
