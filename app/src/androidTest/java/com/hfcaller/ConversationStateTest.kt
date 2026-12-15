package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ConversationStateTest {
    private val context=InstrumentationRegistry.getInstrumentation().targetContext
    private val a=Peer("A","+12025550101","127.0.0.1","a".repeat(64))
    private val b=Peer("B","+12025550102","127.0.0.1","b".repeat(64))
    @Test fun preferencesUnreadAndDeletionRemainPeerScopedAcrossRestart() {
        val name="conversation-${UUID.randomUUID()}"
        val id=UUID.randomUUID().toString()
        val bytes="مرحبا".toByteArray()
        try {
            ChatStore(context,name).use { store ->
                store.pair(a);store.pair(b)
                store.receive(a.pin,id,DirectConnection.TEXT,bytes)
                store.receive(a.pin,id,DirectConnection.TEXT,bytes)
                assertEquals(1,store.preferences(a.pin).unread)
                assertEquals(0,store.preferences(b.pin).unread)
                store.setPinned(a.pin,true);store.setArchived(a.pin,true)
                val message=store.messages(a.pin).single()
                store.forwardLocal(message,b.pin)
                assertArrayEquals(bytes,store.pending(b.pin).single().bytes)
                store.deleteLocal(message)
                assertTrue(store.messages(a.pin).isEmpty())
                store.receive(a.pin,id,DirectConnection.TEXT,bytes)
                assertTrue(store.messages(a.pin).isEmpty())
                assertTrue(runCatching{store.receive(a.pin,id,DirectConnection.TEXT,byteArrayOf(1))}.isFailure)
                store.markRead(a.pin)
                store.setBlocked(a.pin,true)
                assertFalse(store.canCommunicate(a.pin));assertTrue(store.canCommunicate(b.pin))
                assertTrue(runCatching{store.queueForLinkedPin(a.pin,DirectConnection.TEXT,bytes)}.isFailure)
            }
            ChatStore(context,name).use { store ->
                assertEquals(ChatPreferences(true,true,true,0),store.preferences(a.pin))
                assertTrue(store.messages(a.pin).isEmpty())
                assertEquals(1,store.pending(b.pin).size)
                store.setBlocked(a.pin,false)
                assertTrue(store.canCommunicate(a.pin))
                store.receive(a.pin,id,DirectConnection.TEXT,bytes)
                assertTrue(store.messages(a.pin).isEmpty())
            }
        } finally {context.deleteDatabase(name)}
    }
    @Test fun v3MigrationKeepsMessagesDraftAndMute() {
        val name="conversation-upgrade-${UUID.randomUUID()}"
        try {
            ChatStore(context,name).use { store ->
                store.pair(a);store.saveDraft(a.pin,"draft");store.setMessageMuted(a.pin,true)
                store.queue(a,DirectConnection.TEXT,"old".toByteArray())
                store.writableDatabase.execSQL("DROP TABLE conversation_state")
                store.writableDatabase.execSQL("DROP TABLE deleted_messages")
                store.writableDatabase.execSQL("UPDATE messages SET bytes=?",arrayOf("old".toByteArray()))
                store.writableDatabase.execSQL("UPDATE drafts SET body=?",arrayOf("draft"))
                store.writableDatabase.version=3
            }
            ChatStore(context,name).use { store ->
                assertEquals("draft",store.draft(a.pin));assertTrue(store.isMessageMuted(a.pin))
                assertEquals("old",store.pending(a.pin).single().bytes.toString(Charsets.UTF_8))
                assertEquals(ChatPreferences(),store.preferences(a.pin))
            }
        }finally{context.deleteDatabase(name)}
    }
}
