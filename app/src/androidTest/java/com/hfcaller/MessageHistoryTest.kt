package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class MessageHistoryTest {
    @Test fun historyPagesAreCompleteAndPeerScoped() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = "history-${UUID.randomUUID()}"
        val pin = "a".repeat(64)
        val other = "b".repeat(64)
        try {
            ChatStore(context, database).use { store ->
                repeat(65) { store.receive(pin, UUID.randomUUID().toString(), DirectConnection.TEXT, "message $it".toByteArray()) }
                store.receive(other, UUID.randomUUID().toString(), DirectConnection.TEXT, "other".toByteArray())
                val latest = store.messages(pin)
                val middle = store.messagesBefore(pin, MessageCursor(latest.first()))
                val oldest = store.messagesBefore(pin, MessageCursor(middle.first()))
                assertEquals(30, latest.size)
                assertEquals(30, middle.size)
                assertEquals(5, oldest.size)
                assertEquals(65, (latest + middle + oldest).map { it.id }.toSet().size)
                assertTrue((latest + middle + oldest).all { it.peer == pin })
                assertTrue(store.messagesBefore(pin, MessageCursor(oldest.first())).isEmpty())
            }
        } finally { context.deleteDatabase(database) }
    }

    @Test fun deletedPageAnchorsStillReachOlderRowsWithTheSameTimestamp() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val database="history-deleted-anchor-${UUID.randomUUID()}"
        val pin="a".repeat(64)
        try {
            ChatStore(context,database).use{store->
                val ids=List(70){UUID.randomUUID().toString()}
                ids.forEach{store.receive(pin,it,DirectConnection.IMAGE,byteArrayOf(1,2,3))}
                store.writableDatabase.execSQL("UPDATE messages SET time=100")
                val latest=store.messages(pin)
                val cursor=MessageCursor(latest.first())
                store.deleteLocal(latest.first())
                val middle=store.messagesBefore(pin,cursor)
                assertEquals(ids.subList(10,40),middle.map{it.id})
                val media=store.mediaPage(pin)
                val anchor=MessageCursor(media.last())
                store.deleteLocal(media.last())
                assertEquals(8,store.mediaPage(pin,anchor).size)
                assertTrue(store.mediaPage(pin,anchor).all{it.storageRowId<anchor.storageRowId})
            }
        }finally{context.deleteDatabase(database)}
    }

    @Test fun v10IndexMigrationPreservesCiphertextAndQueue() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val database="history-index-upgrade-${UUID.randomUUID()}"
        val peer=Peer("B","+12025550102","127.0.0.1","b".repeat(64))
        var original=ByteArray(0)
        val indexes=listOf("messages_pending_peer_time","messages_text_peer_time","messages_media_peer_time")
        try{
            ChatStore(context,database).use{store->
                store.pair(peer);store.queue(peer,DirectConnection.TEXT,"queued".toByteArray())
                val db=store.writableDatabase
                original=db.rawQuery("SELECT bytes FROM messages",null).use{check(it.moveToFirst());it.getBlob(0)}
                indexes.forEach{db.execSQL("DROP INDEX $it")}
                db.version=10
            }
            ChatStore(context,database).use{store->
                assertEquals("queued",store.pending(peer.pin).single().bytes.toString(Charsets.UTF_8))
                assertTrue(original.contentEquals(store.readableDatabase.rawQuery("SELECT bytes FROM messages",null).use{check(it.moveToFirst());it.getBlob(0)}))
                for(index in indexes)assertTrue(store.readableDatabase.rawQuery("SELECT 1 FROM sqlite_master WHERE type='index' AND name=?",arrayOf(index)).use{it.moveToFirst()})
            }
        }finally{context.deleteDatabase(database)}
    }

    @Test fun searchIsLiteralArabicAwareAndExcludesImagesAndOtherPeers() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = "search-${UUID.randomUUID()}"
        val pin = "c".repeat(64)
        val other = "d".repeat(64)
        try {
            ChatStore(context, database).use { store ->
                fun receive(who: String, kind: Int, body: String) =
                    store.receive(who, UUID.randomUUID().toString(), kind, body.toByteArray(Charsets.UTF_8))
                receive(pin, DirectConnection.TEXT, "Hello 100% مرحبا")
                receive(pin, DirectConnection.TEXT, "hello 1000")
                receive(other, DirectConnection.TEXT, "مرحبا 100%")
                receive(pin, DirectConnection.IMAGE, "مرحبا 100%")
                assertEquals(2, store.searchMessages(pin, "HELLO").size)
                assertEquals(1, store.searchMessages(pin, "مرحبا").size)
                assertEquals(1, store.searchMessages(pin, "%").size)
                assertTrue(store.searchMessages(pin, "' OR 1=1 --").isEmpty())
            }
        } finally { context.deleteDatabase(database) }
    }
}
