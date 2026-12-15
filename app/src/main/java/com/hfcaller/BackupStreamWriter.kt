package com.hfcaller

import java.io.DataOutputStream
import java.io.OutputStream
import javax.crypto.Cipher

/** Encrypt a bounded record stream into an unpublished staging destination.
 * No final authentication tag is written unless the producer finishes successfully. */
internal object BackupStreamWriter {
    fun write(destination: OutputStream, cipher: Cipher, limit: Long,
              records: (DataOutputStream) -> Unit) {
        require(limit > 0)
        var remaining = limit
        var failed = false
        fun checked(action: () -> Unit) {
            check(!failed)
            try { action() } catch (failure: Throwable) { failed = true; throw failure }
        }
        val single = ByteArray(1)
        val stream = object : OutputStream() {
            override fun write(b: Int) {
                single[0] = b.toByte()
                write(single, 0, 1)
            }
            override fun write(b: ByteArray, off: Int, len: Int) = checked {
                require(off >= 0 && len >= 0 && off <= b.size && len <= b.size - off)
                require(len.toLong() <= remaining)
                var position = off
                val end = off + len
                while (position < end) {
                    val count = minOf(8192, end - position)
                    val encrypted = cipher.update(b, position, count)
                    if (encrypted != null) {
                        try { destination.write(encrypted) } finally { encrypted.fill(0) }
                    }
                    position += count
                    remaining -= count.toLong()
                }
            }
            override fun flush() = checked { destination.flush() }
        }
        try {
            DataOutputStream(stream).use(records)
            check(!failed)
            val final = cipher.doFinal()
            try { destination.write(final); destination.flush() } finally { final.fill(0) }
        } finally { single.fill(0) }
    }
}
