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
        val call=GroupArchiveCall(UUID.randomUUID().toString(),source,true,"VIDEO","ANSWERED",100,25)
        fun bytes(header:GroupArchiveHeader=h,message:GroupArchiveMessage=m,record:GroupArchiveCall=call)=ByteArrayOutputStream().also{out->
            DataOutputStream(out).use{GroupArchiveCodec.write(it,header,sequenceOf(message),sequenceOf(record))}
        }.toByteArray()
        fun read(store:GroupStore,raw:ByteArray){DataInputStream(ByteArrayInputStream(raw)).use{store.restoreArchive(it)}}
        try{
            GroupStore(context,local,{true},name).use{store->
                // Recreate the pre-archive schema and migrate directly to v9.
                store.writableDatabase.execSQL("DROP TABLE group_archive_calls")
                store.writableDatabase.execSQL("DROP TABLE group_archive_text")
                store.writableDatabase.execSQL("DROP TABLE group_archives")
                store.writableDatabase.version=6
            }
            GroupStore(context,local,{true},name).use{store->
                repeat(2){read(store,bytes())}
                assertEquals(listOf(h),store.archives())
                assertEquals(listOf(m),store.archivedHistory(h))
                assertEquals(listOf(call),store.archivedCalls(h))
                assertTrue(store.groupCallHistory(h.groupId).isEmpty())
                assertTrue(runCatching{read(store,bytes(record=call.copy(durationMs=26)))}.isFailure)
                assertEquals(listOf(call),store.archivedCalls(h))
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
                assertEquals(listOf(call),store.archivedCalls(newer))
                val rawTitle=store.readableDatabase.rawQuery(
                    "SELECT title FROM group_archives WHERE source=? AND group_id=?",arrayOf(newer.source,newer.groupId)
                ).use{check(it.moveToFirst());it.getBlob(0)}
                val rawBody=store.readableDatabase.rawQuery("SELECT body FROM group_archive_text",null)
                    .use{check(it.moveToFirst());it.getBlob(0)}
                val rawDetail=store.readableDatabase.rawQuery("SELECT detail FROM group_archive_calls",null)
                    .use{check(it.moveToFirst());it.getBlob(0)}
                assertFalse(rawTitle.contentEquals(newer.title.toByteArray()))
                assertFalse(rawBody.contentEquals(m.body.toByteArray()))
                val clearCall=ByteArrayOutputStream().also{buffer->DataOutputStream(buffer).use{
                    it.writeUTF(call.kind);it.writeUTF(call.outcome);it.writeLong(call.durationMs)
                }}.toByteArray()
                assertFalse(rawDetail.contentEquals(clearCall))
                val damagedBody=rawBody.copyOf().also{it[it.lastIndex]=(it.last().toInt() xor 1).toByte()}
                store.writableDatabase.update("group_archive_text",android.content.ContentValues().apply{put("body",damagedBody)},null,null)
                assertTrue(runCatching{store.archivedHistory(newer)}.isFailure)
                val damagedDetail=rawDetail.copyOf().also{it[it.lastIndex]=(it.last().toInt() xor 1).toByte()}
                store.writableDatabase.update("group_archive_calls",android.content.ContentValues().apply{put("detail",damagedDetail)},null,null)
                assertTrue(runCatching{store.archivedCalls(newer)}.isFailure)
                store.deleteArchive(newer);assertTrue(store.archives().isEmpty())
                val callCount=store.readableDatabase.rawQuery("SELECT count(*) FROM group_archive_calls",null).use{check(it.moveToFirst());it.getInt(0)}
                assertEquals(0,callCount)
            }
        }finally{
            context.deleteDatabase(name)
            KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(cipher.alias)}
        }
    }

    @Test fun archiveRowsRequireTheOriginalDeviceKey(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val local="c".repeat(64)
        val name="archive-device-key-"+UUID.randomUUID()
        val cipher=LocalRecordCipher("groups:"+name+":"+local)
        val header=GroupArchiveHeader("a".repeat(64),UUID.randomUUID().toString(),"b".repeat(64),1,"private")
        val message=GroupArchiveMessage("b".repeat(64),UUID.randomUUID().toString(),1,100,"device-bound secret")
        val bytes=ByteArrayOutputStream().also{buffer->DataOutputStream(buffer).use{
            GroupArchiveCodec.write(it,header,sequenceOf(message))
        }}.toByteArray()
        try{
            GroupStore(context,local,{true},name).use{store->
                store.restoreArchive(DataInputStream(ByteArrayInputStream(bytes)))
            }
            assertTrue(runCatching{
                GroupStore(context,"d".repeat(64),{true},name).use{it.archives()}
            }.isFailure)
            GroupStore(context,local,{true},name).use{store->
                assertEquals(listOf(header),store.archives())
                assertEquals(listOf(message),store.archivedHistory(header))
            }
        }finally{
            context.deleteDatabase(name)
            KeyStore.getInstance("AndroidKeyStore").apply{load(null);deleteEntry(cipher.alias)}
        }
    }

}
