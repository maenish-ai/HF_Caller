package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class MessageMuteStoreTest {
    @Test fun persistentPeerScopedMuteDoesNotChangeMessagesOrQueue() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "mute-${UUID.randomUUID()}"
        val a = Peer("A", "+12025550101", "192.168.1.1", "a".repeat(64))
        val b = Peer("B", "+12025550102", "192.168.1.2", "b".repeat(64))
        try {
            ChatStore(context, name).use { store ->
                store.pair(a)
                store.pair(b)
                store.queue(a, DirectConnection.TEXT, "hello".toByteArray())
                assertFalse(store.isMessageMuted(a.pin))
                store.setMessageMuted(a.pin, true)
                store.setMessageMuted(a.pin, true)
                assertFalse(store.isMessageMuted(b.pin))
            }
            ChatStore(context, name).use { store ->
                assertTrue(store.isMessageMuted(a.pin))
                assertEquals(1, store.pending(a.pin).size)
                store.receive(a.pin, UUID.randomUUID().toString(), DirectConnection.TEXT, "reply".toByteArray())
                assertEquals(2, store.messages(a.pin).size)
                store.setMessageMuted(a.pin, false)
                assertFalse(store.isMessageMuted(a.pin))
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun exactMessageRetryDoesNotCountAsNewInsertion() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val name="receive-idempotent-${UUID.randomUUID()}"
        val peer=Peer("A","+12025550101","127.0.0.1","a".repeat(64))
        val id=UUID.randomUUID().toString()
        val bytes="reply".toByteArray()
        try {
            ChatStore(context,name).use{store->
                store.pair(peer)
                assertTrue(store.receiveInserted(peer.pin,id,DirectConnection.TEXT,bytes))
                assertFalse(store.receiveInserted(peer.pin,id,DirectConnection.TEXT,bytes))
                assertEquals(1,store.messages(peer.pin).size)
                assertTrue(runCatching{store.receiveInserted(peer.pin,id,DirectConnection.TEXT,"different".toByteArray())}.isFailure)
                store.deleteLocal(store.messages(peer.pin).single())
                assertFalse(store.receiveInserted(peer.pin,id,DirectConnection.TEXT,bytes))
                assertTrue(store.messages(peer.pin).isEmpty())
            }
            ChatStore(context,name).use{store->
                assertFalse(store.receiveInserted(peer.pin,id,DirectConnection.TEXT,bytes))
                assertTrue(store.messages(peer.pin).isEmpty())
            }
        }finally{context.deleteDatabase(name)}
    }

    @Test fun upgradeV2PreservesDraftAndHistory() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "mute-migration-${UUID.randomUUID()}"
        val peer = Peer("A", "+12025550101", "192.168.1.1", "a".repeat(64))
        try {
            ChatStore(context, name).use { store ->
                store.pair(peer)
                store.saveDraft(peer.pin, "draft")
                store.queue(peer, DirectConnection.TEXT, "old".toByteArray())
                store.writableDatabase.execSQL("DROP TABLE muted_chats")
                store.writableDatabase.execSQL("UPDATE messages SET bytes=?",arrayOf("old".toByteArray()))
                store.writableDatabase.execSQL("UPDATE drafts SET body=?",arrayOf("draft"))
                store.writableDatabase.version = 2
            }
            ChatStore(context, name).use { store ->
                assertEquals("draft", store.draft(peer.pin))
                assertEquals("old", store.pending(peer.pin).single().bytes.toString(Charsets.UTF_8))
                assertFalse(store.isMessageMuted(peer.pin))
                store.setMessageMuted(peer.pin, true)
                assertTrue(store.isMessageMuted(peer.pin))
            }
        } finally { context.deleteDatabase(name) }
    }
}
