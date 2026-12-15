package com.hfcaller

internal enum class GroupLocalState { PENDING, ACTIVE, REMOVED, DECLINED }

/** Explicit checkpoint recovery cannot bypass a conflict, unpaired owner or a
 * newer observed revision. Membership is always reset to pending, not activated. */
internal object GroupRecoveryPolicy {
    fun canReview(current: Long, required: Long, candidate: Long, conflicted: Boolean,
                  trustedOwner: Boolean, localOwner: Boolean): Boolean =
        current in 1L until Long.MAX_VALUE && required in 1L until Long.MAX_VALUE &&
            candidate == required && candidate > current && candidate - current >= 2L &&
            !conflicted && trustedOwner && !localOwner

    fun afterReview(included: Boolean): GroupLocalState =
        if (included) GroupLocalState.PENDING else GroupLocalState.REMOVED
}
