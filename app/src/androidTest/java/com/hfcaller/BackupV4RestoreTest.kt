package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.*
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class BackupV4RestoreTest {
    private val context=InstrumentationRegistry.getInstrumentation().targetContext
    private val local="a".repeat(64)
    private val peer=Peer("B","+12025550102","127.0.0.1","b".repeat(64))
    private val unlinked=Peer("C","+12025550103","127.0.0.1","c".repeat(64))
    private fun snapshot(store:ChatStore,mode:Int=3)=ByteArrayOutputStream().let{out->
        DataOutputStream(out).use{store.writeBackupV4(it,mode,local)};out.toByteArray()
    }
    private fun restore(store:ChatStore,bytes:ByteArray,pin:String=local){
        DataInputStream(ByteArrayInputStream(bytes)).use{store.restoreBackupV4(it,pin)}
    }
    @Test fun metadataMergesWithoutRestoringTrustOrPrivacyOptIns() {
        val names=List(4){"hfb4-${UUID.randomUUID()}"}
        try{
            ChatStore(context,names[0]).use{source->
                source.pair(peer);source.pair(unlinked)
                val message=source.queue(peer,DirectConnection.TEXT,"history".toByteArray())
                source.acknowledge(message)
                source.queue(unlinked,DirectConnection.TEXT,"old pending".toByteArray())
                source.pinMessage(message)
                source.saveDraft(peer.pin,"backup draft");source.setPinned(peer.pin,true)
                source.setArchived(peer.pin,true);source.setMessageMuted(peer.pin,true)
                source.setReadReceipts(peer.pin,true);source.setTyping(peer.pin,true)
                source.setBlocked(peer.pin,true)
                val call=CallRecord(UUID.randomUUID().toString(),peer.pin,true,CallKind.VIDEO,CallOutcome.ANSWERED,1,100)
                source.recordCall(call)
                val bytes=snapshot(source)
                ChatStore(context,names[1]).use{same->
                    same.pair(peer);same.saveDraft(peer.pin,"current draft");same.setPinned(peer.pin,false)
                    restore(same,bytes);restore(same,bytes)
                    assertEquals(listOf(peer.pin),same.peers().map{it.pin})
                    assertEquals("current draft",same.draft(peer.pin))
                    assertFalse(same.preferences(peer.pin).pinned)
                    assertTrue(same.preferences(peer.pin).blocked)
                    assertTrue(same.isMessageMuted(peer.pin))
                    assertEquals(message.id,same.pinnedMessage(peer.pin)?.id)
                    assertFalse(same.readReceiptsEnabled(peer.pin));assertFalse(same.typingEnabled(peer.pin))
                    assertEquals(listOf(call),same.callHistory())
                    same.pair(unlinked)
                    assertTrue(same.pending(unlinked.pin).isEmpty())
                    assertTrue(same.messages(unlinked.pin).single().historical)
                }
                ChatStore(context,names[2]).use{other->
                    restore(other,bytes,"d".repeat(64))
                    assertTrue(other.peers().isEmpty())
                    assertTrue(other.messages(peer.pin).all{it.historical})
                    assertFalse(other.preferences(peer.pin).blocked)
                    assertEquals("",other.draft(peer.pin));assertEquals(listOf(call),other.callHistory())
                }
                ChatStore(context,names[3]).use{invalid->
                    assertTrue(runCatching{restore(invalid,bytes+byteArrayOf(0))}.isFailure)
                    assertTrue(invalid.messages(peer.pin).isEmpty());assertTrue(invalid.callHistory().isEmpty())
                    restore(invalid,snapshot(source,1))
                    assertTrue(invalid.callHistory().isEmpty());assertEquals("",invalid.draft(peer.pin))
                }
            }
        }finally{names.forEach{context.deleteDatabase(it)}}
    }
}
