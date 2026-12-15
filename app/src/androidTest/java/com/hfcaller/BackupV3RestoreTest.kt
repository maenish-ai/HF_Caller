package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.*
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class BackupV3RestoreTest {
    private val context=InstrumentationRegistry.getInstrumentation().targetContext
    private val local="a".repeat(64)
    private val migrated="c".repeat(64)
    private val peer=Peer("B","+12025550102","127.0.0.1","b".repeat(64))
    private fun snapshot(store:ChatStore,pin:String):ByteArray=ByteArrayOutputStream().let{out->
        DataOutputStream(out).use{store.writeBackupV3(it,3,pin)}
        out.toByteArray()
    }
    private fun restore(store:ChatStore,pin:String,bytes:ByteArray){
        DataInputStream(ByteArrayInputStream(bytes)).use{store.restoreBackupV3(it,pin)}
    }
    @Test fun preservesEditsAndDeletionAndNeverRequeuesMigratedHistory(){
        val names=List(3){"backup-v3-${UUID.randomUUID()}"}
        try {
            ChatStore(context,names[0]).use{source->
                source.pair(peer)
                val edit=source.queue(peer,DirectConnection.TEXT,"original".toByteArray())
                source.acknowledge(edit)
                val delivered=source.messages(peer.pin).single()
                source.queueMutation(delivered,local,MessageMutation.EDIT,"updated")
                val editFrame=source.pendingMutations(peer.pin,local).single().second
                source.acknowledgeMutation(peer.pin,edit.id,MessageMutationCodec.digest(editFrame))
                val removed=source.queue(peer,DirectConnection.TEXT,"deleted".toByteArray())
                source.acknowledge(removed)
                source.queueMutation(source.messages(peer.pin).single{it.id==removed.id},local,MessageMutation.DELETE)
                val pending=source.queue(peer,DirectConnection.TEXT,"pending".toByteArray())
                val bytes=snapshot(source,local)
                ChatStore(context,names[1]).use{same->
                    restore(same,local,bytes);restore(same,local,bytes)
                    assertEquals(peer.pin,same.peers().single().pin)
                    assertEquals("updated",same.messages(peer.pin).single{it.id==edit.id}.bytes.toString(Charsets.UTF_8))
                    assertFalse(same.messages(peer.pin).any{it.id==removed.id})
                    assertEquals(pending.id,same.pending(peer.pin).single().id)
                    assertEquals(removed.id,same.pendingMutations(peer.pin,local).single().first)
                }
                ChatStore(context,names[2]).use{other->
                    restore(other,migrated,bytes);restore(other,migrated,bytes)
                    assertTrue(other.peers().isEmpty())
                    assertTrue(other.pending(peer.pin).isEmpty())
                    assertTrue(other.messages(peer.pin).all{it.historical})
                    assertEquals("updated",other.messages(peer.pin).single{it.id==edit.id}.bytes.toString(Charsets.UTF_8))
                    other.pair(peer)
                    assertTrue(other.pending(peer.pin).isEmpty())
                    assertTrue(other.pendingMutations(peer.pin,migrated).isEmpty())
                    assertTrue(runCatching{other.queueMutation(other.messages(peer.pin).single{it.id==edit.id},migrated,MessageMutation.EDIT,"bad")}.isFailure)
                    restore(other,migrated,snapshot(other,migrated))
                    assertEquals("updated",other.messages(peer.pin).single{it.id==edit.id}.bytes.toString(Charsets.UTF_8))
                }
            }
        }finally{names.forEach{context.deleteDatabase(it)}}
    }
    @Test fun malformedTailRollsBackAllRecords(){
        val name="backup-v3-invalid-${UUID.randomUUID()}"
        try{ChatStore(context,name).use{store->
            val bytes=ByteArrayOutputStream().let{out->
                DataOutputStream(out).use{it.writeUTF(local);it.writeByte(3);it.writeByte(1);it.writeUTF(peer.invitation());it.writeByte(99)}
                out.toByteArray()
            }
            assertTrue(runCatching{restore(store,local,bytes)}.isFailure)
            assertTrue(store.peers().isEmpty())
        }}finally{context.deleteDatabase(name)}
    }
}
