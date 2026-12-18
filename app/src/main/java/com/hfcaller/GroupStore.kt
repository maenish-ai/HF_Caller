package com.hfcaller

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.UUID
import java.security.MessageDigest
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

internal data class GroupHistoryText(val sender: String, val id: String, val body: String, val time: Long,
                                     val delivered: Int, val recipients: Int,val expiryDays:Int=0,val expiryPending:Boolean=false)
internal data class GroupTextExpiryStatus(val days:Int,val expiresAt:Long)
internal data class GroupCallRecord(val groupId:String,val sessionId:String,val initiator:String,val outgoing:Boolean,
    val kind:CallKind,val outcome:CallOutcome,val startedAt:Long,val durationMs:Long)
internal data class GroupReceiveResult(val inserted: Boolean, val shouldNotify: Boolean)
internal data class PendingRoster(val groupId: String, val recipient: String, val revision: Long, val frame: ByteArray)
internal data class PendingGroupText(val messageId: String, val revision: Long, val frame: ByteArray)

internal data class GroupRecoveryOffer(val fromRevision: Long, val verified: VerifiedGroupRoster)
internal enum class RosterResult { STORED, UNCHANGED, GAP, CONFLICT, STALE }

internal data class StoredGroup(
    val verified: VerifiedGroupRoster,
    val state: GroupLocalState,
    val requiredRevision: Long,
    val conflicted: Boolean
)

/**
 * Local durable membership, text-delivery and retention store. This class performs no network I/O;
 * callers use the separate UI and pinned-TLS transport components. Group data is not part of
 * HFB1/HFB2 chat backups; selected history uses a separate encrypted group archive.
 */
