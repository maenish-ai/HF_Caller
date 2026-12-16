package com.hfcaller

import org.junit.Assert.*
import org.junit.Test

class GroupRetentionPolicyTest {
    @Test fun onlySupportedDurationsAndSafeDeadlinesAreAccepted() {
        for (days in -100..100) {
            assertEquals(days == 0 || days in listOf(1, 7, 30), GroupRetentionPolicy.validDays(days))
        }
        for (days in GroupRetentionPolicy.durations) {
            val now = 1_000_000L
            assertEquals(now + days * GroupRetentionPolicy.DAY_MILLIS, GroupRetentionPolicy.deadline(days, now))
            assertTrue(runCatching { GroupRetentionPolicy.deadline(days, Long.MAX_VALUE) }.isFailure)
        }
        assertTrue(runCatching { GroupRetentionPolicy.deadline(2, 1) }.isFailure)
        assertTrue(runCatching { GroupRetentionPolicy.deadline(1, -1) }.isFailure)
        assertTrue(runCatching { GroupRetentionPolicy.initialDeadline(2, 1, true) }.isFailure)
        assertTrue(runCatching { GroupRetentionPolicy.initialDeadline(1, -1, true) }.isFailure)
        assertTrue(runCatching { GroupRetentionPolicy.startOutgoing(2, 1, false) }.isFailure)
        assertTrue(runCatching { GroupRetentionPolicy.startOutgoing(1, -1, false) }.isFailure)
    }

    @Test fun outgoingDeadlineWaitsForEveryRecipientAndIncomingStartsLocally() {
        for (days in GroupRetentionPolicy.durations) {
            assertEquals(0L, GroupRetentionPolicy.initialDeadline(days, 100, true))
            assertEquals(100 + days * GroupRetentionPolicy.DAY_MILLIS,
                GroupRetentionPolicy.initialDeadline(days, 100, false))
            assertNull(GroupRetentionPolicy.startOutgoing(days, 100, false))
            assertEquals(100 + days * GroupRetentionPolicy.DAY_MILLIS,
                GroupRetentionPolicy.startOutgoing(days, 100, true))
        }
    }

    @Test fun pendingDeliveryAndFutureDeadlinesCannotExpire() {
        for (now in 0L..100L) {
            assertFalse(GroupRetentionPolicy.canDelete(0, now, false))
            assertFalse(GroupRetentionPolicy.canDelete(101, now, false))
            assertFalse(GroupRetentionPolicy.canDelete(1, now, true))
        }
        assertTrue(GroupRetentionPolicy.canDelete(100, 100, false))
        assertTrue(GroupRetentionPolicy.canDelete(99, 100, false))
        assertFalse(GroupRetentionPolicy.canDelete(100, 99, false))
    }

    @Test fun boundedTombstoneCapacityNeverEvictsExistingWitnesses() {
        assertEquals(25, GroupRetentionPolicy.batchLimit(0))
        assertEquals(25, GroupRetentionPolicy.batchLimit(9_975))
        assertEquals(1, GroupRetentionPolicy.batchLimit(9_999))
        assertEquals(0, GroupRetentionPolicy.batchLimit(10_000))
        assertTrue(runCatching { GroupRetentionPolicy.batchLimit(-1) }.isFailure)
    }
}
