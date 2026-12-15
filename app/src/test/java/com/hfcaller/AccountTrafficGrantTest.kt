package com.hfcaller

import org.junit.Assert.*
import org.junit.Test

class AccountTrafficGrantTest {
    @Test fun expiresOnEitherClockAndDoesNotExtendOnClockRollback() {
        val wall=1_000_000L
        val monotonic=100L
        val grant=AccountTrafficGrant.create(true,wall+1000,wall,monotonic)
        assertTrue(grant.permits(wall,monotonic))
        assertTrue(grant.permits(wall+999,monotonic+999))
        assertFalse(grant.permits(wall+1000,monotonic+999))
        assertFalse(grant.permits(wall-1000,monotonic+1000))
        val repeated=AccountTrafficGrant.create(true,wall+1000,wall-1000,monotonic+500,grant)
        assertEquals(grant.monotonicDeadline,repeated.monotonicDeadline)
        assertFalse(repeated.permits(wall,monotonic+1000))
    }
    @Test fun explicitOfflineGrantRenewalAndExpiredSession() {
        val grant=AccountTrafficGrant.create(true,1000,1000,0)
        assertFalse(grant.permits(999,0))
        assertTrue(AccountTrafficGrant.create(true,2000,1000,0,grant).permits(1000,0))
        assertFalse(AccountTrafficGrant.create(false,null,0,0).permits(0,0))
        assertTrue(AccountTrafficGrant.create(true,null,0,0).permits(Long.MAX_VALUE,Long.MAX_VALUE))
        assertEquals(86_400_000L,AccountTrafficGrant.create(true,Long.MAX_VALUE,0,0).monotonicDeadline)
    }
    @Test fun sensitiveModelsDoNotExposeCredentialsInStringRepresentations() {
        val session=PhoneSession("+962791234567","secret-access","secret-refresh",1)
        val challenge=SmsChallenge("secret-challenge","+962791234567",1,1)
        assertEquals("PhoneSession([redacted])",session.toString())
        assertEquals("SmsChallenge([redacted])",challenge.toString())
    }
}
