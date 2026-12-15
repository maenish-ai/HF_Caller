package com.hfcaller

import java.io.File
import java.io.OutputStream
import java.io.InputStream

/** Stage encrypted bytes privately before opening an external destination. */
internal object BackupExport {
    fun <T> staged(directory: File, maximum: Long, produce: (OutputStream) -> Unit,
                   publish: (Long, InputStream) -> T): T {
        require(maximum > 0 && directory.isDirectory)
        val file = File.createTempFile("hfc-export-", ".encrypted", directory)
        try {
            file.outputStream().use { raw ->
                val bounded = object : OutputStream() {
                    private var remaining = maximum
                    override fun write(b: Int) {
                        require(remaining > 0)
                        raw.write(b); remaining--
                    }
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        require(off >= 0 && len >= 0 && off <= b.size && len <= b.size - off)
                        require(len.toLong() <= remaining)
                        raw.write(b, off, len); remaining -= len.toLong()
                    }
                    override fun flush() = raw.flush()
                }
                produce(bounded)
                raw.flush()
            }
            val length = file.length()
            require(length in 1..maximum)
            return file.inputStream().use { publish(length, it) }
        } finally {
            file.delete()
        }
    }
}
