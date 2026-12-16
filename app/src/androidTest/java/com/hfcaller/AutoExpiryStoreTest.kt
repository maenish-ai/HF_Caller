package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AutoExpiryStoreTest {
    private val context=InstrumentationRegistry.getInstrumentation().targetContext
    private val a=Peer("A","+12025550101","127.0.0.1","a".repeat(64))
    private val b=Peer("B","+12025550102","127.0.0.1","b".repeat(64))

    @Test fun capturedDurationAndOneDurableClaimAfterDelivery(){
        val name="auto-expiry-"+UUID.randomUUID()
        val receiverName="auto-expiry-receiver-"+UUID.randomUUID()
        try {
            ChatStore(context,name).use{sender->
                ChatStore(context,receiverName).use{receiver->
                    sender.pair(b);receiver.pair(a)
                    val old=sender.queue(b,DirectConnection.TEXT,"old".toByteArray())
                    assertNull(sender.autoExpiryStatus(b.pin,old.id))
                    sender.setAutoExpiryDays(b.pin,7)
                    val first=sender.queue(b,DirectConnection.TEXT,"first".toByteArray())
                    sender.setAutoExpiryDays(b.pin,30)
                    val second=sender.queue(b,DirectConnection.TEXT,"second".toByteArray())
                    assertEquals(AutoExpiryStatus(7,AutoExpiryState.WAITING),sender.autoExpiryStatus(b.pin,first.id))
                    assertEquals(AutoExpiryStatus(30,AutoExpiryState.WAITING),sender.autoExpiryStatus(b.pin,second.id))
                    assertNull(sender.claimAutoExpiry(b.pin))
                    receiver.receive(a.pin,first.id,first.kind,first.bytes)
                    sender.acknowledge(first)
                    assertEquals(setOf(b.pin),sender.pendingAutoExpiryPins())
                    val request=requireNotNull(sender.claimAutoExpiry(b.pin))
                    assertEquals(first.id,request.id)
                    assertEquals(7,request.days)
                    assertNull(sender.claimAutoExpiry(b.pin))
                    assertFalse(receiver.applySharedExpiry(a.pin,false,request))
                    assertEquals(AutoExpiryState.DECLINED,sender.finishAutoExpiry(b.pin,request,false))
                    assertEquals(AutoExpiryState.DECLINED,sender.autoExpiryStatus(b.pin,first.id)?.state)
                    receiver.setSharedExpiry(a.pin,true)
                    assertTrue(receiver.applySharedExpiry(a.pin,false,request))
                    assertTrue(sender.confirmManualExpiry(b.pin,request))
                    assertEquals(AutoExpiryState.CONFIRMED,sender.autoExpiryStatus(b.pin,first.id)?.state)
                    receiver.receive(a.pin,second.id,second.kind,second.bytes)
                    sender.acknowledge(second)
                    val other=requireNotNull(sender.claimAutoExpiry(b.pin))
                    assertTrue(receiver.applySharedExpiry(a.pin,false,other))
                    assertEquals(AutoExpiryState.CONFIRMED,sender.finishAutoExpiry(b.pin,other,true))
                    assertEquals(AutoExpiryState.CONFIRMED,sender.autoExpiryStatus(b.pin,second.id)?.state)
                    assertEquals(emptySet<String>(),sender.pendingAutoExpiryPins())
                    sender.setRetentionDays(b.pin,0)
                    assertEquals(0,sender.autoExpiryDays(b.pin))
                    assertEquals(AutoExpiryState.UNCONFIRMED,sender.autoExpiryStatus(b.pin,second.id)?.state)
                    assertFalse(sender.confirmManualExpiry(b.pin,other))
                    assertEquals(0,sender.expireDue(Long.MAX_VALUE))
                }
            }
        }finally{context.deleteDatabase(name);context.deleteDatabase(receiverName)}
    }

    @Test fun interruptedClaimCannotBeResentAndOptOutCancelsWaiting(){
        val name="auto-expiry-restart-"+UUID.randomUUID()
        var firstId=""
        var secondId=""
        try{
            ChatStore(context,name).use{store->
                store.pair(b);store.setAutoExpiryDays(b.pin,1)
                val first=store.queue(b,DirectConnection.TEXT,"first".toByteArray())
                val second=store.queue(b,DirectConnection.TEXT,"second".toByteArray())
                firstId=first.id;secondId=second.id
                store.acknowledge(first)
                assertEquals(firstId,store.claimAutoExpiry(b.pin)?.id)
            }
            ChatStore(context,name).use{store->
                assertNull(store.claimAutoExpiry(b.pin))
                assertEquals(AutoExpiryState.UNCONFIRMED,store.autoExpiryStatus(b.pin,firstId)?.state)
                store.setAutoExpiryDays(b.pin,0)
                assertEquals(AutoExpiryState.CANCELLED,store.autoExpiryStatus(b.pin,secondId)?.state)
                store.setAutoExpiryDays(b.pin,7)
                assertNull(store.claimAutoExpiry(b.pin))
                store.setBlocked(b.pin,true)
                assertEquals(0,store.autoExpiryDays(b.pin))
                store.setBlocked(b.pin,false);store.setAutoExpiryDays(b.pin,7)
                val blocked=store.queue(b,DirectConnection.TEXT,"blocked pending".toByteArray())
                store.setBlocked(b.pin,true)
                assertEquals(AutoExpiryState.CANCELLED,store.autoExpiryStatus(b.pin,blocked.id)?.state)
                assertEquals(0,store.autoExpiryDays(b.pin))
                store.setBlocked(b.pin,false);store.setAutoExpiryDays(b.pin,7)
                val removed=store.queue(b,DirectConnection.TEXT,"locally removed".toByteArray())
                store.deleteLocal(removed)
                assertNull(store.autoExpiryStatus(b.pin,removed.id))
                val unlinked=store.queue(b,DirectConnection.TEXT,"unlinked pending".toByteArray())
                store.unlink(b.number)
                assertEquals(AutoExpiryState.CANCELLED,store.autoExpiryStatus(b.pin,unlinked.id)?.state)
                assertEquals(0,store.autoExpiryDays(b.pin))
            }
        }finally{context.deleteDatabase(name)}
    }

    @Test fun versionTwelveUpgradeKeepsPendingMessagesAndDoesNotInventConsent(){
        val name="auto-expiry-upgrade-"+UUID.randomUUID()
        try {
            ChatStore(context,name).use{store->
                store.pair(b);store.queue(b,DirectConnection.TEXT,"preserved".toByteArray())
                val db=store.writableDatabase
                listOf("auto_expiry_remove_message","auto_expiry_stop_mode","auto_expiry_unlink","auto_expiry_block")
                    .forEach{db.execSQL("DROP TRIGGER "+it)}
                db.execSQL("DROP TABLE auto_expiry_queue")
                db.execSQL("DROP TABLE auto_expiry_mode")
                db.version=12
            }
            ChatStore(context,name).use{store->
                assertEquals(13,store.readableDatabase.version)
                listOf("auto_expiry_waiting","auto_expiry_peer_waiting","messages_auto_expiry_due").forEach{index->
                    assertTrue(store.readableDatabase.rawQuery(
                        "SELECT 1 FROM sqlite_master WHERE type='index' AND name=?",arrayOf(index)).use{it.moveToFirst()})
                }
                val message=store.pending(b.pin).single()
                assertEquals("preserved",message.bytes.toString(Charsets.UTF_8))
                assertEquals(0,store.autoExpiryDays(b.pin))
                assertNull(store.autoExpiryStatus(b.pin,message.id))
            }
        }finally{context.deleteDatabase(name)}
    }
    @Test fun anOlderUndeliveredMessageDoesNotBlockALaterDeliveredCandidate(){
        val name="auto-expiry-order-"+UUID.randomUUID()
        try{
            ChatStore(context,name).use{store->
                store.pair(b);store.setAutoExpiryDays(b.pin,7)
                val earlier=store.queue(b,DirectConnection.TEXT,"earlier pending".toByteArray())
                val later=store.queue(b,DirectConnection.TEXT,"later delivered".toByteArray())
                store.acknowledge(later)
                val request=requireNotNull(store.claimAutoExpiry(b.pin))
                assertEquals(later.id,request.id)
                assertEquals(AutoExpiryState.WAITING,store.autoExpiryStatus(b.pin,earlier.id)?.state)
                assertEquals(AutoExpiryState.UNCONFIRMED,store.autoExpiryStatus(b.pin,later.id)?.state)
            }
        }finally{context.deleteDatabase(name)}
    }

}
