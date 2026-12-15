package com.hfcaller
import org.junit.Assert.*
import org.junit.Test
import java.io.*

class BackupV3CodecTest {
    @Test fun versionIsAuthenticatedAndDispatchedOnlyAfterVerification(){
        val phrase="test only long recovery phrase".toCharArray()
        val encoded=ByteArrayOutputStream().let{out->
            BackupCodec.write(out,phrase,3){it.writeUTF("مرحبا")};out.toByteArray()
        }
        BackupCodec.readVersioned(ByteArrayInputStream(encoded),phrase){version,stream->
            assertEquals(3,version);assertEquals("مرحبا",stream.readUTF())
        }
        val wrong=encoded.copyOf().apply{this[3]=0x32}
        var entered=false
        assertTrue(runCatching{BackupCodec.readVersioned(ByteArrayInputStream(wrong),phrase){_,_->entered=true}}.isFailure)
        assertFalse(entered)
    }
}
