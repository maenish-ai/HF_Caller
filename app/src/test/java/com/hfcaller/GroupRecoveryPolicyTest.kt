package com.hfcaller

import org.junit.Assert.*
import org.junit.Test

class GroupRecoveryPolicyTest {
    @Test fun onlyHighestTrustedNonconflictingRemoteGapCanBeReviewed() {
        assertTrue(GroupRecoveryPolicy.canReview(1,3,3,false,true,false))
        assertFalse(GroupRecoveryPolicy.canReview(1,5,3,false,true,false))
        assertFalse(GroupRecoveryPolicy.canReview(1,3,3,true,true,false))
        assertFalse(GroupRecoveryPolicy.canReview(1,3,3,false,false,false))
        assertFalse(GroupRecoveryPolicy.canReview(1,3,3,false,true,true))
        assertFalse(GroupRecoveryPolicy.canReview(2,3,3,false,true,false))
        assertFalse(GroupRecoveryPolicy.canReview(3,3,3,false,true,false))
        assertFalse(GroupRecoveryPolicy.canReview(0,3,3,false,true,false))
        assertFalse(GroupRecoveryPolicy.canReview(1,Long.MAX_VALUE,Long.MAX_VALUE,false,true,false))
    }
    @Test fun recoveryNeverActivatesMembership() {
        assertEquals(GroupLocalState.PENDING,GroupRecoveryPolicy.afterReview(true))
        assertEquals(GroupLocalState.REMOVED,GroupRecoveryPolicy.afterReview(false))
    }
}
