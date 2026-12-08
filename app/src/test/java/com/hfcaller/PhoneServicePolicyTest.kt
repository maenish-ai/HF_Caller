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

    @Test
    fun devicePublicationBindsDeviceIdToItsPublicKeyFingerprintAndFixedPort() {
        val fingerprint = "a".repeat(64)
        val request = DevicePublicationPolicy.buildRequest(
            fingerprint,
            " My phone" + 1.toChar() + " ",
            "192.168.1.25"
        )
        assertEquals(fingerprint, request.getString("deviceId"))
        assertEquals(fingerprint, request.getString("publicKeySha256"))
        assertEquals(CALLER_PORT, request.getInt("port"))
        assertEquals("My phone", request.getString("displayName"))
        assertEquals("192.168.1.25", request.getString("host"))
    }

    @Test
    fun rejectsUnreachableLoopbackAndUnspecifiedPublicationHosts() {
        listOf("localhost", "127.0.0.1", "0.0.0.0", "169.254.1.2", "::1", "::").forEach { host ->
            assertThrows(IllegalArgumentException::class.java) {
                DevicePublicationPolicy.validateHost(host)
            }
        }
    }

    @Test
    fun allowsAnExplicitLanAddressButDoesNotAssumeItIsInternetReachable() {
        assertEquals("192.168.1.25", DevicePublicationPolicy.validateHost("192.168.1.25"))
    }

    @Test
    fun rejectsInvalidDeviceFingerprintsAndBlankDisplayNames() {
        assertThrows(IllegalArgumentException::class.java) {
            DevicePublicationPolicy.buildRequest("not-a-fingerprint", "Phone", "example.com")
        }
        assertThrows(IllegalArgumentException::class.java) {
            DevicePublicationPolicy.buildRequest("a".repeat(64), "   ", "example.com")
        }
    }

    @Test
    fun validatesPublicationReceiptAndLeaseBounds() {
        val fingerprint = "b".repeat(64)
        val receipt = DevicePublicationPolicy.readReceipt(
            org.json.JSONObject()
                .put("deviceId", fingerprint)
                .put("published", true)
                .put("expiresInSeconds", 3600),
            fingerprint,
            "192.168.1.25",
            1_000L
        )
        assertEquals(fingerprint, receipt.deviceId)
        assertEquals("192.168.1.25", receipt.host)
        assertEquals(3_601_000L, receipt.expiresAtMillis)
        assertThrows(IllegalArgumentException::class.java) {
            DevicePublicationPolicy.readReceipt(
                org.json.JSONObject()
                    .put("deviceId", "c".repeat(64))
                    .put("published", true)
                    .put("expiresInSeconds", 3600),
                fingerprint,
                "192.168.1.25",
                1_000L
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            DevicePublicationPolicy.readReceipt(
                org.json.JSONObject()
                    .put("deviceId", fingerprint)
                    .put("published", true)
                    .put("expiresInSeconds", 1),
                fingerprint,
                "192.168.1.25",
                1_000L
            )
        }
    }
}
