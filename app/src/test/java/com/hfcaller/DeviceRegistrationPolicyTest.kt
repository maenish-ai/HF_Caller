package com.hfcaller

import org.junit.Assert.*
import org.junit.Test

class DeviceRegistrationPolicyTest {
    private val pin = "a1".repeat(32)
    private val proof = "HF_Caller device registration v1\u0000".toByteArray(Charsets.UTF_8) +
        ByteArray(32) { 0xa1.toByte() } + ByteArray(32) { 42 }
    @Test fun acceptsOnlyCanonicalOwnDeviceChallenge() {
        val encoded = DeviceRegistrationPolicy.encode(proof)
        assertArrayEquals(proof, DeviceRegistrationPolicy.challenge(pin, pin, encoded, 120))
        for (bad in listOf(encoded + "=", " " + encoded, DeviceRegistrationPolicy.encode(proof + byteArrayOf(0)),
            DeviceRegistrationPolicy.encode(proof.copyOf().apply { this[0] = 0 }))) {
            assertTrue(runCatching { DeviceRegistrationPolicy.challenge(pin, pin, bad, 120) }.isFailure)
        }
        assertTrue(runCatching { DeviceRegistrationPolicy.challenge("b2".repeat(32), pin, encoded, 120) }.isFailure)
        assertTrue(runCatching { DeviceRegistrationPolicy.challenge(pin, pin, encoded, 121) }.isFailure)
        assertTrue(runCatching { DeviceRegistrationPolicy.challenge(pin, pin, encoded, 0) }.isFailure)
    }
}
