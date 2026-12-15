package com.hfcaller

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Stores only the opaque authentication session, encrypted with a device-bound Keystore key. */
internal class PhoneSessionStore(context: Context, preferenceName: String = "hfcaller_auth_v1",
                                 private val keyAlias: String = KEY_ALIAS) {
    private val preferences = context.getSharedPreferences(preferenceName, Context.MODE_PRIVATE)

    fun save(session: PhoneSession) = synchronized(keyLock) {
        require(PhoneSessionPolicy.isValid(session))
        val plain = JSONObject()
            .put("phoneNumber", session.phoneNumber)
            .put("accessToken", session.accessToken)
            .put("refreshToken", session.refreshToken)
            .put("expiresAtMillis", session.expiresAtMillis)
            .toString().toByteArray(Charsets.UTF_8)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(create = !preferences.contains(SESSION_KEY)))
            require(cipher.iv.size == NONCE_BYTES)
            val encrypted = cipher.doFinal(plain)
            try {
                val packed = ByteBuffer.allocate(cipher.iv.size + encrypted.size)
                    .put(cipher.iv).put(encrypted).array()
                try {
                    check(preferences.edit()
                        .putString(SESSION_KEY, Base64.encodeToString(packed, Base64.NO_WRAP))
                        .commit()) { "Session persistence failed" }
                } finally {
                    packed.fill(0)
                }
            } finally {
                encrypted.fill(0)
            }
        } finally {
            plain.fill(0)
        }
    }

    fun load(): PhoneSession? = synchronized(keyLock) {
        try {
            val encoded = preferences.getString(SESSION_KEY, null) ?: return@synchronized null
            require(encoded.length in 1..MAX_ENCODED_LENGTH)
            val packed = Base64.decode(encoded, Base64.NO_WRAP)
            try {
                require(packed.size > NONCE_BYTES + TAG_BYTES)
                val nonce = packed.copyOfRange(0, NONCE_BYTES)
                val encrypted = packed.copyOfRange(NONCE_BYTES, packed.size)
                try {
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, key(create = false), GCMParameterSpec(128, nonce))
                    val plain = cipher.doFinal(encrypted)
                    try {
                        val json = JSONObject(String(plain, Charsets.UTF_8))
                        PhoneSession(
                            json.getString("phoneNumber"),
                            json.getString("accessToken"),
                            json.getString("refreshToken"),
                            json.getLong("expiresAtMillis")
                        ).also { require(PhoneSessionPolicy.isValid(it)) }
                    } finally {
                        plain.fill(0)
                    }
                } finally {
                    nonce.fill(0)
                    encrypted.fill(0)
                }
            } finally {
                packed.fill(0)
            }
        } catch (_: Exception) {
            runCatching{clear()}
            null
        }
    }

    /** A response to an old refresh can neither revive a logged-out session nor replace a newer one. */
    fun saveIfCurrent(expected:PhoneSession,replacement:PhoneSession):Boolean=synchronized(keyLock){
        require(expected.phoneNumber==replacement.phoneNumber)
        if(load()!=expected)return@synchronized false
        save(replacement)
        true
    }

    fun clearIfCurrent(expected:PhoneSession):Boolean=synchronized(keyLock){
        if(load()!=expected)return@synchronized false
        clear()
        true
    }

    fun clear() = synchronized(keyLock) {
        check(preferences.edit().remove(SESSION_KEY).commit()){ "Session removal persistence failed" }
    }

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (store.containsAlias(keyAlias)) return store.getKey(keyAlias, null) as SecretKey
        check(create) { "Session key unavailable" }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        private val keyLock=Any()
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "hfcaller-phone-session-v1"
        private const val SESSION_KEY = "encrypted_session"
        private const val NONCE_BYTES = 12
        private const val TAG_BYTES = 16
        private const val MAX_ENCODED_LENGTH = 96 * 1024
    }
}
