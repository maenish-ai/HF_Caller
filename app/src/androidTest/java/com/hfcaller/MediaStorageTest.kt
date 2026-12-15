package com.hfcaller
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class MediaStorageTest {
    @Test fun galleryDoesNotDeletePendingOrOtherPeerMedia(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val name="media-"+UUID.randomUUID()
        val a=Peer("A","+12025550101","127.0.0.1","a".repeat(64))
        val b=Peer("B","+12025550102","127.0.0.1","b".repeat(64))
        try{ChatStore(context,name).use{store->
            store.pair(a);store.pair(b)
            val pending=store.queue(a,DirectConnection.IMAGE,byteArrayOf(1,2,3))
            val delivered=store.queue(a,DirectConnection.IMAGE,byteArrayOf(4,5))
            store.acknowledge(delivered)
            store.queue(b,DirectConnection.IMAGE,byteArrayOf(6))
            assertEquals(6L,store.storageUsage().bytes)
            assertEquals(4L,store.storageUsage().queuedBytes)
            assertEquals(2,store.mediaPage(a.pin).size)
            assertTrue(runCatching{store.deleteDeliveredMedia(pending)}.isFailure)
            store.deleteDeliveredMedia(delivered)
            assertEquals(pending.id,store.mediaPage(a.pin).single().id)
            assertEquals(1,store.mediaPage(b.pin).size)
            assertEquals(4L,store.storageUsage().bytes)
        }}finally{context.deleteDatabase(name)}
    }
}
