package com.hfcaller
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LocalRetentionTest {
    @Test fun expiresDeliveredOnlyAndSuppressesReplay(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val name="retention-${UUID.randomUUID()}"
        val peer=Peer("B","+12025550102","127.0.0.1","b".repeat(64))
        try{
            ChatStore(context,name).use{store->
                store.pair(peer);store.setRetentionDays(peer.pin,1)
                val pending=store.queue(peer,DirectConnection.TEXT,"pending".toByteArray())
                val id=UUID.randomUUID().toString();val bytes="incoming".toByteArray()
                store.receive(peer.pin,id,DirectConnection.TEXT,bytes)
                val future=System.currentTimeMillis()+2*86_400_000L
                assertEquals(1,store.expireDue(future))
                assertEquals(pending.id,store.pending(peer.pin).single().id)
                store.receive(peer.pin,id,DirectConnection.TEXT,bytes)
                assertEquals(1,store.messages(peer.pin).size)
                store.acknowledge(pending)
                assertEquals(1,store.expireDue(future))
                assertTrue(store.messages(peer.pin).isEmpty())
                val saved=store.queue(peer,DirectConnection.TEXT,"keep".toByteArray())
                store.acknowledge(saved);store.setRetentionDays(peer.pin,0)
                assertEquals(0,store.expireDue(future))
                assertEquals(saved.id,store.messages(peer.pin).single().id)
            }
        }finally{context.deleteDatabase(name)}
    }
}
