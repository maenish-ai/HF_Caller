package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.*
import java.util.UUID
import java.security.KeyStore

@RunWith(AndroidJUnit4::class)
class LargeFileArchiveStoreTest {
    @Test fun archivesAreIsolatedEncryptedTransactionalAndIdempotent(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val local="c".repeat(64);val sender="a".repeat(64);val recipient="b".repeat(64)
        val name="file-archive-${UUID.randomUUID()}"
        val cipher=LocalRecordCipher("large-receive:"+name+":"+local)
        val raw=ByteArray(65537){it.toByte()}
        val secret="test recovery phrase".toCharArray()
        val manifest=LargeFileCodec.build(ByteArrayInputStream(raw),raw.size.toLong(),"test.bin",null,sender,recipient)
        fun archive(m:LargeFileManifest)=ByteArrayOutputStream().also{out->
            LargeFileArchiveCodec.write(out,secret,m){i->raw.copyOfRange(i*65536,minOf(raw.size,(i+1)*65536))}
        }.toByteArray()
        try{
            LargeFileReceiveStore(context,local,{true},name).use{store->
                store.writableDatabase.execSQL("DROP TABLE file_archive_parts")
                store.writableDatabase.execSQL("DROP TABLE file_archives")
                store.writableDatabase.version=2
            }
            LargeFileReceiveStore(context,local,{true},name).use{store->
                val bytes=archive(manifest)
                assertTrue(runCatching{store.restoreArchive(ByteArrayInputStream(bytes.copyOf(bytes.size-1)),secret)}.isFailure)
                assertTrue(store.archives().isEmpty());assertEquals(0L,store.archivedPayloadBytes())
                repeat(2){store.restoreArchive(ByteArrayInputStream(bytes),secret)}
                assertEquals(listOf(manifest),store.archives())
                assertEquals(raw.size.toLong(),store.archivedPayloadBytes())
                assertTrue(store.list(sender).isEmpty())
                val packed=store.readableDatabase.rawQuery("SELECT bytes FROM file_archive_parts WHERE part=0",null).use{check(it.moveToFirst());it.getBlob(0)}
                assertFalse(packed.contentEquals(raw.copyOfRange(0,65536)))
                val out=ByteArrayOutputStream()
                store.exportArchivedFile(manifest){out}
                assertArrayEquals(raw,out.toByteArray())
                assertTrue(runCatching{store.restoreArchive(ByteArrayInputStream(archive(manifest.copy(name="conflict.bin"))),secret)}.isFailure)
                assertEquals(listOf(manifest),store.archives())
                store.deleteArchive(manifest)
                assertTrue(store.archives().isEmpty());assertEquals(0L,store.archivedPayloadBytes())
            }
        }finally{
            context.deleteDatabase(name)
            KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(cipher.alias)}
        }
    }
}
