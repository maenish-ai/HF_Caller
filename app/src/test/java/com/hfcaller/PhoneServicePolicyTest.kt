package com.hfcaller

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class PhoneServicePolicyTest {
    @Test
    fun acceptsOnlyHttpsServiceEndpoints() {
        PhoneServiceClient("https://accounts.example.test")
        assertThrows(IllegalArgumentException::class.java) {
            PhoneServiceClient("http://accounts.example.test")
        }
    }

    @Test
    fun deduplicatesValidInternationalNumbers() {
        assertEquals(
            listOf("+962791234567", "+12025550123"),
            DirectoryLookupPolicy.validate(listOf("+962791234567", "+962791234567", "+12025550123"))
        )
    }

    @Test
    fun rejectsBulkLookupOverTenNumbers() {
        val numbers = (1..11).map { "+1202555" + it.toString().padStart(4, '0') }
        assertThrows(IllegalArgumentException::class.java) {
            DirectoryLookupPolicy.validate(numbers)
        }
    }

    @Test
    fun rejectsNumbersWithoutAnInternationalCountryCode() {
        assertThrows(IllegalArgumentException::class.java) {
            DirectoryLookupPolicy.validate(listOf("0791234567"))
        }
    }

    @Test
    fun rejectsEmptyLookup() {
        assertThrows(IllegalArgumentException::class.java) {
            DirectoryLookupPolicy.validate(emptyList())
        }
    }

    @Test
    fun revokesSessionOnlyWhenServerRejectsTheRefreshToken() {
        assertTrue(SessionRefreshPolicy.shouldRevokeSession(401))
        assertTrue(SessionRefreshPolicy.shouldRevokeSession(403))
        assertFalse(SessionRefreshPolicy.shouldRevokeSession(null))
        assertFalse(SessionRefreshPolicy.shouldRevokeSession(408))
        assertFalse(SessionRefreshPolicy.shouldRevokeSession(429))
        assertFalse(SessionRefreshPolicy.shouldRevokeSession(500))
    }

    @Test
    fun validatesSessionBeforeItCanBePersisted() {
        val valid = PhoneSession(
            "+962791234567",
            "access-token-for-session-test-123456",
            "refresh-token-for-session-test-123456",
            10_000L
        )
        assertTrue(PhoneSessionPolicy.isValid(valid))
        assertFalse(PhoneSessionPolicy.isValid(valid.copy(phoneNumber = "0791234567")))
        assertFalse(PhoneSessionPolicy.isValid(valid.copy(accessToken = "short")))
        assertFalse(PhoneSessionPolicy.isValid(valid.copy(refreshToken = "short")))
        assertFalse(PhoneSessionPolicy.isValid(valid.copy(refreshToken = valid.accessToken)))
        assertFalse(PhoneSessionPolicy.isValid(valid.copy(expiresAtMillis = 0)))
    }

    @Test
    fun challengeExpiryAndResendUseExactServerDeadlines() {
        val challenge = SmsChallenge(
            "challenge-id-123",
            "+962791234567",
            expiresAtMillis = 20_000L,
            resendAfterMillis = 15_000L
        )
        assertTrue(SmsChallengePolicy.canVerify(challenge, 19_999L))
        assertFalse(SmsChallengePolicy.canVerify(challenge, 20_000L))
        assertFalse(SmsChallengePolicy.canResend(challenge, 14_999L))
        assertTrue(SmsChallengePolicy.canResend(challenge, 15_000L))
    }

    @Test
    fun countsDistinctLookupNumbersInsteadOfRepeatedEntries() {
        val repeated = List(20) { "+962791234567" }
        assertEquals(listOf("+962791234567"), DirectoryLookupPolicy.validate(repeated))
    }
}
