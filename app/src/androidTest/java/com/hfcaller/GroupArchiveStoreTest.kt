package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.*
import java.security.KeyStore
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class GroupArchiveStoreTest {
    @Test fun importsAreEncryptedIdempotentAndNeverJoinGroups(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val source="a".repeat(64);val owner="b".repeat(64);val local="c".repeat(64)
        val name="group-archive-${UUID.randomUUID()}"
        val cipher=LocalRecordCipher("groups:"+name+":"+local)
        val h=GroupArchiveHeader(source,UUID.randomUUID().toString(),owner,2,"private group")
        val m=GroupArchiveMessage(owner,UUID.randomUUID().toString(),1,100,"secret group text")
        fun bytes(header:GroupArchiveHeader=h,message:GroupArchiveMessage=m)=ByteArrayOutputStream().also{out->
            DataOutputStream(out).use{GroupArchiveCodec.write(it,header,sequenceOf(message))}
        }.toByteArray()
        fun read(store:GroupStore,raw:ByteArray){DataInputStream(ByteArrayInputStream(raw)).use{store.restoreArchive(it)}}
        try{
            GroupStore(context,local,{true},name).use{store->
                // Recreate v6 schema; v7 migration must create only the archive tables.
                store.writableDatabase.execSQL("DROP TABLE group_archive_text")
                store.writableDatabase.execSQL("DROP TABLE group_archives")
                store.writableDatabase.version=6
            }
            GroupStore(context,local,{true},name).use{store->
                repeat(2){read(store,bytes())}
                assertEquals(listOf(h),store.archives())
                assertEquals(listOf(m),store.archivedHistory(h))
                assertTrue(store.groups().isEmpty())
                assertTrue(store.pendingGroupIds().isEmpty())
                assertTrue(store.pendingRosterTargets().isEmpty())
                assertFalse(store.permitsTraffic(h.groupId,owner,1))
                val raw=store.readableDatabase.rawQuery("SELECT body FROM group_archive_text",null).use{check(it.moveToFirst());it.getBlob(0)}
                assertFalse(raw.contentEquals(m.body.toByteArray()))
                assertTrue(runCatching{read(store,bytes(message=m.copy(body="conflict")))}.isFailure)
                assertEquals(listOf(m),store.archivedHistory(h))
                val newer=h.copy(revision=3,title="renamed")
                assertTrue(runCatching{read(store,bytes(newer)+byteArrayOf(0))}.isFailure)
                assertEquals(listOf(h),store.archives())
                read(store,bytes(newer));read(store,bytes())
                assertEquals(listOf(newer),store.archives())
                val out=ByteArrayOutputStream().also{buffer->DataOutputStream(buffer).use{store.writeArchivedGroup(it,newer)}}.toByteArray()
                read(store,out)
                assertEquals(listOf(m),store.archivedHistory(newer))
                store.deleteArchive(newer);assertTrue(store.archives().isEmpty())
            }
        }finally{
            context.deleteDatabase(name)
            KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(cipher.alias)}
        }
    }
}
