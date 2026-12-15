package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ChatDraftTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun draftPersistsAndQueueClearsOnlyOnSuccess() {
        val name = "draft-${UUID.randomUUID()}"
        val first = Peer("First", "+12025550101", "192.168.1.1", "a".repeat(64))
        val second = Peer("Second", "+12025550102", "192.168.1.2", "b".repeat(64))
        try {
            ChatStore(context, name).use { store ->
                store.saveDraft(first.pin, "مرحبا")
                store.saveDraft(second.pin, "Other")
            }
            ChatStore(context, name).use { store ->
                assertEquals("مرحبا", store.draft(first.pin))
                assertEquals("Other", store.draft(second.pin))
                assertTrue(runCatching { store.queueDraft(first, " ") }.isFailure)
                assertEquals("مرحبا", store.draft(first.pin))
                assertTrue(runCatching { store.queueDraft(first, "مرحبا") }.isFailure)
                assertEquals("مرحبا", store.draft(first.pin))
                store.pair(first)
                store.queueDraft(first, "مرحبا")
                assertEquals("", store.draft(first.pin))
                assertEquals("Other", store.draft(second.pin))
                assertEquals("مرحبا", store.pending(first.pin).single().bytes.toString(Charsets.UTF_8))
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun migrateV1WithoutLosingMessages() {
        val name = "draft-migration-${UUID.randomUUID()}"
        val pin = "c".repeat(64)
        try {
            context.openOrCreateDatabase(name, 0, null).use { db ->
                db.execSQL("CREATE TABLE peers (number TEXT PRIMARY KEY, pin TEXT UNIQUE NOT NULL, invitation TEXT NOT NULL)")
                db.execSQL("CREATE TABLE messages (id TEXT NOT NULL, peer TEXT NOT NULL, kind INTEGER NOT NULL, bytes BLOB NOT NULL, outgoing INTEGER NOT NULL, delivered INTEGER NOT NULL, time INTEGER NOT NULL, PRIMARY KEY(peer,outgoing,id))")
                db.execSQL("CREATE INDEX messages_peer_time ON messages(peer,time)")
                db.execSQL("INSERT INTO messages VALUES (?, ?, 1, ?, 0, 1, 1)", arrayOf(UUID.randomUUID().toString(), pin, "old".toByteArray()))
                db.version = 1
            }
            ChatStore(context, name).use { store ->
                assertEquals("old", store.messages(pin).single().bytes.toString(Charsets.UTF_8))
                assertEquals("", store.draft(pin))
                store.saveDraft(pin, "new")
                assertEquals("new", store.draft(pin))
            }
        } finally { context.deleteDatabase(name) }
    }
    @Test fun ignoredInsertCannotSilentlyEraseDraft() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "draft-insert-failure-${UUID.randomUUID()}"
        val peer = Peer("A", "+12025550101", "192.168.1.1", "a".repeat(64))
        try {
            ChatStore(context, name).use { store ->
                store.pair(peer)
                store.saveDraft(peer.pin, "unsent draft")
                store.writableDatabase.execSQL(
                    "CREATE TRIGGER ignore_outgoing BEFORE INSERT ON messages WHEN NEW.outgoing = 1 BEGIN SELECT RAISE(IGNORE); END"
                )
                assertTrue(runCatching { store.queueDraft(peer, "unsent draft") }.isFailure)
                assertEquals("unsent draft", store.draft(peer.pin))
                assertTrue(store.pending(peer.pin).isEmpty())
                store.writableDatabase.execSQL("DROP TRIGGER ignore_outgoing")
                store.queueDraft(peer, "unsent draft")
                assertEquals("", store.draft(peer.pin))
                assertEquals(1, store.pending(peer.pin).size)
            }
        } finally { context.deleteDatabase(name) }
    }

}
