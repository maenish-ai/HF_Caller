package com.hfcaller
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.security.KeyStore
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LocalRecordProtectionTest {
    @Test fun recordCipherRejectsChangedIdentityAndCiphertext(){
        val cipher=LocalRecordCipher("test-"+UUID.randomUUID())
        try{
            val clear="sensitive file payload".toByteArray()
            val sealed=cipher.seal(clear,"peer","id","0")
            assertFalse(clear.contentEquals(sealed))
            assertFalse(sealed.contentEquals(cipher.seal(clear,"peer","id","0")))
            assertArrayEquals(clear,cipher.open(sealed,"peer","id","0"))
            assertTrue(runCatching{cipher.open(sealed,"peer","id","1")}.isFailure)
            sealed[sealed.lastIndex]=(sealed.last().toInt() xor 1).toByte()
            assertTrue(runCatching{cipher.open(sealed,"peer","id","0")}.isFailure)
        }finally{delete(cipher.alias)}
    }
    @Test fun stagedOutgoingBytesAreEncryptedAndV1MigrationPreservesOffer(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val name="encrypted-file-"+UUID.randomUUID()
        val a="a".repeat(64);val b="b".repeat(64)
        val cipher=LocalRecordCipher("large-send:"+name+":"+a)
        try{
            val bytes="test content".toByteArray()
            LargeFileSendStore(context,a,{it==b},name).use{store->
                val m=store.stage(ByteArrayInputStream(bytes),bytes.size.toLong(),"test.bin",null,b)
                val db=store.writableDatabase
                val raw=db.rawQuery("SELECT bytes FROM outgoing_parts",null).use{check(it.moveToFirst());it.getBlob(0)}
                assertFalse(raw.contentEquals(bytes))
                assertArrayEquals(bytes,cipher.open(raw,"part",b,m.transferId,"0"))
                // Recreate actual v1 plaintext rows; reopening performs the transactional migration.
                db.execSQL("UPDATE outgoing_parts SET bytes=?",arrayOf(bytes))
                db.execSQL("UPDATE outgoing SET manifest=?",arrayOf(LargeFileCodec.encodeManifest(m)))
                db.version=1
            }
            LargeFileSendStore(context,a,{it==b},name).use{store->
                val m=store.list(b).single().manifest
                store.remoteAccepted(b,m.transferId,LargeFileCodec.manifestDigest(m))
                assertNotNull(store.nextChunk(b,m.transferId))
                val raw=store.readableDatabase.rawQuery("SELECT bytes FROM outgoing_parts",null).use{check(it.moveToFirst());it.getBlob(0)}
                assertArrayEquals(bytes,cipher.open(raw,"part",b,m.transferId,"0"))
            }
        }finally{context.deleteDatabase(name);delete(cipher.alias)}
    }
    @Test fun keyLossDoesNotSilentlyRegenerateKeyForExistingDatabase(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val name="key-loss-"+UUID.randomUUID()
        val key=LocalRecordCipher("chat:"+name)
        val pin="b".repeat(64)
        try{
            ChatStore(context,name).use{store->
                store.receive(pin,UUID.randomUUID().toString(),DirectConnection.TEXT,"secret".toByteArray())
            }
            delete(key.alias)
            ChatStore(context,name).use{store->
                assertTrue(runCatching{
                    store.receive(pin,UUID.randomUUID().toString(),DirectConnection.TEXT,"new".toByteArray())
                }.isFailure)
            }
            val keys=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
            assertFalse(keys.containsAlias(key.alias))
        }finally{context.deleteDatabase(name);delete(key.alias)}
    }
    private fun delete(alias:String){KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(alias)}}
}
