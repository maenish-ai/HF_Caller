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
                var failed=false
                fun checked(write:()->Unit){
                    check(!failed)
                    try{write()}catch(t:Throwable){failed=true;throw t}
                }
                val bounded = object : OutputStream() {
                    private var remaining = maximum
                    override fun write(b: Int)=checked {
                        require(remaining > 0)
                        raw.write(b); remaining--
                    }
                    override fun write(b: ByteArray, off: Int, len: Int)=checked {
                        require(off >= 0 && len >= 0 && off <= b.size && len <= b.size - off)
                        require(len.toLong() <= remaining)
                        raw.write(b, off, len); remaining -= len.toLong()
                    }
                    override fun flush()=checked{raw.flush()}
                }
                produce(bounded)
                check(!failed){"Encrypted stage failed"}
                raw.flush()
            }
            val length = file.length()
            require(length in 1..maximum)
            return file.inputStream().use { publish(length, it) }
        } finally {
            file.delete()
        }
    }

    /** Copy precisely the reviewed encrypted length; never report truncated or extra bytes as saved. */
    fun copyExact(source:InputStream,destination:OutputStream,length:Long){
        require(length>0)
        val buffer=ByteArray(8192)
        var remaining=length
        while(remaining>0){
            val requested=minOf(remaining,buffer.size.toLong()).toInt()
            val count=source.read(buffer,0,requested)
            require(count in 1..requested)
            destination.write(buffer,0,count)
            remaining-=count
        }
        require(source.read()==-1)
        destination.flush()
    }
}
