package com.hfcaller

import org.junit.Assert.*
import org.junit.Test
import java.io.*

class ChatBackupEnvelopeTest {
    @Test fun acceptsOldAndNewEnvelopeWithoutChangingRecordVersion(){
        val password="test recovery phrase".toCharArray()
        for(v in 1..6){
            val bytes=ByteArrayOutputStream().also{out->
                if(v==6)ChatBackupEnvelope.write(out,password){it.writeUTF("history")}
                else BackupCodec.write(out,password,v){it.writeUTF("history")}
            }.toByteArray()
            ChatBackupEnvelope.restore(ByteArrayInputStream(bytes),password){version,data->
                assertEquals(minOf(v,5),version)
                assertEquals("history",data.readUTF())
                assertEquals(-1,data.read())
            }
        }
    }
}
