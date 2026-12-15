package com.hfcaller
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.*
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class BackupV5RestoreTest {
    @Test fun importedPendingContentDoesNotBecomeANewOutboundInstruction(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val local="a".repeat(64)
        val peer=Peer("B","+12025550102","127.0.0.1","b".repeat(64))
        val names=List(2){"hfb5-no-replay-${UUID.randomUUID()}"}
        try{
            ChatStore(context,names[0]).use{source->
                source.pair(peer)
                val pending=source.queue(peer,DirectConnection.TEXT,"old queued".toByteArray())
                val edited=source.queue(peer,DirectConnection.TEXT,"old original".toByteArray())
                source.acknowledge(edited)
                source.queueMutation(source.messages(peer.pin).single{it.id==edited.id},local,MessageMutation.EDIT,"old edit")
                source.setBlocked(peer.pin,true)
                val bytes=ByteArrayOutputStream().also{out->DataOutputStream(out).use{source.writeBackupV5(it,3,local)}}.toByteArray()
                ChatStore(context,names[1]).use{target->
                    target.pair(peer)
                    val current=target.queue(peer,DirectConnection.TEXT,"current queued".toByteArray())
                    repeat(2){DataInputStream(ByteArrayInputStream(bytes)).use{target.restoreBackupV5(it,local)}}
                    assertTrue(target.preferences(peer.pin).blocked)
                    target.setBlocked(peer.pin,false)
                    assertEquals(listOf(current.id),target.pending(peer.pin).map{it.id})
                    assertTrue(target.messages(peer.pin).single{it.id==pending.id}.historical)
                    assertTrue(target.pendingMutations(peer.pin,local).isEmpty())
                    assertEquals("old edit",target.messages(peer.pin).single{it.id==edited.id}.bytes.toString(Charsets.UTF_8))
                }
            }
        }finally{names.forEach{context.deleteDatabase(it)}}
    }

    @Test fun preservesEarlierExpiryAndAcknowledgedSignalsWithoutOptInOrReplay(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val local="a".repeat(64)
        val peer=Peer("B","+12025550102","127.0.0.1","b".repeat(64))
        val names=List(2){"hfb5-${UUID.randomUUID()}"}
        try{
            ChatStore(context,names[0]).use{source->
                source.pair(peer);source.setRetentionDays(peer.pin,1)
                val original=source.queue(peer,DirectConnection.TEXT,"retained".toByteArray());source.acknowledge(original)
                val expired=source.queue(peer,DirectConnection.TEXT,"expired".toByteArray());source.acknowledge(expired)
                source.queueMutation(source.messages(peer.pin).single{it.id==expired.id},local,MessageMutation.EDIT,"edited expired")
                val edit=source.pendingMutations(peer.pin,local).single()
                source.acknowledgeMutation(peer.pin,edit.first,MessageMutationCodec.digest(edit.second))
                source.writableDatabase.execSQL("UPDATE message_expiry SET expires=1 WHERE id=?",arrayOf(expired.id))
                source.queueSignal(original,local,MessageSignalCodec.REACTION,"👍")
                source.acknowledgeSignal(peer.pin,local,source.pendingSignals(peer.pin,local).single())
                val bytes=ByteArrayOutputStream().also{out->DataOutputStream(out).use{source.writeBackupV5(it,3,local)}}.toByteArray()
                ChatStore(context,names[1]).use{target->
                    target.pair(peer)
                    repeat(2){DataInputStream(ByteArrayInputStream(bytes)).use{target.restoreBackupV5(it,local)}}
                    assertEquals(original.id,target.messages(peer.pin).single().id)
                    assertEquals("👍",target.signals(target.messages(peer.pin).single(),local).single().second.value)
                    assertTrue(target.pendingSignals(peer.pin,local).isEmpty())
                    assertEquals(0,target.retentionDays(peer.pin))
                    assertEquals(1,target.expireDue(Long.MAX_VALUE))
                    assertTrue(target.messages(peer.pin).isEmpty())
                }
            }
        }finally{names.forEach{context.deleteDatabase(it)}}
    }
}
