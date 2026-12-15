package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SharedExpiryStoreTest {
    private val context=InstrumentationRegistry.getInstrumentation().targetContext
    private val a=Peer("A","+12025550101","127.0.0.1","a".repeat(64))
    private val b=Peer("B","+12025550102","127.0.0.1","b".repeat(64))

    private fun deadline(store:ChatStore,pin:String,outgoing:Boolean,id:String):Long? =
        store.readableDatabase.rawQuery("SELECT expires FROM message_expiry WHERE peer=? AND outgoing=? AND id=?",
            arrayOf(pin,if(outgoing)"1" else "0",id)).use{if(it.moveToFirst())it.getLong(0)else null}

    @Test fun exactOriginalConsentAndReplaySafetyAcrossTwoStores(){
        val sa="expiry-a-"+UUID.randomUUID()
        val sb="expiry-b-"+UUID.randomUUID()
        try{
            ChatStore(context,sa).use{sender->
                ChatStore(context,sb).use{receiver->
                    sender.pair(b);receiver.pair(a)
                    val message=sender.queue(b,DirectConnection.TEXT,"timed original".toByteArray())
                    assertTrue(runCatching{sender.prepareSharedExpiry(message,7)}.isFailure)
                    receiver.receive(a.pin,message.id,message.kind,message.bytes)
                    sender.acknowledge(message)
                    val delivered=sender.messages(b.pin).single()
                    val request=sender.prepareSharedExpiry(delivered,7)
                    assertFalse(receiver.applySharedExpiry(a.pin,false,request))
                    assertNull(deadline(receiver,a.pin,false,message.id))
                    receiver.setSharedExpiry(a.pin,true)
                    assertFalse(receiver.applySharedExpiry(a.pin,false,request.copy(originalHash="0".repeat(64))))
                    assertFalse(receiver.applySharedExpiry(a.pin,false,request.copy(kind=2)))
                    assertTrue(receiver.applySharedExpiry(a.pin,false,request))
                    val original=deadline(receiver,a.pin,false,message.id)
                    assertNotNull(original)
                    assertTrue(receiver.applySharedExpiry(a.pin,false,request))
                    assertEquals(original,deadline(receiver,a.pin,false,message.id))
                    assertFalse(receiver.applySharedExpiry(a.pin,false,request.copy(days=1)))
                    assertTrue(sender.applySharedExpiry(b.pin,true,request))
                    assertNotNull(deadline(sender,b.pin,true,message.id))
                    receiver.setRetentionDays(a.pin,0)
                    assertNull(deadline(receiver,a.pin,false,message.id))
                    assertFalse(receiver.applySharedExpiry(a.pin,false,request))
                    assertNull(deadline(receiver,a.pin,false,message.id))
                    receiver.setSharedExpiry(a.pin,false)
                    assertFalse(receiver.sharedExpiryEnabled(a.pin))
                    receiver.setSharedExpiry(a.pin,true)
                    receiver.setBlocked(a.pin,true)
                    assertFalse(receiver.sharedExpiryEnabled(a.pin))
                    receiver.setBlocked(a.pin,false)
                    receiver.setSharedExpiry(a.pin,true)
                    receiver.unlink(a.number)
                    assertFalse(receiver.sharedExpiryEnabled(a.pin))
                    receiver.pair(a)
                    assertFalse(receiver.applySharedExpiry(a.pin,false,request))
                    assertEquals(1,sender.expireDue(Long.MAX_VALUE))
                    assertTrue(sender.messages(b.pin).isEmpty())
                }
            }
        }finally{context.deleteDatabase(sa);context.deleteDatabase(sb)}
    }

    @Test fun versionElevenUpgradePreservesOriginalAndDefaultsToNoConsent(){
        val name="expiry-upgrade-"+UUID.randomUUID()
        try{
            ChatStore(context,name).use{store->
                store.pair(b)
                store.queue(b,DirectConnection.TEXT,"keep".toByteArray())
                val db=store.writableDatabase
                listOf("shared_expiry_unlink","shared_expiry_block","shared_expiry_remove_receipt")
                    .forEach{db.execSQL("DROP TRIGGER "+it)}
                db.execSQL("DROP TABLE shared_expiry_receipts")
                db.execSQL("DROP TABLE shared_expiry_opt_in")
                db.version=11
            }
            ChatStore(context,name).use{store->
                assertEquals(13,store.readableDatabase.version)
                assertEquals("keep",store.pending(b.pin).single().bytes.toString(Charsets.UTF_8))
                assertFalse(store.sharedExpiryEnabled(b.pin))
                store.setSharedExpiry(b.pin,true)
                assertTrue(store.sharedExpiryEnabled(b.pin))
            }
        }finally{context.deleteDatabase(name)}
    }
}
