package com.hfcaller

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.nio.ByteBuffer

/** New chat exports use HFB6; previous HFB1–5 files remain readable. The inner
 * HFB6 record schema is HFB5. Only pass a transactional restore parser which
 * verifies EOF before committing. Do not use this API for arbitrary consumers. */
internal object ChatBackupEnvelope {
    const val MAX_ENCRYPTED_BYTES=SegmentedBackup.MAX_ENCRYPTED
    fun write(output:OutputStream,password:CharArray,records:(DataOutputStream)->Unit)=
        SegmentedBackup.write(output,password,records)

    fun restore(source:InputStream,password:CharArray,records:(Int,DataInputStream)->Unit){
        PushbackInputStream(source,4).use{input->
            val magic=ByteArray(4)
            DataInputStream(input).readFully(magic)
            input.unread(magic)
            if(ByteBuffer.wrap(magic).int==SegmentedBackup.MAGIC)
                SegmentedBackup.readTransactional(input,password){records(5,it)}
            else BackupCodec.readVersioned(input,password,records)
        }
    }
}
