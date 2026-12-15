package com.hfcaller

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream

class ExactTransferInputTest {
    @Test fun partialReadsAndExactEnd() {
        for (n in 1..128) {
            val bytes = ByteArray(n) { it.toByte() }
            val input = object : ByteArrayInputStream(bytes) {
                override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(3,len))
            }
            assertArrayEquals(bytes, ExactTransferInput.read(input,n,128))
            ExactTransferInput.requireEnd(input)
            assertTrue(runCatching {
                ExactTransferInput.read(ByteArrayInputStream(bytes),n+1,129)
            }.exceptionOrNull() is EOFException)
            assertTrue(runCatching {
                ExactTransferInput.requireEnd(ByteArrayInputStream(bytes))
            }.isFailure)
        }
    }

    @Test fun malformedProgressFailsWithoutLooping() {
        for (bad in listOf(0,-2,129)) {
            val input = object : InputStream() {
                override fun read() = -1
                override fun read(b: ByteArray,off: Int,len: Int) = bad
            }
            assertTrue(runCatching { ExactTransferInput.read(input,128,128) }.exceptionOrNull() is IOException)
        }
        for (n in listOf(-1,0,129)) assertTrue(runCatching {
            ExactTransferInput.read(ByteArrayInputStream(byteArrayOf()),n,128)
        }.isFailure)
    }

    @Test fun partialPlaintextIsClearedAfterFailure() {
        var captured: ByteArray? = null
        val input = object : InputStream() {
            override fun read() = -1
            override fun read(b: ByteArray,off: Int,len: Int): Int {
                captured = b
                if (off != 0) throw IOException("fixture")
                b[0] = 77
                return 1
            }
        }
        assertTrue(runCatching { ExactTransferInput.read(input,4,4) }.isFailure)
        assertArrayEquals(ByteArray(4),captured)
    }
}
