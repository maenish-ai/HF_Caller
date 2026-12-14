package com.hfcaller

import android.annotation.SuppressLint
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.net.IDN
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

internal const val CALLER_PORT = 41693

internal data class Peer(val name: String, val number: String, val host: String, val pin: String) {
    fun invitation(): String {
        val json = JSONObject().put("v", 1).put("name", name).put("number", number)
            .put("host", host).put("pin", pin)
        return "HFC1." + Base64.encodeToString(
            json.toString().toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP
        )
    }

    companion object {
        fun parse(code: String): Peer {
            val clean = code.trim()
            require(clean.startsWith("HFC1.") && clean.length <= 4096)
            val json = JSONObject(String(Base64.decode(clean.substring(5), Base64.URL_SAFE), Charsets.UTF_8))
            require(json.getInt("v") == 1)
            val name = json.getString("name").trim()
            val phone = requireNotNull(PhoneContacts.canonicalNumber(json.getString("number")))
            val host = validatedHost(json.getString("host"))
            val pin = json.getString("pin")
            require(name.isNotEmpty() && name.length <= 100 && pin.matches(Regex("[0-9a-f]{64}")))
            return Peer(name, phone, host, pin)
        }

        fun validatedHost(input: String): String {
            val raw = input.trim().removeSurrounding("[", "]")
            val host = if (':' in raw) raw else IDN.toASCII(raw)
            require(host.length in 1..253 && host.matches(Regex("[A-Za-z0-9.:%_-]+")))
            return host
        }
    }
}

internal class PeerIdentity(private val alias: String = "hfcaller-peer-v2") {
    private val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    init {
        if (!keyStore.containsAlias(alias)) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
                .apply {
                    initialize(
                        KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                            .setDigests(
                                // Conscrypt delegates signing of a precomputed TLS digest.
                                KeyProperties.DIGEST_NONE,
                                KeyProperties.DIGEST_SHA256,
                                KeyProperties.DIGEST_SHA384,
                                KeyProperties.DIGEST_SHA512
                            )
                            .build()
                    )
                }.generateKeyPair()
        }
    }

    private val certificate = keyStore.getCertificate(alias) as X509Certificate
    val pin: String = fingerprint(certificate)

    /** Existing public key only: the private key remains in Android Keystore. */
    fun registrationPublicKey(): ByteArray = certificate.publicKey.encoded.copyOf()

    /** Sign only the domain-separated registration challenge for this exact device. */
    fun signRegistrationChallenge(challenge: ByteArray): ByteArray {
        val prefix = "HF_Caller device registration v1\u0000".toByteArray(Charsets.UTF_8)
        val expected = prefix + MessageDigest.getInstance("SHA-256").digest(registrationPublicKey())
        require(challenge.size == expected.size + 32)
        require(MessageDigest.isEqual(challenge.copyOfRange(0, expected.size), expected))
        return Signature.getInstance("SHA256withECDSA").run {
            initSign(keyStore.getKey(alias, null) as PrivateKey)
            update(challenge)
            sign()
        }
    }

    /** Sign only the canonical, domain-separated group roster owned by this identity. */
    fun signGroupRoster(roster: GroupRoster): ByteArray {
        require(roster.ownerPin == pin && roster.ownerSpki.contentEquals(registrationPublicKey()))
        return GroupRosterCodec.sign(roster) { payload ->
            Signature.getInstance("SHA256withECDSA").run {
                initSign(keyStore.getKey(alias, null) as PrivateKey)
                update(payload)
                sign()
            }
        }
    }

    // Pairing supplies the trusted public-key digest out of band. TLS proves possession.
    @SuppressLint("CustomX509TrustManager")
    fun context(allowed: (String) -> Boolean): SSLContext {
        val ownKey = keyStore.getKey(alias, null) as PrivateKey
        val manager = object : X509ExtendedKeyManager() {
            override fun getClientAliases(type: String?, issuers: Array<out Principal>?) =
                if (supports(type)) arrayOf(alias) else null
            override fun getServerAliases(type: String?, issuers: Array<out Principal>?) =
                getClientAliases(type, issuers)
            override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, socket: java.net.Socket?) =
                alias.takeIf { types?.any(::supports) == true }
            override fun chooseServerAlias(type: String?, issuers: Array<out Principal>?, socket: java.net.Socket?) =
                alias.takeIf { supports(type) }
            override fun getCertificateChain(requested: String?) = arrayOf(certificate).takeIf { requested == alias }
            override fun getPrivateKey(requested: String?) = ownKey.takeIf { requested == alias }
            private fun supports(type: String?) = type == "EC" || type?.startsWith("EC_") == true
        }
        val trust = object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, auth: String?) = verify(chain)
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, auth: String?) = verify(chain)
            private fun verify(chain: Array<out X509Certificate>?) {
                val leaf = chain?.firstOrNull() ?: throw CertificateException("Peer certificate missing")
                if (!allowed(fingerprint(leaf))) throw CertificateException("Unexpected peer identity")
            }
        }
        return SSLContext.getInstance("TLS").apply {
            init(arrayOf(manager), arrayOf(trust), SecureRandom())
        }
    }

    companion object {
        fun fingerprint(certificate: X509Certificate): String =
            MessageDigest.getInstance("SHA-256").digest(certificate.publicKey.encoded)
                .joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}
