package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.security.KeyStore
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LargeFileDirectConnectionTest {
    @Test fun offerAcceptanceAndTransferOverPinnedTls() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val a="file-a-${UUID.randomUUID()}";val b="file-b-${UUID.randomUUID()}"
        val names=listOf(a,b,"$a-send","$a-recv","$b-send","$b-recv")
        val port=ServerSocket(0).use{it.localPort}
        try {
            val ia=PeerIdentity(a);val ib=PeerIdentity(b)
            ChatStore(context,a).use{ca->ChatStore(context,b).use{cb->
                ca.pair(Peer("B","+12025550114","127.0.0.1",ib.pin))
                cb.pair(Peer("A","+12025550115","127.0.0.1",ia.pin))
                LargeFileSendStore(context,ia.pin,{it==ib.pin},names[2]).use{sa->
                LargeFileReceiveStore(context,ia.pin,{it==ib.pin},names[3]).use{ra->
                LargeFileSendStore(context,ib.pin,{it==ia.pin},names[4]).use{sb->
                LargeFileReceiveStore(context,ib.pin,{it==ia.pin},names[5]).use{rb->
                    val fa=LargeFileRuntime(sa,ra);val fb=LargeFileRuntime(sb,rb)
                    val bytes=ByteArray(LargeFileCodec.CHUNK_SIZE+7){(it%251).toByte()}
                    val m=sa.stage(ByteArrayInputStream(bytes),bytes.size.toLong(),"file.bin",null,ib.pin)
                    DirectConnection(ib,cb,port,files=fb).use{receiver->
                        receiver.start();eventually{receiver.available.value==true}
                        DirectConnection(ia,ca,port,files=fa).use{sender->
                            sender.sendLargeFile(ib.pin,m.transferId)
                            eventually{rb.progress(ia.pin,m.transferId)?.state==FileReceiveState.OFFERED && !fa.active(ib.pin,m.transferId)}
                            assertTrue(rb.progress(ia.pin,m.transferId)!!.received.isEmpty())
                            rb.accept(m)
                            sender.sendLargeFile(ib.pin,m.transferId)
                            eventually{sa.progress(ib.pin,m.transferId)?.state==FileSendState.COMPLETE && !fa.active(ib.pin,m.transferId)}
                            assertEquals(FileReceiveState.COMPLETE,rb.progress(ia.pin,m.transferId)!!.state)
                            val output=ByteArrayOutputStream();rb.export(ia.pin,m.transferId,output)
                            assertArrayEquals(bytes,output.toByteArray())
                            val cancelled=sa.stage(ByteArrayInputStream(bytes),bytes.size.toLong(),"cancel.bin",null,ib.pin)
                            sender.sendLargeFile(ib.pin,cancelled.transferId)
                            eventually{rb.progress(ia.pin,cancelled.transferId)?.state==FileReceiveState.OFFERED && !fa.active(ib.pin,cancelled.transferId)}
                            sa.cancel(ib.pin,cancelled.transferId)
                            assertFalse(sa.progress(ib.pin,cancelled.transferId)!!.remoteCancelConfirmed)
                            sender.cancelRemoteLargeFile(ib.pin,cancelled.transferId)
                            eventually{sa.progress(ib.pin,cancelled.transferId)?.remoteCancelConfirmed==true && !fa.active(ib.pin,cancelled.transferId)}
                            assertEquals(FileReceiveState.CANCELLED,rb.progress(ia.pin,cancelled.transferId)!!.state)
                            assertTrue(rb.progress(ia.pin,cancelled.transferId)!!.received.isEmpty())
                        }
                    }
                }}}}
            }}
        }finally{
            names.forEach{context.deleteDatabase(it)}
            KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(a);deleteEntry(b)}
        }
    }
    private fun eventually(condition:()->Boolean){
        repeat(250){if(condition())return;Thread.sleep(100)}
        throw AssertionError("Expected file transfer state did not arrive")
    }
}
