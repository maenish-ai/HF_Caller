package com.hfcaller

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal object BackupCodec {
    const val MAX_BYTES = 24 * 1024 * 1024
    private const val MAGIC = 0x48464231
    private const val MAGIC_V2 = 0x48464232
    private const val MAGIC_V3 = 0x48464233
    private const val ITERATIONS = 600_000
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12

    fun write(destination: OutputStream, password: CharArray, records: (DataOutputStream) -> Unit) =
        write(destination, password, 1, records)

    fun write(destination: OutputStream, password: CharArray, formatVersion: Int, records: (DataOutputStream) -> Unit) {
        require(formatVersion in 1..3)
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val data = LimitedBuffer()
        DataOutputStream(data).use(records)
        val plain = data.toByteArray()
        try {
            val magic = when(formatVersion){1->MAGIC;2->MAGIC_V2;else->MAGIC_V3}
            val cipher = cipher(Cipher.ENCRYPT_MODE, password, salt, nonce, magic)
            DataOutputStream(destination).use {
                it.writeInt(magic)
                it.write(salt)
                it.write(nonce)
                it.write(cipher.doFinal(plain))
            }
        } finally {
            plain.fill(0)
        }
    }

    fun read(source: InputStream, password: CharArray, records: (DataInputStream) -> Unit) =
        readVersioned(source,password){_,input->records(input)}

    fun readVersioned(source:InputStream,password:CharArray,records:(Int,DataInputStream)->Unit){
        DataInputStream(source).use {
            val magic = it.readInt()
            require(magic in setOf(MAGIC, MAGIC_V2, MAGIC_V3))
            val salt = ByteArray(SALT_BYTES).apply(it::readFully)
            val nonce = ByteArray(NONCE_BYTES).apply(it::readFully)
            val buffer = LimitedBuffer(MAX_BYTES + 16)
            it.copyTo(buffer)
            val plain = cipher(Cipher.DECRYPT_MODE, password, salt, nonce, magic).doFinal(buffer.toByteArray())
            try {
                DataInputStream(ByteArrayInputStream(plain)).use{data->records(when(magic){MAGIC->1;MAGIC_V2->2;else->3},data)}
            } finally {
                plain.fill(0)
            }
        }
    }

    private fun cipher(mode: Int, password: CharArray, salt: ByteArray, nonce: ByteArray, magic: Int): Cipher {
        val spec = PBEKeySpec(password, salt, ITERATIONS, 256)
        val key = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
                // v1 had no associated data; preserve its exact decryption behavior.
                if (magic != MAGIC) updateAAD(java.nio.ByteBuffer.allocate(4).putInt(magic).array())
            }
        } finally {
            key.fill(0)
        }
    }

    private class LimitedBuffer(private val limit: Int = MAX_BYTES) : ByteArrayOutputStream() {
        override fun write(value: Int) {
            require(count < limit)
            super.write(value)
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            require(length <= limit - count)
            super.write(bytes, offset, length)
        }
    }
}
