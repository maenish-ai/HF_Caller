package com.hfcaller

import org.junit.Assert.*
import org.junit.Test
import java.io.*

class BackupStreamingTest {
    @Test fun stagedHfb4IsReadableAndAuthenticationPrecedesParsing(){
        val phrase="a test recovery phrase".toCharArray()
        val data=ByteArray(8193){(it%251).toByte()}
        val out=ByteArrayOutputStream()
        BackupCodec.writeStaged(out,phrase){it.write(data)}
        BackupCodec.readVersioned(ByteArrayInputStream(out.toByteArray()),phrase){v,input->
            assertEquals(4,v);assertArrayEquals(data,input.readBytes())
        }
        val broken=out.toByteArray().also{it[it.lastIndex]=(it.last().toInt() xor 1).toByte()}
        var parsed=false
        assertTrue(runCatching{BackupCodec.readVersioned(ByteArrayInputStream(broken),phrase){_,_->parsed=true}}.isFailure)
        assertFalse(parsed)
    }
    @Test fun producerFailureCannotCreateAuthenticatedBackup(){
        val phrase="test recovery phrase".toCharArray()
        val out=ByteArrayOutputStream()
        assertTrue(runCatching{BackupCodec.writeStaged(out,phrase){it.write(ByteArray(8192));error("failed")}}.isFailure)
        assertTrue(runCatching{BackupCodec.read(ByteArrayInputStream(out.toByteArray()),phrase){error("unexpected parser")}}.isFailure)
    }
}
