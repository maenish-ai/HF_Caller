package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore
import java.util.UUID
import java.io.*

@RunWith(AndroidJUnit4::class)
class ChatEncryptionTest {
    @Test fun ciphertextIsBoundToRecordAndPreservesSearchAndBackups(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val name="chat-protection-"+UUID.randomUUID()
        val peer=Peer("B","+12025550102","127.0.0.1","b".repeat(64))
        val pin="a".repeat(64)
        val key=LocalRecordCipher("chat:"+name)
        try{
            ChatStore(context,name).use{store->
                store.pair(peer)
                store.saveDraft(peer.pin,"secret draft")
                val msg=store.queue(peer,DirectConnection.TEXT,"secret original".toByteArray())
                store.acknowledge(msg)
                store.queueMutation(store.messages(peer.pin).single(),pin,MessageMutation.EDIT,"secret edited")
                assertEquals("secret edited",store.searchMessages(peer.pin,"EDITED").single().bytes.toString(Charsets.UTF_8))
                assertTrue(store.searchMessages(peer.pin,"original").isEmpty())
                val db=store.readableDatabase
                val raw=db.rawQuery("SELECT bytes FROM messages",null).use{check(it.moveToFirst());it.getBlob(0)}
                assertFalse(raw.contentEquals(msg.bytes))
                assertArrayEquals(msg.bytes,key.open(raw,"message",peer.pin,"true",msg.id,DirectConnection.TEXT.toString()))
                assertTrue(runCatching{key.open(raw,"message",peer.pin,"false",msg.id,DirectConnection.TEXT.toString())}.isFailure)
                val draft=db.rawQuery("SELECT body FROM drafts",null).use{check(it.moveToFirst());it.getBlob(0)}
                assertEquals("secret draft",key.open(draft,"draft",peer.pin).toString(Charsets.UTF_8))
                val backup=ByteArrayOutputStream().also{out->DataOutputStream(out).use{store.writeBackupV3(it,3,pin)}}.toByteArray()
                assertTrue(backup.isNotEmpty())
                val changed=raw.copyOf().apply{this[lastIndex]=(this[lastIndex].toInt() xor 1).toByte()}
                db.execSQL("UPDATE messages SET bytes=?",arrayOf(changed))
                assertTrue(runCatching{store.writeBackupV3(DataOutputStream(ByteArrayOutputStream()),3,pin)}.isFailure)
            }
        }finally{
            context.deleteDatabase(name)
            KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(key.alias)}
        }
    }
}
