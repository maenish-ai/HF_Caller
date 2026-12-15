package com.hfcaller

import java.io.ByteArrayInputStream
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
    const val MAX_ENCRYPTED_BYTES = MAX_BYTES + 4 + 16 + 12 + 16
    private const val MAGIC = 0x48464231
    private const val MAGIC_V2 = 0x48464232
    private const val MAGIC_V3 = 0x48464233
    private const val MAGIC_V4 = 0x48464234
    private const val MAGIC_V5 = 0x48464235
    private const val ITERATIONS = 600_000
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12

    fun write(destination: OutputStream, password: CharArray, records: (DataOutputStream) -> Unit) =
        write(destination, password, 1, records)

    fun write(destination: OutputStream, password: CharArray, formatVersion: Int, records: (DataOutputStream) -> Unit) {
        require(formatVersion in 1..5)
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val data = LimitedBuffer(MAX_BYTES)
        val magic = when (formatVersion) { 1 -> MAGIC; 2 -> MAGIC_V2; 3 -> MAGIC_V3; 4 -> MAGIC_V4; else -> MAGIC_V5 }
        val encrypted = try {
            DataOutputStream(data).use(records)
            data.finish(cipher(Cipher.ENCRYPT_MODE, password, salt, nonce, magic))
        } finally {
            data.clear()
        }
        try {
            DataOutputStream(destination).use {
                it.writeInt(magic)
                it.write(salt)
                it.write(nonce)
                it.write(encrypted)
            }
        } finally {
            encrypted.fill(0)
        }
    }

    /** Only for a private stage that will be discarded on any failure. Same HFB4 envelope,
     * PBKDF2 and GCM AAD; no full plaintext/ciphertext backup-sized buffers in the writer. */
    fun writeStaged(destination: OutputStream, password: CharArray, formatVersion:Int=4,
                    records: (DataOutputStream) -> Unit) {
        require(formatVersion in 4..5)
        val magic=if(formatVersion==4)MAGIC_V4 else MAGIC_V5
        val random=SecureRandom()
        val salt=ByteArray(SALT_BYTES).also(random::nextBytes)
        val nonce=ByteArray(NONCE_BYTES).also(random::nextBytes)
        val encryption=cipher(Cipher.ENCRYPT_MODE,password,salt,nonce,magic)
        val output=DataOutputStream(destination)
        output.writeInt(magic);output.write(salt);output.write(nonce)
        BackupStreamWriter.write(output,encryption,MAX_BYTES.toLong(),records)
    }

    fun read(source: InputStream, password: CharArray, records: (DataInputStream) -> Unit) =
        readVersioned(source, password) { _, input -> records(input) }

    fun readVersioned(source: InputStream, password: CharArray, records: (Int, DataInputStream) -> Unit) {
        DataInputStream(source).use {
            val magic = it.readInt()
            require(magic in setOf(MAGIC, MAGIC_V2, MAGIC_V3, MAGIC_V4, MAGIC_V5))
            val salt = ByteArray(SALT_BYTES).apply(it::readFully)
            val nonce = ByteArray(NONCE_BYTES).apply(it::readFully)
            val buffer = LimitedBuffer(MAX_BYTES + 16)
            val plain = try {
                val scratch=ByteArray(8192)
                try{
                    while(true){
                        val n=it.read(scratch)
                        if(n==-1)break
                        require(n in 1..scratch.size)
                        buffer.write(scratch,0,n)
                    }
                }finally{scratch.fill(0)}
                buffer.finish(cipher(Cipher.DECRYPT_MODE, password, salt, nonce, magic))
            } finally {
                buffer.clear()
            }
            try {
                // Never pass bytes to a record parser until GCM authentication succeeds.
                DataInputStream(ByteArrayInputStream(plain)).use { data ->
                    records(when (magic) { MAGIC -> 1; MAGIC_V2 -> 2; MAGIC_V3 -> 3; MAGIC_V4 -> 4; else -> 5 }, data)
                }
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

    /** Bounded backing capacity; no toByteArray copy of the full plaintext/ciphertext.
     * Old backing arrays and the current buffer are wiped on replacement/exit. */
    private class LimitedBuffer(private val limit: Int) : OutputStream() {
        private var bytes = ByteArray(minOf(8192, limit))
        private var size = 0

        private fun reserve(length: Int) {
            require(length in 0..(limit - size))
            val needed = size + length
            if (needed <= bytes.size) return
            val next = ByteArray(maxOf(needed, minOf(limit, bytes.size * 2)))
            bytes.copyInto(next, endIndex = size)
            bytes.fill(0)
            bytes = next
        }

        override fun write(value: Int) {
            reserve(1)
            bytes[size++] = value.toByte()
        }

        override fun write(source: ByteArray, offset: Int, length: Int) {
            require(offset >= 0 && length >= 0 && offset <= source.size && length <= source.size - offset)
            reserve(length)
            source.copyInto(bytes, size, offset, offset + length)
            size += length
        }

        fun finish(cipher: Cipher): ByteArray = cipher.doFinal(bytes, 0, size)

        fun clear() {
            bytes.fill(0)
            size = 0
        }
    }
}
