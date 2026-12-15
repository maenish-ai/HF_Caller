package com.hfcaller

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class ScreenShareDirectConnectionTest {
    @Test fun noCaptureBeforeAcceptedPinnedReceiverAndStopReleasesSource(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val sender="screen-sender-${UUID.randomUUID()}"
        val receiver="screen-receiver-${UUID.randomUUID()}"
        val port=ServerSocket(0).use{it.localPort}
        val worker=Executors.newSingleThreadExecutor()
        try{
            ChatStore(context,sender).use{aStore->ChatStore(context,receiver).use{bStore->
                val a=PeerIdentity(sender);val b=PeerIdentity(receiver)
                val peer=Peer("Receiver","+12025550114","127.0.0.1",b.pin)
                aStore.pair(peer);bStore.pair(Peer("Sender","+12025550115","127.0.0.1",a.pin))
                DirectConnection(a,aStore,port).use{client->DirectConnection(b,bStore,port).use{server->
                    client.setVideoForeground(true);server.setVideoForeground(true)
                    server.start();eventually{server.available.value==true}
                    val created=AtomicInteger();val closed=AtomicInteger()
                    val bitmap=Bitmap.createBitmap(32,32,Bitmap.Config.ARGB_8888)
                    val jpeg=try{bitmap.eraseColor(Color.RED);ByteArrayOutputStream().also{
                        check(bitmap.compress(Bitmap.CompressFormat.JPEG,70,it))
                    }.toByteArray()}finally{bitmap.recycle()}
                    fun start():java.util.concurrent.Future<*> {
                        val grant=requireNotNull(client.prepareScreenShare(peer.pin))
                        return worker.submit{
                            client.runOutgoingScreenShare(peer.pin,grant.id,{true}){allowed->
                                check(allowed());created.incrementAndGet()
                                object:ScreenFrameSource{
                                    @Volatile private var active=true
                                    override val running get()=active
                                    override fun takeFrame()=if(active)jpeg.copyOf()else null
                                    override fun close(){if(active){active=false;closed.incrementAndGet()}}
                                }
                            }
                        }
                    }
                    val declined=start()
                    eventually{server.screenShare.view.value?.lease?.outgoing==false}
                    assertEquals(0,created.get())
                    server.screenShare.answer(requireNotNull(server.screenShare.view.value).lease,false)
                    declined.get(20,TimeUnit.SECONDS)
                    assertEquals(0,created.get());assertNull(server.screenShare.frame.value)
                    eventually{server.screenShare.view.value==null}
                    val accepted=start()
                    eventually{server.screenShare.view.value?.lease?.outgoing==false}
                    assertEquals(0,created.get())
                    server.screenShare.answer(requireNotNull(server.screenShare.view.value).lease,true)
                    eventually{server.screenShare.frame.value?.contentEquals(jpeg)==true}
                    assertEquals(1,created.get())
                    server.setVideoForeground(false)
                    accepted.get(20,TimeUnit.SECONDS)
                    assertEquals(1,closed.get());assertNull(server.screenShare.frame.value)
                    assertNull(client.screenShare.view.value);assertNull(server.screenShare.view.value)
                    aStore.setBlocked(peer.pin,true)
                    assertNull(client.prepareScreenShare(peer.pin))
                }}
            }}
        }finally{
            worker.shutdownNow()
            context.deleteDatabase(sender);context.deleteDatabase(receiver)
            KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(sender);deleteEntry(receiver)}
        }
    }
    private fun eventually(predicate:()->Boolean){
        repeat(200){if(predicate())return;Thread.sleep(100)}
        error("Expected screen-sharing state did not arrive")
    }
}
