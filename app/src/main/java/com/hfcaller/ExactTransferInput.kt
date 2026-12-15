package com.hfcaller

import java.io.EOFException
import java.io.IOException
import java.io.InputStream

/** Read a bounded record without spinning on a non-progressing provider. */
internal object ExactTransferInput {
    fun read(input: InputStream, size: Int, maximum: Int): ByteArray {
        require(maximum > 0 && size in 1..maximum)
        val bytes = ByteArray(size)
        try {
            var offset = 0
            while (offset < size) {
                val count = input.read(bytes, offset, size - offset)
                if (count == -1) throw EOFException("Incomplete transfer record")
                if (count !in 1..(size - offset)) throw IOException("Invalid transfer read")
                offset += count
            }
            return bytes
        } catch (failure: Throwable) {
            bytes.fill(0)
            throw failure
        }
    }

    fun requireEnd(input: InputStream) {
        require(input.read() == -1) { "Source length changed" }
    }
}