internal class GroupStore(
    context: Context,
    private val localPin: String,
    private val isPaired: (String) -> Boolean,
    name: String = "hfcaller_groups.db"
) : SQLiteOpenHelper(context, name, null, 10) {
    private val protection=LocalRecordCipher("groups:"+name+":"+localPin)
    override fun onConfigure(db:SQLiteDatabase){
        super.onConfigure(db)
        db.rawQuery("PRAGMA secure_delete=ON",null).use{check(it.moveToFirst() && it.getInt(0)==1)}
    }
    override fun onOpen(db:SQLiteDatabase){
        super.onOpen(db)
        val exists=db.rawQuery("""SELECT EXISTS(SELECT 1 FROM groups) OR EXISTS(SELECT 1 FROM group_text)
            OR EXISTS(SELECT 1 FROM group_roster_outbox) OR EXISTS(SELECT 1 FROM group_roster_recovery)
            OR EXISTS(SELECT 1 FROM group_archives) OR EXISTS(SELECT 1 FROM group_archive_text)
            OR EXISTS(SELECT 1 FROM group_archive_calls) OR EXISTS(SELECT 1 FROM group_text_expiry)
            OR EXISTS(SELECT 1 FROM group_text_deleted)""",null)
            .use{check(it.moveToFirst());it.getInt(0)!=0}
        if(exists)protection.requireExistingKey()
    }
    private fun envelope(id:String,owner:String,raw:ByteArray)=protection.open(raw,"roster",id,owner)
    private fun text(id:String,sender:String,messageId:String,raw:ByteArray)=
        protection.open(raw,"text",id,sender,messageId).toString(Charsets.UTF_8)
    init { require(localPin.matches(Regex("[0-9a-f]{64}"))) }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE groups (
            id TEXT PRIMARY KEY NOT NULL, owner TEXT NOT NULL,
            envelope BLOB NOT NULL, state TEXT NOT NULL,
            required_revision INTEGER NOT NULL, conflicted INTEGER NOT NULL
        )""")
        db.execSQL("""CREATE TABLE roster_witnesses (
            group_id TEXT NOT NULL, revision INTEGER NOT NULL, digest BLOB NOT NULL,
            PRIMARY KEY(group_id,revision)
        )""")
        createDeliveryTables(db)
        createMuteTable(db)
        createRosterOutbox(db)
        createRecoveryTable(db)
        createArchiveTables(db)
        createCallHistory(db)
        createGroupRetention(db)
    }

    private fun createGroupRetention(db:SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS group_expiry_mode(group_id TEXT PRIMARY KEY NOT NULL,days INTEGER NOT NULL CHECK(days IN (1,7,30)))")
        db.execSQL("""CREATE TABLE IF NOT EXISTS group_text_expiry(
            group_id TEXT NOT NULL,sender TEXT NOT NULL,message_id TEXT NOT NULL,
            days INTEGER NOT NULL CHECK(days IN (1,7,30)),expires INTEGER NOT NULL CHECK(expires>=0),
            PRIMARY KEY(group_id,sender,message_id))""")
        db.execSQL("CREATE INDEX IF NOT EXISTS group_text_expiry_due ON group_text_expiry(expires,group_id) WHERE expires>0")
        db.execSQL("""CREATE TABLE IF NOT EXISTS group_text_deleted(
            group_id TEXT NOT NULL,sender TEXT NOT NULL,message_id TEXT NOT NULL,
            revision INTEGER NOT NULL,digest BLOB NOT NULL,deleted INTEGER NOT NULL,
            PRIMARY KEY(group_id,sender,message_id))""")
        db.execSQL("CREATE INDEX IF NOT EXISTS group_text_deleted_chronology ON group_text_deleted(deleted)")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS group_text_expiry_cleanup AFTER DELETE ON group_text BEGIN
            DELETE FROM group_text_expiry WHERE group_id=OLD.group_id AND sender=OLD.sender AND message_id=OLD.message_id;
            DELETE FROM group_delivery WHERE group_id=OLD.group_id AND message_id=OLD.message_id;
        END""")
    }

    private fun createCallHistory(db:SQLiteDatabase){
        db.execSQL("""CREATE TABLE IF NOT EXISTS group_calls(
            group_id TEXT NOT NULL,session_id TEXT NOT NULL,initiator TEXT NOT NULL,
            outgoing INTEGER NOT NULL,kind TEXT NOT NULL,outcome TEXT NOT NULL,started INTEGER NOT NULL,
            duration INTEGER NOT NULL,PRIMARY KEY(group_id,session_id,initiator))""")
        db.execSQL("CREATE INDEX IF NOT EXISTS group_call_chronology ON group_calls(group_id,started)")
    }

    fun recordGroupCall(offer:GroupCallOffer,record:CallRecord)=transaction{db->
        require(validId(offer.groupId) && validId(offer.sessionId) && validPinForCall(offer.initiator))
        require(record.outgoing==(offer.initiator==localPin) &&
            record.kind==(if(offer.video)CallKind.VIDEO else CallKind.AUDIO) &&
            record.startedAt>0 && record.durationMs>=0)
        db.insertWithOnConflict("group_calls",null,ContentValues().apply{
            put("group_id",offer.groupId);put("session_id",offer.sessionId);put("initiator",offer.initiator)
            put("outgoing",if(record.outgoing)1 else 0);put("kind",record.kind.name);put("outcome",record.outcome.name)
            put("started",record.startedAt);put("duration",record.durationMs)
        },SQLiteDatabase.CONFLICT_IGNORE)
        db.execSQL("DELETE FROM group_calls WHERE rowid NOT IN (SELECT rowid FROM group_calls ORDER BY started DESC,rowid DESC LIMIT 500)")
    }

    private fun validPinForCall(pin:String)=pin.matches(Regex("[0-9a-f]{64}"))

    fun groupCallHistory(id:String):List<GroupCallRecord> = transaction{db->
        require(validId(id))
        db.rawQuery("""SELECT group_id,session_id,initiator,outgoing,kind,outcome,started,duration
            FROM group_calls WHERE group_id=? ORDER BY started DESC,rowid DESC LIMIT 100""",arrayOf(id)).use{c->
            buildList{while(c.moveToNext())add(GroupCallRecord(c.getString(0),c.getString(1),c.getString(2),c.getInt(3)!=0,
                CallKind.valueOf(c.getString(4)),CallOutcome.valueOf(c.getString(5)),c.getLong(6),c.getLong(7)))}
        }
    }

    fun clearGroupCalls(id:String)=transaction{db->
        require(validId(id));db.delete("group_calls","group_id=?",arrayOf(id));Unit
    }

    private fun createArchiveTables(db:SQLiteDatabase){
        db.execSQL("""CREATE TABLE IF NOT EXISTS group_archives(
            source TEXT NOT NULL,group_id TEXT NOT NULL,owner TEXT NOT NULL,revision INTEGER NOT NULL,title BLOB NOT NULL,
            PRIMARY KEY(source,group_id))""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS group_archive_text(
            source TEXT NOT NULL,group_id TEXT NOT NULL,sender TEXT NOT NULL,message_id TEXT NOT NULL,
            revision INTEGER NOT NULL,created INTEGER NOT NULL,body BLOB NOT NULL,
            PRIMARY KEY(source,group_id,sender,message_id))""")
        db.execSQL("CREATE INDEX IF NOT EXISTS group_archive_chronology ON group_archive_text(source,group_id,created,sender,message_id)")
        db.execSQL("""CREATE TABLE IF NOT EXISTS group_archive_calls(
            source TEXT NOT NULL,group_id TEXT NOT NULL,session_id TEXT NOT NULL,initiator TEXT NOT NULL,
            started INTEGER NOT NULL,detail BLOB NOT NULL,
            PRIMARY KEY(source,group_id,session_id,initiator))""")
        db.execSQL("CREATE INDEX IF NOT EXISTS group_archive_call_chronology ON group_archive_calls(source,group_id,started)")
    }

    private fun createRecoveryTable(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS group_roster_recovery (
            group_id TEXT PRIMARY KEY NOT NULL, revision INTEGER NOT NULL, envelope BLOB NOT NULL
        )""")
    }

    private fun createRosterOutbox(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS group_roster_outbox (
            group_id TEXT NOT NULL, recipient TEXT NOT NULL, revision INTEGER NOT NULL,
            envelope BLOB NOT NULL, PRIMARY KEY(group_id,recipient,revision)
        )""")
    }

    private fun createMuteTable(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS group_mute (group_id TEXT PRIMARY KEY NOT NULL)")
    }

    private fun createDeliveryTables(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE group_text (
            group_id TEXT NOT NULL, sender TEXT NOT NULL, message_id TEXT NOT NULL,
            revision INTEGER NOT NULL, digest BLOB NOT NULL, body TEXT NOT NULL,
            created INTEGER NOT NULL, PRIMARY KEY(group_id,sender,message_id)
        )""")
        db.execSQL("""CREATE TABLE group_delivery (
            group_id TEXT NOT NULL, message_id TEXT NOT NULL, recipient TEXT NOT NULL,
            delivered INTEGER NOT NULL DEFAULT 0,
            PRIMARY KEY(group_id,message_id,recipient)
        )""")
        db.execSQL("CREATE INDEX group_delivery_pending ON group_delivery(recipient,delivered)")
    }

    override fun onUpgrade(db: SQLiteDatabase, previous: Int, current: Int) {
        require(previous in 1..9 && current==10)
        createMuteTable(db)
        createRosterOutbox(db)
        createRecoveryTable(db)
        createArchiveTables(db)
        createCallHistory(db)
        if(previous==1)createDeliveryTables(db)
        createGroupRetention(db)
        if(previous>=3)return // Existing ciphertext must not be encrypted a second time.
        var last=Long.MIN_VALUE
        while(true){
            val row=db.rawQuery("SELECT rowid,id,owner,envelope FROM groups WHERE rowid>? ORDER BY rowid LIMIT 1",
                arrayOf(last.toString())).use{c->
                if(c.moveToFirst())MigrationRow(c.getLong(0),c.getString(1),c.getString(2),"",c.getBlob(3))else null
            }?:break
            check(db.update("groups",ContentValues().apply{
                put("envelope",protection.seal(row.bytes,"roster",row.id,row.sender))
            },"rowid=?",arrayOf(row.row.toString()))==1)
            last=row.row
        }
        last=Long.MIN_VALUE
        while(true){
            val row=db.rawQuery("SELECT rowid,group_id,sender,message_id,body FROM group_text WHERE rowid>? ORDER BY rowid LIMIT 1",
                arrayOf(last.toString())).use{c->
                if(c.moveToFirst())MigrationRow(c.getLong(0),c.getString(1),c.getString(2),c.getString(3),c.getString(4).toByteArray(Charsets.UTF_8))else null
            }?:break
            check(db.update("group_text",ContentValues().apply{
                put("body",protection.seal(row.bytes,"text",row.id,row.sender,row.messageId))
            },"rowid=?",arrayOf(row.row.toString()))==1)
            last=row.row
        }
    }

    private data class MigrationRow(val row:Long,val id:String,val sender:String,val messageId:String,val bytes:ByteArray)

    private fun validId(id: String) = UUID.fromString(id).toString() == id

    private fun trusted(owner: String): Boolean = owner == localPin || isPaired(owner)

    private fun read(db: SQLiteDatabase, id: String): StoredGroup? =
        db.rawQuery("SELECT owner,envelope,state,required_revision,conflicted FROM groups WHERE id=?",
            arrayOf(id)).use { cursor ->
            if (!cursor.moveToFirst()) null else {
                val verified = GroupRosterCodec.verify(envelope(id,cursor.getString(0),cursor.getBlob(1)), cursor.getString(0))
                check(verified.roster.groupId == id)
                StoredGroup(verified, GroupLocalState.valueOf(cursor.getString(2)),
                    cursor.getLong(3), cursor.getInt(4) != 0)
            }
        }

    fun get(id: String): StoredGroup? {
        require(validId(id))
        return read(readableDatabase, id)
    }

    fun groups(): List<StoredGroup> = transaction { db ->
        val ids = db.rawQuery("SELECT id FROM groups ORDER BY id", null).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }
        ids.map { requireNotNull(read(db, it)) }
    }

    private fun muted(db: SQLiteDatabase, id: String): Boolean =
        db.rawQuery("SELECT 1 FROM group_mute WHERE group_id=?", arrayOf(id)).use { it.moveToFirst() }

    fun isMuted(id: String): Boolean {
        require(validId(id))
        return muted(readableDatabase, id)
    }

    /** Local preference only: never changes membership, delivery, or call permissions. */
    fun setMuted(id: String, value: Boolean) = transaction { db ->
        require(validId(id))
        requireNotNull(read(db, id))
        if (value) {
            db.insertWithOnConflict("group_mute", null, ContentValues().apply { put("group_id", id) }, SQLiteDatabase.CONFLICT_IGNORE)
            check(muted(db, id))
        } else db.delete("group_mute", "group_id=?", arrayOf(id))
        Unit
    }

    private fun expiryDays(db:SQLiteDatabase,id:String):Int =
        db.rawQuery("SELECT days FROM group_expiry_mode WHERE group_id=?",arrayOf(id)).use{
            if(it.moveToFirst())it.getInt(0) else 0
        }

    /** Zero disables the preference for future messages; already captured deadlines remain. */
    fun expiryDays(id:String):Int = transaction{db->
        require(validId(id));requireNotNull(read(db,id));expiryDays(db,id)
    }

    fun setExpiryDays(id:String,days:Int)=transaction{db->
        require(validId(id) && GroupRetentionPolicy.validDays(days))
        val current=active(db,id)
        if(days==0)db.delete("group_expiry_mode","group_id=?",arrayOf(id))
        else check(db.insertWithOnConflict("group_expiry_mode",null,ContentValues().apply{
            put("group_id",id);put("days",days)
        },SQLiteDatabase.CONFLICT_REPLACE)!=-1L)
        // The mode is captured only by future inserts; pending and scheduled messages are unchanged.
        check(current.verified.roster.groupId==id)
        Unit
    }

    fun textExpiry(id:String,sender:String,messageId:String):GroupTextExpiryStatus? = transaction{db->
        require(validId(id) && validPinForCall(sender) && validId(messageId))
        db.rawQuery("""SELECT e.days,e.expires FROM group_text_expiry e
            JOIN group_text t ON t.group_id=e.group_id AND t.sender=e.sender AND t.message_id=e.message_id
            WHERE e.group_id=? AND e.sender=? AND e.message_id=?""",arrayOf(id,sender,messageId)).use{
            if(it.moveToFirst())GroupTextExpiryStatus(it.getInt(0),it.getLong(1)) else null
        }
    }

    /** Only an explicitly selected locally owned current roster may be shared. */
    /** Local owner change must be based on the exact roster the user reviewed. */
    fun changeOwned(reviewed: VerifiedGroupRoster, envelope: ByteArray): RosterResult = transaction { db ->
        val before = reviewed.roster
        val current = active(db, before.groupId)
        require(before.ownerPin == localPin && current.verified.samePayload(reviewed))
        val next = GroupRosterCodec.verify(envelope,localPin).roster
        require(next.groupId == before.groupId && next.revision == before.revision + 1)
        require(next.memberPins.all(::trusted))
        updateOwned(envelope)
    }

    fun ownedInvitation(id: String): ByteArray = transaction { db ->
        val current = active(db,id)
        require(current.verified.roster.ownerPin == localPin)
        db.rawQuery("SELECT envelope FROM groups WHERE id=?",arrayOf(id)).use {
            require(it.moveToFirst()); envelope(id,localPin,it.getBlob(0))
        }
    }

    fun history(id: String): List<GroupHistoryText> = transaction { db ->
        require(validId(id))
        requireNotNull(read(db,id))
        db.rawQuery("""SELECT t.sender,t.message_id,t.body,t.created,
            (SELECT coalesce(sum(d.delivered),0) FROM group_delivery d
                WHERE d.group_id=t.group_id AND d.message_id=t.message_id AND t.sender=?),
            (SELECT count(*) FROM group_delivery d
                WHERE d.group_id=t.group_id AND d.message_id=t.message_id AND t.sender=?),
            coalesce(e.days,0),coalesce(e.expires,0)
            FROM group_text t LEFT JOIN group_text_expiry e
                ON e.group_id=t.group_id AND e.sender=t.sender AND e.message_id=t.message_id
            WHERE t.group_id=? ORDER BY t.created DESC,t.message_id DESC LIMIT 50""", arrayOf(localPin,localPin,id)).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(GroupHistoryText(cursor.getString(0),cursor.getString(1),
                    text(id,cursor.getString(0),cursor.getString(1),cursor.getBlob(2)),cursor.getLong(3),cursor.getInt(4),cursor.getInt(5),
                    cursor.getInt(6),cursor.getInt(6)>0 && cursor.getLong(7)==0L))
            }.asReversed()
        }
    }

    /** Export only the explicitly selected group's history; no invitation or delivery queue. */
    fun writeLiveArchive(output:DataOutputStream,id:String)=transaction{db->
        require(validId(id))
        val roster=requireNotNull(read(db,id)).verified.roster
        val header=GroupArchiveHeader(localPin,id,roster.ownerPin,roster.revision,roster.title)
        val calls=db.rawQuery("""SELECT session_id,initiator,outgoing,kind,outcome,started,duration FROM group_calls
            WHERE group_id=? ORDER BY session_id,initiator""",arrayOf(id)).use{c->
            buildList{while(c.moveToNext())add(GroupArchiveCall(c.getString(0),c.getString(1),c.getInt(2)!=0,
                c.getString(3),c.getString(4),c.getLong(5),c.getLong(6)))}
        }
        db.rawQuery("SELECT sender,message_id,revision,created,body FROM group_text WHERE group_id=? ORDER BY sender,message_id",arrayOf(id)).use{cursor->
            GroupArchiveCodec.write(output,header,sequence{
                while(cursor.moveToNext()){
                    val sender=cursor.getString(0);val messageId=cursor.getString(1)
                    yield(GroupArchiveMessage(sender,messageId,cursor.getLong(2),cursor.getLong(3),
                        text(id,sender,messageId,cursor.getBlob(4))))
                }
            },calls.asSequence())
        }
    }

    private fun archiveTitle(source:String,id:String,owner:String,revision:Long,raw:ByteArray):String =
        protection.open(raw,"archive-title",source,id,owner,revision.toString()).let{clear->
            try{clear.toString(Charsets.UTF_8)}finally{clear.fill(0)}
        }
    private fun archiveBody(source:String,id:String,sender:String,messageId:String,revision:Long,time:Long,raw:ByteArray):String =
        protection.open(raw,"archive-body",source,id,sender,messageId,revision.toString(),time.toString()).let{clear->
            try{clear.toString(Charsets.UTF_8)}finally{clear.fill(0)}
        }
    private fun archiveHeader(db:SQLiteDatabase,source:String,id:String):GroupArchiveHeader? =
        db.rawQuery("SELECT owner,revision,title FROM group_archives WHERE source=? AND group_id=?",arrayOf(source,id)).use{c->
            if(!c.moveToFirst())null else GroupArchiveHeader(source,id,c.getString(0),c.getLong(1),
                archiveTitle(source,id,c.getString(0),c.getLong(1),c.getBlob(2)))
        }
    fun archives():List<GroupArchiveHeader> = transaction{db->
        db.rawQuery("SELECT source,group_id,owner,revision,title FROM group_archives ORDER BY source,group_id",null).use{c->
            buildList{
                while(c.moveToNext())add(GroupArchiveHeader(c.getString(0),c.getString(1),c.getString(2),c.getLong(3),
                    archiveTitle(c.getString(0),c.getString(1),c.getString(2),c.getLong(3),c.getBlob(4))))
            }
        }
    }
    private fun archivedMessage(header:GroupArchiveHeader,cursor:android.database.Cursor):GroupArchiveMessage =
        GroupArchiveMessage(cursor.getString(0),cursor.getString(1),cursor.getLong(2),cursor.getLong(3),
            archiveBody(header.source,header.groupId,cursor.getString(0),cursor.getString(1),cursor.getLong(2),cursor.getLong(3),cursor.getBlob(4)))

    fun archivedHistory(header:GroupArchiveHeader,page:Int=0):List<GroupArchiveMessage> = transaction{db->
        require(page in 0..5 && archiveHeader(db,header.source,header.groupId)==header)
        db.rawQuery("""SELECT sender,message_id,revision,created,body FROM group_archive_text
            WHERE source=? AND group_id=? ORDER BY created DESC,sender DESC,message_id DESC LIMIT 50 OFFSET ${page*50}""",
            arrayOf(header.source,header.groupId)).use{c->buildList{while(c.moveToNext())add(archivedMessage(header,c))}.asReversed()}
    }

    private fun archivedCall(h:GroupArchiveHeader,c:android.database.Cursor):GroupArchiveCall{
        val session=c.getString(0);val initiator=c.getString(1);val started=c.getLong(2)
        val clear=protection.open(c.getBlob(3),"archive-call",h.source,h.groupId,session,initiator,started.toString())
        try{
            return DataInputStream(ByteArrayInputStream(clear)).use{input->
                val kind=CallKind.valueOf(input.readUTF()).name
                val outcome=CallOutcome.valueOf(input.readUTF()).name
                val duration=input.readLong()
                require(input.read()==-1 && started>0 && duration>=0 && (outcome=="ANSWERED" || duration==0L))
                GroupArchiveCall(session,initiator,initiator==h.source,kind,outcome,started,duration)
            }
        }finally{clear.fill(0)}
    }

    private fun archiveCalls(db:SQLiteDatabase,h:GroupArchiveHeader,chronological:Boolean):List<GroupArchiveCall>{
        val order=if(chronological)"started DESC,session_id,initiator" else "session_id,initiator"
        return db.rawQuery("""SELECT session_id,initiator,started,detail FROM group_archive_calls
            WHERE source=? AND group_id=? ORDER BY $order LIMIT 501""",arrayOf(h.source,h.groupId)).use{c->
            buildList{while(c.moveToNext())add(archivedCall(h,c))}
        }.also{require(it.size<=GroupArchiveCodec.MAX_CALLS)}
    }

    fun archivedCalls(h:GroupArchiveHeader):List<GroupArchiveCall> = transaction{db->
        require(archiveHeader(db,h.source,h.groupId)==h)
        archiveCalls(db,h,true)
    }

    fun writeArchivedGroup(output:DataOutputStream,header:GroupArchiveHeader)=transaction{db->
        require(archiveHeader(db,header.source,header.groupId)==header)
        val calls=archiveCalls(db,header,false)
        db.rawQuery("""SELECT sender,message_id,revision,created,body FROM group_archive_text
            WHERE source=? AND group_id=? ORDER BY sender,message_id""",arrayOf(header.source,header.groupId)).use{c->
            GroupArchiveCodec.write(output,header,sequence{while(c.moveToNext())yield(archivedMessage(header,c))},calls.asSequence())
        }
    }

    /** Password-authenticated archive only: NEVER call offer/createOwned/accept or queueText here. */
    fun restoreArchive(input:DataInputStream)=transaction{db->
        GroupArchiveCodec.read(input,{h->
            val args=arrayOf(h.source,h.groupId)
            val existing=archiveHeader(db,h.source,h.groupId)
            if(existing!=null){
                require(existing.owner==h.owner)
                if(existing.revision==h.revision)require(existing.title==h.title)
            }else{
                require(db.rawQuery("SELECT count(*) FROM group_archives",null).use{check(it.moveToFirst());it.getInt(0)}<MAX_GROUPS)
            }
            if(existing==null || h.revision>existing.revision){
                val title=h.title.toByteArray(Charsets.UTF_8)
                try{
                    val values=ContentValues().apply{
                        put("source",h.source);put("group_id",h.groupId);put("owner",h.owner);put("revision",h.revision)
                        put("title",protection.seal(title,"archive-title",h.source,h.groupId,h.owner,h.revision.toString()))
                    }
                    if(existing==null)check(db.insertOrThrow("group_archives",null,values)!=-1L)
                    else check(db.update("group_archives",values,"source=? AND group_id=?",args)==1)
                }finally{title.fill(0)}
            }
        },{h,m->
            val args=arrayOf(h.source,h.groupId,m.sender,m.id)
            val existing=db.rawQuery("""SELECT sender,message_id,revision,created,body FROM group_archive_text
                WHERE source=? AND group_id=? AND sender=? AND message_id=?""",args).use{c->
                if(c.moveToFirst())archivedMessage(h,c)else null
            }
            if(existing!=null)require(existing==m)
            else{
                require(db.rawQuery("SELECT count(*) FROM group_archive_text",null).use{check(it.moveToFirst());it.getInt(0)}<MAX_TEXT_ROWS)
                require(db.rawQuery("SELECT count(*) FROM group_archive_text WHERE source=? AND group_id=?",
                    arrayOf(h.source,h.groupId)).use{check(it.moveToFirst());it.getInt(0)}<GroupArchiveCodec.MAX_MESSAGES)
                val bytes=m.body.toByteArray(Charsets.UTF_8)
                try{check(db.insertOrThrow("group_archive_text",null,ContentValues().apply{
                    put("source",h.source);put("group_id",h.groupId);put("sender",m.sender);put("message_id",m.id)
                    put("revision",m.revision);put("created",m.time)
                    put("body",protection.seal(bytes,"archive-body",h.source,h.groupId,m.sender,m.id,m.revision.toString(),m.time.toString()))
                })!=-1L)}finally{bytes.fill(0)}
            }
        },{h,call->
            val args=arrayOf(h.source,h.groupId,call.sessionId,call.initiator)
            val existing=db.rawQuery("""SELECT session_id,initiator,started,detail FROM group_archive_calls
                WHERE source=? AND group_id=? AND session_id=? AND initiator=?""",args).use{c->
                if(c.moveToFirst())archivedCall(h,c)else null
            }
            if(existing!=null)require(existing==call)
            else{
                require(db.rawQuery("SELECT count(*) FROM group_archive_calls",null).use{check(it.moveToFirst());it.getInt(0)}<5000)
                require(db.rawQuery("SELECT count(*) FROM group_archive_calls WHERE source=? AND group_id=?",
                    arrayOf(h.source,h.groupId)).use{check(it.moveToFirst());it.getInt(0)}<GroupArchiveCodec.MAX_CALLS)
                val buffer=ByteArrayOutputStream()
                DataOutputStream(buffer).use{it.writeUTF(call.kind);it.writeUTF(call.outcome);it.writeLong(call.durationMs)}
                val clear=buffer.toByteArray()
                try{check(db.insertOrThrow("group_archive_calls",null,ContentValues().apply{
                    put("source",h.source);put("group_id",h.groupId);put("session_id",call.sessionId);put("initiator",call.initiator)
                    put("started",call.startedAt)
                    put("detail",protection.seal(clear,"archive-call",h.source,h.groupId,call.sessionId,call.initiator,call.startedAt.toString()))
                })!=-1L)}finally{clear.fill(0);buffer.reset()}
            }
        })
    }

    fun deleteArchive(header:GroupArchiveHeader)=transaction{db->
        require(archiveHeader(db,header.source,header.groupId)==header)
        val args=arrayOf(header.source,header.groupId)
        db.delete("group_archive_text","source=? AND group_id=?",args)
        db.delete("group_archive_calls","source=? AND group_id=?",args)
        check(db.delete("group_archives","source=? AND group_id=?",args)==1)
    }

    private fun <T> transaction(block: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val result = block(db)
            db.setTransactionSuccessful()
            return result
        } finally { db.endTransaction() }
    }

    private fun store(db: SQLiteDatabase, envelope: ByteArray, verified: VerifiedGroupRoster,
                      state: GroupLocalState, requiredRevision: Long, conflicted: Boolean) {
        val roster = verified.roster
        val values = ContentValues().apply {
            put("id", roster.groupId)
            put("owner", roster.ownerPin)
            put("envelope", protection.seal(envelope,"roster",roster.groupId,roster.ownerPin))
            put("state", state.name)
            put("required_revision", requiredRevision)
            put("conflicted", if (conflicted) 1 else 0)
        }
        check(db.insertWithOnConflict("groups", null, values, SQLiteDatabase.CONFLICT_REPLACE) != -1L)
    }

    private fun markConflict(db: SQLiteDatabase, id: String): RosterResult {
        check(db.update("groups", ContentValues().apply { put("conflicted", 1) },
            "id=?", arrayOf(id)) == 1)
        db.delete("group_roster_recovery","group_id=?",arrayOf(id))
        return RosterResult.CONFLICT
    }

    /** Remember authenticated future revisions so a later conflicting roster cannot silently replace them. */
    private fun witness(db: SQLiteDatabase, roster: GroupRoster): Boolean {
        val digest = MessageDigest.getInstance("SHA-256").digest(GroupRosterCodec.payload(roster))
        val args = arrayOf(roster.groupId, roster.revision.toString())
        val existing = db.rawQuery("SELECT digest FROM roster_witnesses WHERE group_id=? AND revision=?", args)
            .use { if (it.moveToFirst()) it.getBlob(0) else null }
        if (existing != null) return MessageDigest.isEqual(existing, digest)
        val count = db.rawQuery("SELECT count(*) FROM roster_witnesses WHERE group_id=?", arrayOf(roster.groupId))
            .use { check(it.moveToFirst()); it.getInt(0) }
        if (count >= MAX_GAP_WITNESSES) return false
        check(db.insertOrThrow("roster_witnesses", null, ContentValues().apply {
            put("group_id", roster.groupId)
            put("revision", roster.revision)
            put("digest", digest)
        }) != -1L)
        return true
    }

    private fun matchesWitness(db: SQLiteDatabase, roster: GroupRoster): Boolean =
        db.rawQuery("SELECT digest FROM roster_witnesses WHERE group_id=? AND revision=?",
            arrayOf(roster.groupId, roster.revision.toString())).use {
            !it.moveToFirst() || MessageDigest.isEqual(it.getBlob(0),
                MessageDigest.getInstance("SHA-256").digest(GroupRosterCodec.payload(roster)))
        }

    /** Remote invitations are staged, never automatically accepted. */
    fun offer(envelope: ByteArray, authenticatedOwnerPin: String): RosterResult {
        require(authenticatedOwnerPin != localPin && trusted(authenticatedOwnerPin))
        return applyRoster(envelope, authenticatedOwnerPin, false)
    }

    /** Only an explicit local create action may establish a locally owned group. */
    fun createOwned(envelope: ByteArray): RosterResult = applyRoster(envelope, localPin, true)

    /** Owner edits are separately signed with the existing identity. */
    fun updateOwned(envelope: ByteArray): RosterResult = applyRoster(envelope, localPin, false)

    private fun applyRoster(input: ByteArray, owner: String, creating: Boolean): RosterResult {
        require(input.size in 1..GroupRosterCodec.MAX_ENVELOPE)
        val envelope = input.copyOf()
        val next = GroupRosterCodec.verify(envelope, owner)
        val roster = next.roster
        return transaction { db ->
            require(trusted(owner))
            val previous = read(db, roster.groupId)
            if (previous == null) {
                require(localPin in roster.memberPins)
                require(owner != localPin || (creating && roster.revision == 1L))
                val count = db.rawQuery("SELECT count(*) FROM groups", null).use {
                    check(it.moveToFirst()); it.getInt(0)
                }
                require(count < MAX_GROUPS)
                store(db, envelope, next, if (creating) GroupLocalState.ACTIVE else GroupLocalState.PENDING,
                    roster.revision, false)
                if(creating) enqueueRoster(db, roster, envelope, roster.memberPins.toSet())
                return@transaction RosterResult.STORED
            }
            require(!creating && previous.verified.roster.ownerPin == owner)
            if (previous.conflicted) return@transaction RosterResult.CONFLICT
            val old = previous.verified.roster
            if (roster.revision < old.revision) return@transaction RosterResult.STALE
            if (roster.revision == old.revision) {
                if (GroupRosterCodec.canApply(previous.verified, next)) return@transaction RosterResult.UNCHANGED
                return@transaction markConflict(db, roster.groupId)
            }
            if (roster.revision != old.revision + 1) {
                if (!witness(db, roster)) return@transaction markConflict(db, roster.groupId)
                check(db.update("groups", ContentValues().apply {
                    put("required_revision", maxOf(previous.requiredRevision, roster.revision))
                }, "id=?", arrayOf(roster.groupId)) == 1)
                // Store only the highest witnessed remote revision, never an implicit acceptance.
                if(owner!=localPin && roster.revision>=previous.requiredRevision) {
                    check(db.insertWithOnConflict("group_roster_recovery",null,ContentValues().apply{
                        put("group_id",roster.groupId);put("revision",roster.revision)
                        put("envelope",protection.seal(envelope,"roster-recovery",roster.groupId,owner,roster.revision.toString()))
                    },SQLiteDatabase.CONFLICT_REPLACE)!=-1L)
                }
                return@transaction RosterResult.GAP
            }
            if (!matchesWitness(db, roster)) return@transaction markConflict(db, roster.groupId)
            require(GroupRosterCodec.canApply(previous.verified, next))
            val state = when {
                localPin !in roster.memberPins -> GroupLocalState.REMOVED
                localPin !in old.memberPins -> GroupLocalState.PENDING
                else -> previous.state
            }
            store(db, envelope, next, state, maxOf(previous.requiredRevision, roster.revision), false)
            if(owner==localPin) enqueueRoster(db,roster,envelope,(old.memberPins+roster.memberPins).toSet())
            db.delete("roster_witnesses", "group_id=? AND revision<=?",
                arrayOf(roster.groupId, roster.revision.toString()))
            db.delete("group_roster_recovery","group_id=? AND revision<=?",
                arrayOf(roster.groupId,roster.revision.toString()))
            RosterResult.STORED
        }
    }

    private data class RecoveryRow(val frame: ByteArray, val verified: VerifiedGroupRoster)

    private fun recovery(db: SQLiteDatabase, current: StoredGroup): RecoveryRow? {
        val old=current.verified.roster
        if(!GroupRecoveryPolicy.canReview(old.revision,current.requiredRevision,current.requiredRevision,
                current.conflicted,trusted(old.ownerPin),old.ownerPin==localPin))return null
        return db.rawQuery("SELECT revision,envelope FROM group_roster_recovery WHERE group_id=?",
            arrayOf(old.groupId)).use{cursor->
            if(!cursor.moveToFirst())null else {
                val revision=cursor.getLong(0)
                require(revision==current.requiredRevision)
                val frame=protection.open(cursor.getBlob(1),"roster-recovery",old.groupId,old.ownerPin,revision.toString())
                val verified=GroupRosterCodec.verify(frame,old.ownerPin)
                val roster=verified.roster
                require(roster.groupId==old.groupId && roster.revision==revision)
                val witness=db.rawQuery("SELECT digest FROM roster_witnesses WHERE group_id=? AND revision=?",
                    arrayOf(old.groupId,revision.toString())).use{
                    require(it.moveToFirst());it.getBlob(0)
                }
                require(MessageDigest.isEqual(witness,verified.rosterDigest()))
                RecoveryRow(frame,verified)
            }
        }
    }

    /** For an explicit user review; old v5 gaps gain a candidate only after receiving the signed frame again. */
    fun recoveryCandidate(id:String):GroupRecoveryOffer? = transaction{db->
        require(validId(id))
        val current=read(db,id)?:return@transaction null
        recovery(db,current)?.let{GroupRecoveryOffer(current.verified.roster.revision,it.verified)}
    }

    /** Accept a reviewed checkpoint, not the membership invitation. The skipped history is
     * never recreated or trusted, and all previous-revision queued text stays historical. */
    fun recoverGap(reviewed:GroupRecoveryOffer):GroupLocalState = transaction{db->
        val roster=reviewed.verified.roster
        val current=requireNotNull(read(db,roster.groupId))
        require(current.verified.roster.revision==reviewed.fromRevision)
        val candidate=requireNotNull(recovery(db,current))
        require(candidate.verified.samePayload(reviewed.verified))
        val state=GroupRecoveryPolicy.afterReview(localPin in roster.memberPins)
        store(db,candidate.frame,candidate.verified,state,roster.revision,false)
        db.delete("roster_witnesses","group_id=? AND revision<=?",arrayOf(roster.groupId,roster.revision.toString()))
        check(db.delete("group_roster_recovery","group_id=?",arrayOf(roster.groupId))==1)
        state
    }

    /** Durable owner-only fan-out. Removed members receive their removal revision, never later
     * revisions while absent. Do not invent missing history for pre-upgrade groups. */
    private fun enqueueRoster(db: SQLiteDatabase, roster: GroupRoster, frame: ByteArray, recipients: Set<String>) {
        require(roster.ownerPin==localPin)
        for(recipient in recipients.filter{it!=localPin}) {
            val count=db.rawQuery("SELECT count(*) FROM group_roster_outbox",null).use{check(it.moveToFirst());it.getInt(0)}
            require(count<MAX_ROSTER_OUTBOX) { "Roster outbox full; deliver pending updates first" }
            check(db.insertOrThrow("group_roster_outbox",null,ContentValues().apply{
                put("group_id",roster.groupId);put("recipient",recipient);put("revision",roster.revision)
                put("envelope",protection.seal(frame,"roster-outbox",roster.groupId,recipient,roster.revision.toString()))
            })!=-1L)
        }
    }

    fun pendingRosterRecipients():Set<String> = transaction{db->
        db.rawQuery("SELECT DISTINCT recipient FROM group_roster_outbox ORDER BY recipient",null).use{c->
            buildSet{while(c.moveToNext())if(trusted(c.getString(0)))add(c.getString(0))}
        }
    }

    /** Retry groups independently: a missing historical revision in one group must not
     * block deliveries for another group on the same paired device. */
    fun pendingRosterTargets():Set<Pair<String,String>> = transaction{db->
        db.rawQuery("SELECT DISTINCT group_id,recipient FROM group_roster_outbox ORDER BY group_id,recipient",null).use{c->
            buildSet{while(c.moveToNext())if(trusted(c.getString(1)))add(c.getString(0) to c.getString(1))}
        }
    }

    fun nextRoster(recipient:String,groupId:String?=null):PendingRoster? = transaction{db->
        require(recipient!=localPin && trusted(recipient))
        val where=if(groupId==null)"recipient=?" else "recipient=? AND group_id=?"
        val args=if(groupId==null)arrayOf(recipient)else { require(validId(groupId));arrayOf(recipient,groupId) }
        db.rawQuery("SELECT group_id,revision,envelope FROM group_roster_outbox WHERE $where ORDER BY group_id,revision LIMIT 1",args).use{c->
            if(!c.moveToFirst())null else {
                val id=c.getString(0);val rev=c.getLong(1)
                val frame=protection.open(c.getBlob(2),"roster-outbox",id,recipient,rev.toString())
                val verified=GroupRosterCodec.verify(frame,localPin).roster
                require(verified.groupId==id && verified.revision==rev)
                PendingRoster(id,recipient,rev,frame)
            }
        }
    }

    fun acknowledgeRoster(pending:PendingRoster,digest:ByteArray) = transaction{db->
        require(pending.recipient!=localPin && trusted(pending.recipient) && digest.size==32)
        val args=arrayOf(pending.groupId,pending.recipient,pending.revision.toString())
        val frame=db.rawQuery("SELECT envelope FROM group_roster_outbox WHERE group_id=? AND recipient=? AND revision=?",args).use{c->
            require(c.moveToFirst());protection.open(c.getBlob(0),"roster-outbox",pending.groupId,pending.recipient,pending.revision.toString())
        }
        require(MessageDigest.isEqual(frame,pending.frame) && MessageDigest.isEqual(digest,MessageDigest.getInstance("SHA-256").digest(frame)))
        check(db.delete("group_roster_outbox","group_id=? AND recipient=? AND revision=?",args)==1)
    }

    /** Caller must pass the exact verified offer that the user explicitly reviewed. */
    fun accept(reviewed: VerifiedGroupRoster) = decide(reviewed, GroupLocalState.ACTIVE)
    fun decline(reviewed: VerifiedGroupRoster) = decide(reviewed, GroupLocalState.DECLINED)

    private fun decide(reviewed: VerifiedGroupRoster, state: GroupLocalState) {
        val roster = reviewed.roster
        transaction { db ->
            val current = requireNotNull(read(db, roster.groupId))
            require(current.state == GroupLocalState.PENDING && !current.conflicted)
            require(current.requiredRevision == current.verified.roster.revision)
            require(trusted(roster.ownerPin) && localPin in roster.memberPins)
            require(current.verified.samePayload(reviewed))
            check(db.update("groups", ContentValues().apply { put("state", state.name) },
                "id=?", arrayOf(roster.groupId)) == 1)
        }
    }

    private fun permits(current: StoredGroup, peer: String, revision: Long): Boolean =
        current.state == GroupLocalState.ACTIVE && !current.conflicted &&
            current.requiredRevision == current.verified.roster.revision &&
            trusted(current.verified.roster.ownerPin) && trusted(peer) &&
            GroupRosterCodec.permitsTraffic(current.verified, localPin, peer, revision)

    /** Fail closed for unknown or stale revisions, unpaired peers, gaps and tombstones. */
    fun permitsTraffic(id: String, senderPin: String, revision: Long): Boolean {
        val current = get(id) ?: return false
        return permits(current, senderPin, revision)
    }

    private fun active(db: SQLiteDatabase, id: String): StoredGroup {
        require(validId(id))
        val current = requireNotNull(read(db, id))
        require(permits(current, localPin, current.verified.roster.revision))
        return current
    }

    private fun insertText(db: SQLiteDatabase, packet: GroupTextPacket, digest: ByteArray): Boolean {
        val args = arrayOf(packet.groupId, packet.senderPin, packet.messageId)
        val bodyBytes=packet.text.toByteArray(Charsets.UTF_8)
        try {
            val contentDigest=MessageDigest.getInstance("SHA-256").digest(bodyBytes)
            val deleted=db.rawQuery("SELECT revision,digest FROM group_text_deleted WHERE group_id=? AND sender=? AND message_id=?",args).use{
                if(it.moveToFirst())it.getLong(0) to it.getBlob(1) else null
            }
            if(deleted!=null){
                require(deleted.first==packet.revision) { "Expired group message ID was reused at another revision" }
                val witness=protection.open(deleted.second,"expired-text",packet.groupId,packet.senderPin,
                    packet.messageId,packet.revision.toString())
                try{
                    require(MessageDigest.isEqual(witness,contentDigest)) {
                        "Expired group message ID was reused with different content"
                    }
                }finally{witness.fill(0)}
                return false
            }
            val existing = db.rawQuery(
                "SELECT revision,digest,body FROM group_text WHERE group_id=? AND sender=? AND message_id=?", args
            ).use {
                if (!it.moveToFirst()) false else {
                    require(it.getLong(0) == packet.revision &&
                        MessageDigest.isEqual(it.getBlob(1), digest) && text(packet.groupId,packet.senderPin,packet.messageId,it.getBlob(2)) == packet.text)
                    true
                }
            }
            if (existing) return false
            val total = db.rawQuery("SELECT count(*) FROM group_text", null).use {
                check(it.moveToFirst()); it.getInt(0)
            }
            val count = db.rawQuery("SELECT count(*) FROM group_text WHERE group_id=?", arrayOf(packet.groupId)).use {
                check(it.moveToFirst()); it.getInt(0)
            }
            require(total < MAX_TEXT_ROWS && count < MAX_TEXT_PER_GROUP) { "Group history limit reached" }
            val created=System.currentTimeMillis()
            check(db.insertOrThrow("group_text", null, ContentValues().apply {
                put("group_id", packet.groupId)
                put("sender", packet.senderPin)
                put("message_id", packet.messageId)
                put("revision", packet.revision)
                put("digest", digest)
                put("body", protection.seal(bodyBytes,"text",packet.groupId,packet.senderPin,packet.messageId))
                put("created", created)
            }) != -1L)
            val days=expiryDays(db,packet.groupId)
            if(days>0)check(db.insertOrThrow("group_text_expiry",null,ContentValues().apply{
                put("group_id",packet.groupId);put("sender",packet.senderPin);put("message_id",packet.messageId)
                put("days",days)
                put("expires",GroupRetentionPolicy.initialDeadline(days,created,packet.senderPin==localPin))
            })!=-1L)
            return true
        } finally { bodyBytes.fill(0) }
    }

    /** Store one local text and its full recipient set atomically. No implicit forwarding. */
    fun queueText(id: String, text: String): String = transaction { db ->
        val current = active(db, id)
        val roster = current.verified.roster
        val recipients = roster.memberPins.filter { it != localPin }
        require(recipients.isNotEmpty() && recipients.all { permits(current, it, roster.revision) })
        val messageId = UUID.randomUUID().toString()
        val packet = GroupTextPacket(id, roster.revision, localPin, recipients.first(), messageId, text)
        GroupPacketCodec.encode(packet, current.verified, localPin)
        check(insertText(db, packet, current.verified.rosterDigest()))
        for (recipient in recipients) {
            check(db.insertOrThrow("group_delivery", null, ContentValues().apply {
                put("group_id", id)
                put("message_id", messageId)
                put("recipient", recipient)
                put("delivered", 0)
            }) != -1L)
        }
        messageId
    }

    /** A successful return permits a transport ACK only for this authenticated channel.
     * Duplicate exact current-revision packets are idempotent; conflicting IDs are rejected.
     */
    fun receiveText(id: String, frame: ByteArray, authenticatedSenderPin: String): Boolean =
        receiveTextResult(id, frame, authenticatedSenderPin).inserted

    /** Notification decision shares the successful insertion transaction; mute never prevents ACK. */
    fun receiveTextResult(id: String, frame: ByteArray, authenticatedSenderPin: String): GroupReceiveResult {
        require(frame.size in 1..GroupPacketCodec.MAX_PACKET)
        val input = frame.copyOf()
        return transaction { db ->
            val current = active(db, id)
            require(permits(current, authenticatedSenderPin, current.verified.roster.revision))
            val packet = GroupPacketCodec.decode(input, current.verified, authenticatedSenderPin, localPin)
            require(packet.groupId == id)
            val inserted = insertText(db, packet, current.verified.rosterDigest())
            GroupReceiveResult(inserted, inserted && !muted(db, id))
        }
    }

    /** Only exact current-roster packets are eligible. Old queued revisions remain history,
     * never silently retargeted to a changed membership. Recheck before any future socket write.
     */
    fun pendingText(id: String, recipient: String): List<PendingGroupText> = transaction { db ->
        val current = active(db, id)
        val revision = current.verified.roster.revision
        require(recipient != localPin && permits(current, recipient, revision))
        db.rawQuery("""SELECT t.message_id,t.body,t.digest FROM group_text t
            JOIN group_delivery d ON t.group_id=d.group_id AND t.message_id=d.message_id
            WHERE t.group_id=? AND t.sender=? AND t.revision=? AND d.recipient=? AND d.delivered=0
            ORDER BY t.created,t.message_id LIMIT 25""",
            arrayOf(id, localPin, revision.toString(), recipient)).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    require(MessageDigest.isEqual(cursor.getBlob(2), current.verified.rosterDigest()))
                    val packet = GroupTextPacket(id, revision, localPin, recipient, cursor.getString(0), text(id,localPin,cursor.getString(0),cursor.getBlob(1)))
                    add(PendingGroupText(packet.messageId, revision,
                        GroupPacketCodec.encode(packet, current.verified, localPin)))
                }
            }
        }
    }

    /** Transport must supply the certificate pin of the recipient that actually ACKed the frame.
     * An ACK from another member cannot change this member's delivery row.
     */
    fun acknowledgeText(id: String, messageId: String, revision: Long, frameDigest: ByteArray,
                        authenticatedRecipientPin: String) = transaction { db ->
        require(validId(messageId) && frameDigest.size == 32)
        val current = active(db, id)
        require(authenticatedRecipientPin != localPin && permits(current, authenticatedRecipientPin, revision))
        val text = db.rawQuery("""SELECT t.body,t.digest FROM group_text t JOIN group_delivery d
            ON t.group_id=d.group_id AND t.message_id=d.message_id
            WHERE t.group_id=? AND t.sender=? AND t.message_id=? AND t.revision=? AND d.recipient=?""",
            arrayOf(id, localPin, messageId, revision.toString(), authenticatedRecipientPin)).use {
            require(it.moveToFirst())
            require(MessageDigest.isEqual(it.getBlob(1), current.verified.rosterDigest()))
            text(id,localPin,messageId,it.getBlob(0))
        }
        val frame = GroupPacketCodec.encode(GroupTextPacket(id, revision, localPin,
            authenticatedRecipientPin, messageId, text), current.verified, localPin)
        require(MessageDigest.isEqual(frameDigest, MessageDigest.getInstance("SHA-256").digest(frame)))
        check(db.update("group_delivery", ContentValues().apply { put("delivered", 1) },
            "group_id=? AND message_id=? AND recipient=?", arrayOf(id, messageId, authenticatedRecipientPin)) == 1)
        val pending=db.rawQuery("""SELECT 1 FROM group_delivery
            WHERE group_id=? AND message_id=? AND delivered=0 LIMIT 1""",arrayOf(id,messageId)).use{it.moveToFirst()}
        if(!pending){
            val expiry=db.rawQuery("""SELECT days,expires FROM group_text_expiry
                WHERE group_id=? AND sender=? AND message_id=?""",arrayOf(id,localPin,messageId)).use{c->
                if(c.moveToFirst())c.getInt(0) to c.getLong(1) else null
            }
            if(expiry!=null && expiry.second==0L){
                val deadline=requireNotNull(GroupRetentionPolicy.startOutgoing(expiry.first,System.currentTimeMillis(),true))
                check(db.update("group_text_expiry",ContentValues().apply{put("expires",deadline)},
                    "group_id=? AND sender=? AND message_id=? AND expires=0",
                    arrayOf(id,localPin,messageId))==1)
            }
        }
    }

    /** No network from the store. Only current active rosters with at least one pending recipient. */
    fun pendingGroupIds():Set<String> = transaction{db->
        val ids=db.rawQuery("""SELECT DISTINCT g.id FROM groups g JOIN group_text t ON t.group_id=g.id
            JOIN group_delivery d ON d.group_id=t.group_id AND d.message_id=t.message_id
            WHERE g.state='ACTIVE' AND g.conflicted=0 AND t.sender=? AND d.delivered=0""",arrayOf(localPin))
            .use{cursor->buildSet{while(cursor.moveToNext())add(cursor.getString(0))}}
        ids.filterTo(linkedSetOf()){id->
            val current=read(db,id)?:return@filterTo false
            val revision=current.verified.roster.revision
            permits(current,localPin,revision) && db.rawQuery("""SELECT DISTINCT d.recipient FROM group_delivery d
                JOIN group_text t ON t.group_id=d.group_id AND t.message_id=d.message_id
                WHERE t.group_id=? AND t.sender=? AND t.revision=? AND d.delivered=0""",
                arrayOf(id,localPin,revision.toString())).use{cursor->
                var eligible=false
                while(cursor.moveToNext())if(permits(current,cursor.getString(0),revision)){eligible=true;break}
                eligible
            }
        }
    }

    fun deliveryCounts(id: String, messageId: String): Pair<Int, Int> {
        require(validId(id) && validId(messageId))
        return readableDatabase.rawQuery(
            "SELECT count(*),coalesce(sum(delivered),0) FROM group_delivery WHERE group_id=? AND message_id=?",
            arrayOf(id, messageId)).use { check(it.moveToFirst()); it.getInt(1) to it.getInt(0) }
    }

    private data class ExpiringGroupText(
        val groupId:String,val sender:String,val messageId:String,val revision:Long,
        val encryptedBody:ByteArray,val expiresAt:Long
    )

    /** Local-only bounded expiry. Unacknowledged outgoing group texts are never removed. */
    fun expireDue(now:Long=System.currentTimeMillis()):Int = transaction{db->
        require(now>=0)
        val tombstones=db.rawQuery("SELECT count(*) FROM group_text_deleted",null).use{
            check(it.moveToFirst());it.getInt(0)
        }
        val limit=GroupRetentionPolicy.batchLimit(tombstones)
        if(limit==0)return@transaction 0
        val due=db.rawQuery("""SELECT t.group_id,t.sender,t.message_id,t.revision,t.body,e.expires
            FROM group_text t JOIN group_text_expiry e
              ON e.group_id=t.group_id AND e.sender=t.sender AND e.message_id=t.message_id
            WHERE e.expires>0 AND e.expires<=? AND NOT EXISTS(
                SELECT 1 FROM group_delivery d WHERE d.group_id=t.group_id
                    AND d.message_id=t.message_id AND d.delivered=0)
            ORDER BY e.expires,t.created,t.message_id LIMIT $limit""",arrayOf(now.toString())).use{c->
            buildList{
                while(c.moveToNext())add(ExpiringGroupText(c.getString(0),c.getString(1),c.getString(2),
                    c.getLong(3),c.getBlob(4),c.getLong(5)))
            }
        }
        var removed=0
        for(row in due){
            if(!GroupRetentionPolicy.canDelete(row.expiresAt,now,false))continue
            try {
                val clear=protection.open(row.encryptedBody,"text",row.groupId,row.sender,row.messageId)
                try {
                    val digest=MessageDigest.getInstance("SHA-256").digest(clear)
                    try {
                        val protectedDigest=protection.seal(digest,"expired-text",row.groupId,row.sender,
                            row.messageId,row.revision.toString())
                        try {
                            check(db.insertOrThrow("group_text_deleted",null,ContentValues().apply{
                                put("group_id",row.groupId);put("sender",row.sender);put("message_id",row.messageId)
                                put("revision",row.revision);put("digest",protectedDigest);put("deleted",now)
                            })!=-1L)
                        } finally { protectedDigest.fill(0) }
                    } finally { digest.fill(0) }
                } finally { clear.fill(0) }
            } finally { row.encryptedBody.fill(0) }
            check(db.delete("group_text","group_id=? AND sender=? AND message_id=?",
                arrayOf(row.groupId,row.sender,row.messageId))==1)
            // The AFTER DELETE trigger removes expiry metadata and per-recipient delivery rows.
            removed++
        }
        removed
    }

    companion object {
        const val MAX_TEXT_ROWS = 2048
        const val MAX_TEXT_PER_GROUP = 256
        const val MAX_GROUPS = 128 // includes retained tombstones; no silent eviction
        const val MAX_ROSTER_OUTBOX = 4096 // bounded signed revisions; no silent eviction
        const val MAX_GAP_WITNESSES = 16 // overflow suspends group for reviewed recovery
    }
}
