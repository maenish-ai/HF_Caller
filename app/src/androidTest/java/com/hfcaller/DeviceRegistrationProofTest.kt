package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyFactory
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class DeviceRegistrationProofTest {
    @Test fun existingKeystoreIdentitySignsOnlyItsRegistrationChallenge() {
        val first = "proof-first-${UUID.randomUUID()}"
        val second = "proof-second-${UUID.randomUUID()}"
        try {
            val own = PeerIdentity(first)
            val other = PeerIdentity(second)
            val encoded = own.registrationPublicKey()
            val digest = MessageDigest.getInstance("SHA-256").digest(encoded)
            val pin = digest.joinToString("") { "%02x".format(it.toInt() and 255) }
            assertEquals(own.pin, pin)
            val challenge = "HF_Caller device registration v1\u0000".toByteArray(Charsets.UTF_8) +
                digest + ByteArray(32).also(SecureRandom()::nextBytes)
            val signature = own.signRegistrationChallenge(challenge)
            val publicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(encoded))
            fun verifiesProof(message: ByteArray): Boolean {
                val verifier = Signature.getInstance("SHA256withECDSA")
                verifier.initVerify(publicKey)
                verifier.update(message)
                return verifier.verify(signature)
            }
            assertTrue(verifiesProof(challenge))
            val altered = challenge.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }
            assertFalse(verifiesProof(altered))
            assertTrue(runCatching { other.signRegistrationChallenge(challenge) }.isFailure)
            assertTrue(runCatching { own.signRegistrationChallenge("not a registration proof".toByteArray()) }.isFailure)
            assertTrue(runCatching { own.signRegistrationChallenge(challenge + byteArrayOf(0)) }.isFailure)
            assertEquals(pin, PeerIdentity(first).pin)
        } finally {
            KeyStore.getInstance("AndroidKeyStore").apply {
                load(null)
                deleteEntry(first)
                deleteEntry(second)
            }
        }
    }
}
