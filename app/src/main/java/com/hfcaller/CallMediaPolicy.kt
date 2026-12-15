package com.hfcaller

internal enum class CameraFacing { FRONT, BACK }

/** Pure bounded media decisions; Android capture and permissions remain at the call boundary. */
internal object CallMediaPolicy {
    fun rotation(sensor: Int, display: Int, front: Boolean): Int {
        require(sensor in setOf(0,90,180,270) && display in setOf(0,90,180,270))
        return (sensor + (if (front) display else -display) + 360) % 360
    }

    fun validCrop(width: Int, height: Int, left: Int, top: Int, right: Int, bottom: Int): Boolean =
        width in 160..640 && height in 120..480 && left >= 0 && top >= 0 &&
            right <= width && bottom <= height && right > left && bottom > top &&
            left % 2 == 0 && top % 2 == 0 && right % 2 == 0 && bottom % 2 == 0

    /** Handle short reads/writes without discarding PCM or proceeding after authorization loss. */
    fun complete(size: Int, allowed: () -> Boolean, transfer: (Int, Int) -> Int): Boolean {
        require(size in 1..4096)
        var offset = 0
        while (offset < size) {
            if (!allowed()) return false
            val count = transfer(offset, size - offset)
            if (count <= 0 || count > size - offset) return false
            offset += count
        }
        return allowed()
    }
}
