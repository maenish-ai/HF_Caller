package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PendingOriginalTest {
    @Test fun reviewedPendingContentStopsBeingEligibleAfterBlockAckOrDelete(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val name="pending-original-${UUID.randomUUID()}"
        val peer=Peer("Peer","+12025550123","127.0.0.1","a".repeat(64))
        try{
            ChatStore(context,name).use{store->
                store.pair(peer)
                val first=store.queue(peer,DirectConnection.TEXT,"first".toByteArray())
                assertArrayEquals(first.bytes,store.pendingOriginal(peer.pin,first.id,first.kind))
                store.setBlocked(peer.pin,true)
                assertNull(store.pendingOriginal(peer.pin,first.id,first.kind))
                store.setBlocked(peer.pin,false)
                store.acknowledge(first)
                assertNull(store.pendingOriginal(peer.pin,first.id,first.kind))
                val second=store.queue(peer,DirectConnection.TEXT,"second".toByteArray())
                store.deleteLocal(second)
                assertNull(store.pendingOriginal(peer.pin,second.id,second.kind))
                assertNull(store.pendingOriginal(peer.pin,first.id,DirectConnection.FILE))
            }
        }finally{context.deleteDatabase(name)}
    }
}
