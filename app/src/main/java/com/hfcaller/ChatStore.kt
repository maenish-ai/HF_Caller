package com.hfcaller

import android.content.Context
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.UUID
import java.security.MessageDigest

internal const val MAX_IMAGE = 700_000
internal const val MAX_TEXT = 16_384

internal data class Message(
    val id: String,
    val peer: String,
    val kind: Int,
    val bytes: ByteArray,
    val outgoing: Boolean,
    val delivered: Boolean,
    val time: Long,
    val edited: Boolean = false,
    val mutationPending: Boolean = false,
    val historical:Boolean=false,
    val storageRowId:Long=0L
)

internal data class PendingMessageRef(val id: String, val kind: Int)

internal data class ChatPreferences(val pinned: Boolean = false, val archived: Boolean = false,
                                    val blocked: Boolean = false, val unread: Int = 0)

/** Capture the original row boundary: older pages remain accessible if the anchor is deleted. */
internal data class MessageCursor(val id: String, val outgoing: Boolean, val time: Long, val storageRowId:Long=0L) {
    constructor(message: Message) : this(message.id, message.outgoing, message.time,message.storageRowId)
}

internal class ChatStore(context: Context, name: String = "hfcaller.db") : SQLiteOpenHelper(context, name, null, 13) {
    private val protection=LocalRecordCipher("chat:"+name)
    override fun onConfigure(db:SQLiteDatabase){
        super.onConfigure(db)
        db.rawQuery("PRAGMA secure_delete=ON",null).use{check(it.moveToFirst() && it.getInt(0)==1)}
    }
    override fun onOpen(db:SQLiteDatabase){
        super.onOpen(db)
        val exists=db.rawQuery("""SELECT EXISTS(SELECT 1 FROM messages) OR EXISTS(SELECT 1 FROM drafts)
            OR EXISTS(SELECT 1 FROM message_mutations)""",null).use{check(it.moveToFirst());it.getInt(0)!=0}
        if(exists)protection.requireExistingKey()
    }
    private fun protectMessage(pin:String,outgoing:Boolean,id:String,kind:Int,bytes:ByteArray)=
        protection.seal(bytes,"message",pin,outgoing.toString(),id,kind.toString())
    private fun clearMessage(pin:String,outgoing:Boolean,id:String,kind:Int,bytes:ByteArray)=
        protection.open(bytes,"message",pin,outgoing.toString(),id,kind.toString())
    private fun protectMutation(pin:String,outgoing:Boolean,id:String,bytes:ByteArray)=
        protection.seal(bytes,"mutation",pin,outgoing.toString(),id)
    private fun clearMutation(pin:String,outgoing:Boolean,id:String,bytes:ByteArray)=
        protection.open(bytes,"mutation",pin,outgoing.toString(),id)

    private data class MigrationRow(val row:Long,val pin:String,val outgoing:Boolean,val id:String,val kind:Int,val bytes:ByteArray)
    private fun migrateEncryptedContent(db:SQLiteDatabase){
        // SQLiteOpenHelper wraps upgrade in a transaction. Bounded, stable row iteration.
        for(table in listOf("messages","message_mutations","drafts")){
            var last=Long.MIN_VALUE
            val column=if(table=="messages")"bytes" else "body"
            val select=when(table){
                "messages"->"rowid,peer,outgoing,id,kind,bytes"
                "message_mutations"->"rowid,peer,outgoing,id,0,body"
                else->"rowid,peer,0,'',0,body"
            }
            while(true){
                val row=db.rawQuery("SELECT $select FROM $table WHERE rowid>? ORDER BY rowid LIMIT 1",arrayOf(last.toString())).use{c->
                    if(!c.moveToFirst())null else MigrationRow(c.getLong(0),c.getString(1),c.getInt(2)!=0,c.getString(3),c.getInt(4),
                        if(table=="drafts")c.getString(5).toByteArray(Charsets.UTF_8)else c.getBlob(5))
                }?:break
                val encrypted=when(table){
                    "messages"->protectMessage(row.pin,row.outgoing,row.id,row.kind,row.bytes)
                    "message_mutations"->protectMutation(row.pin,row.outgoing,row.id,row.bytes)
                    else->protection.seal(row.bytes,"draft",row.pin)
                }
                check(db.update(table,ContentValues().apply{put(column,encrypted)},"rowid=?",arrayOf(row.row.toString()))==1)
                last=row.row
            }
        }
    }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE peers (number TEXT PRIMARY KEY, pin TEXT UNIQUE NOT NULL, invitation TEXT NOT NULL)")
        db.execSQL("""CREATE TABLE messages (
            id TEXT NOT NULL, peer TEXT NOT NULL, kind INTEGER NOT NULL, bytes BLOB NOT NULL,
            outgoing INTEGER NOT NULL, delivered INTEGER NOT NULL, time INTEGER NOT NULL,
            PRIMARY KEY(peer, outgoing, id))""")
        db.execSQL("CREATE INDEX messages_peer_time ON messages(peer, time)")
        createDrafts(db)
        createChatPreferences(db)
        createConversationState(db)
        createMessageMutations(db)
        createCallHistory(db)
        createMessageSignals(db)
        createHistoricalMessages(db)
        createRetention(db)
        createQueryIndexes(db)
        createSharedExpiry(db)
        createAutoExpiry(db)
    }

    // Partial indexes cover queue and content-kind scans without storing decrypted content.
    private fun createQueryIndexes(db:SQLiteDatabase) {
        db.execSQL("CREATE INDEX IF NOT EXISTS messages_pending_peer_time ON messages(peer,time) WHERE outgoing=1 AND delivered=0")
        db.execSQL("CREATE INDEX IF NOT EXISTS messages_text_peer_time ON messages(peer,time) WHERE kind=1")
        db.execSQL("CREATE INDEX IF NOT EXISTS messages_media_peer_time ON messages(peer,time) WHERE kind IN (2,3)")
    }

    private fun createDrafts(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS drafts (peer TEXT PRIMARY KEY NOT NULL, body TEXT NOT NULL)")
    }

    private fun createChatPreferences(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS muted_chats (peer TEXT PRIMARY KEY NOT NULL)")
    }

    private fun createConversationState(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS conversation_state (
            peer TEXT PRIMARY KEY NOT NULL, pinned INTEGER NOT NULL DEFAULT 0,
            archived INTEGER NOT NULL DEFAULT 0, blocked INTEGER NOT NULL DEFAULT 0,
            unread INTEGER NOT NULL DEFAULT 0
        )""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS deleted_messages (
            peer TEXT NOT NULL, outgoing INTEGER NOT NULL, id TEXT NOT NULL,
            kind INTEGER NOT NULL, digest BLOB NOT NULL,
            PRIMARY KEY(peer,outgoing,id)
        )""")
    }

    private fun createMessageMutations(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS message_mutations (
            peer TEXT NOT NULL, outgoing INTEGER NOT NULL, id TEXT NOT NULL,
            revision INTEGER NOT NULL, action INTEGER NOT NULL, body BLOB NOT NULL,
            base_digest BLOB NOT NULL, frame_digest BLOB NOT NULL, pending INTEGER NOT NULL,
            PRIMARY KEY(peer,outgoing,id)
        )""")
        db.execSQL("CREATE INDEX IF NOT EXISTS mutations_pending ON message_mutations(peer,pending)")
    }

    private fun createCallHistory(db:SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS call_history (
            id TEXT PRIMARY KEY NOT NULL, peer TEXT NOT NULL, outgoing INTEGER NOT NULL,
            kind TEXT NOT NULL, outcome TEXT NOT NULL, started INTEGER NOT NULL, duration INTEGER NOT NULL
        )""")
    }

    fun recordCall(record:CallRecord) {
        require(validPin(record.peerPin) && UUID.fromString(record.id).toString()==record.id)
        require(record.durationMs>=0 && record.startedAt>0)
        val db=writableDatabase
        db.beginTransaction()
        try {
            check(db.insertOrThrow("call_history",null,ContentValues().apply {
                put("id",record.id);put("peer",record.peerPin);put("outgoing",if(record.outgoing)1 else 0)
                put("kind",record.kind.name);put("outcome",record.outcome.name)
                put("started",record.startedAt);put("duration",record.durationMs)
            })!=-1L)
            db.execSQL("DELETE FROM call_history WHERE rowid NOT IN (SELECT rowid FROM call_history ORDER BY started DESC,rowid DESC LIMIT 500)")
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }

    fun callHistory():List<CallRecord> = readableDatabase.rawQuery(
        "SELECT id,peer,outgoing,kind,outcome,started,duration FROM call_history ORDER BY started DESC,rowid DESC LIMIT 500",null
    ).use{cursor->
        buildList{
            while(cursor.moveToNext())add(CallRecord(cursor.getString(0),cursor.getString(1),cursor.getInt(2)!=0,
                CallKind.valueOf(cursor.getString(3)),CallOutcome.valueOf(cursor.getString(4)),cursor.getLong(5),cursor.getLong(6)))
        }
    }
    fun clearCallHistory(){writableDatabase.delete("call_history",null,null)}

    override fun onUpgrade(db: SQLiteDatabase, previous: Int, current: Int) {
        if (previous < 2) createDrafts(db)
        if (previous < 3) createChatPreferences(db)
        if (previous < 4) createConversationState(db)
        if (previous < 5) createMessageMutations(db)
        if (previous < 6) createCallHistory(db)
        if (previous < 7) createMessageSignals(db)
        if (previous < 8) createHistoricalMessages(db)
        if (previous < 9) createRetention(db)
        if (previous < 10) migrateEncryptedContent(db)
        if (previous < 11) createQueryIndexes(db)
        if (previous < 12) createSharedExpiry(db)
        if (previous < 13) createAutoExpiry(db)
    }

    private fun createAutoExpiry(db:SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS auto_expiry_mode(peer TEXT PRIMARY KEY NOT NULL,days INTEGER NOT NULL CHECK(days IN (1,7,30)))")
        db.execSQL("""CREATE TABLE IF NOT EXISTS auto_expiry_queue(
            peer TEXT NOT NULL,id TEXT NOT NULL,days INTEGER NOT NULL CHECK(days IN (1,7,30)),
            state TEXT NOT NULL CHECK(state IN ('WAITING','ATTEMPTING','CONFIRMED','DECLINED','UNCONFIRMED','CANCELLED')),
            PRIMARY KEY(peer,id))""")
        db.execSQL("CREATE INDEX IF NOT EXISTS auto_expiry_waiting ON auto_expiry_queue(state,peer)")
        db.execSQL("CREATE INDEX IF NOT EXISTS auto_expiry_peer_waiting ON auto_expiry_queue(peer,state)")
        db.execSQL("CREATE INDEX IF NOT EXISTS messages_auto_expiry_due ON messages(peer,time) WHERE outgoing=1 AND delivered=1")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS auto_expiry_remove_message AFTER DELETE ON messages
            WHEN OLD.outgoing=1 BEGIN DELETE FROM auto_expiry_queue WHERE peer=OLD.peer AND id=OLD.id; END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS auto_expiry_stop_mode AFTER DELETE ON auto_expiry_mode
            BEGIN UPDATE auto_expiry_queue SET state=CASE state WHEN 'WAITING' THEN 'CANCELLED' ELSE 'UNCONFIRMED' END
            WHERE peer=OLD.peer AND state IN ('WAITING','ATTEMPTING'); END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS auto_expiry_unlink AFTER DELETE ON peers
            BEGIN DELETE FROM auto_expiry_mode WHERE peer=OLD.pin; END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS auto_expiry_block AFTER UPDATE OF blocked ON conversation_state
            WHEN NEW.blocked=1 BEGIN DELETE FROM auto_expiry_mode WHERE peer=NEW.peer; END""")
    }

    private fun createSharedExpiry(db:SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS shared_expiry_opt_in(peer TEXT PRIMARY KEY NOT NULL)")
        db.execSQL("""CREATE TABLE IF NOT EXISTS shared_expiry_receipts(
            peer TEXT NOT NULL,outgoing INTEGER NOT NULL,id TEXT NOT NULL,days INTEGER NOT NULL CHECK(days IN (1,7,30)),
            PRIMARY KEY(peer,outgoing,id))""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS shared_expiry_unlink AFTER DELETE ON peers
            BEGIN DELETE FROM shared_expiry_opt_in WHERE peer=OLD.pin; END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS shared_expiry_block AFTER UPDATE OF blocked ON conversation_state
            WHEN NEW.blocked=1 BEGIN DELETE FROM shared_expiry_opt_in WHERE peer=NEW.peer; END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS shared_expiry_remove_receipt AFTER DELETE ON messages
            BEGIN DELETE FROM shared_expiry_receipts WHERE peer=OLD.peer AND outgoing=OLD.outgoing AND id=OLD.id; END""")
    }

    private fun createRetention(db:SQLiteDatabase){
        db.execSQL("CREATE TABLE IF NOT EXISTS typing_opt_in(peer TEXT PRIMARY KEY NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS local_retention(peer TEXT PRIMARY KEY NOT NULL,ttl INTEGER NOT NULL)")
        db.execSQL("""CREATE TABLE IF NOT EXISTS message_expiry(
            peer TEXT NOT NULL,outgoing INTEGER NOT NULL,id TEXT NOT NULL,ttl INTEGER NOT NULL,expires INTEGER NOT NULL,
            PRIMARY KEY(peer,outgoing,id))""")
        db.execSQL("CREATE INDEX IF NOT EXISTS message_expiry_due ON message_expiry(expires)")
    }
    fun typingEnabled(pin:String):Boolean=readableDatabase.rawQuery(
        "SELECT 1 FROM typing_opt_in WHERE peer=?",arrayOf(pin)).use{it.moveToFirst()}
    fun setTyping(pin:String,enabled:Boolean){
        require(validPin(pin))
        if(enabled)writableDatabase.insertWithOnConflict("typing_opt_in",null,ContentValues().apply{put("peer",pin)},SQLiteDatabase.CONFLICT_IGNORE)
        else writableDatabase.delete("typing_opt_in","peer=?",arrayOf(pin))
    }
    fun retentionDays(pin:String):Int=readableDatabase.rawQuery(
        "SELECT ttl FROM local_retention WHERE peer=?",arrayOf(pin)).use{if(it.moveToFirst())it.getInt(0)else 0}
    fun setRetentionDays(pin:String,days:Int){
        require(validPin(pin)&&days in listOf(0,1,7,30))
        val db=writableDatabase
        db.beginTransaction()
        try{
            if(days==0)db.delete("local_retention","peer=?",arrayOf(pin))
            else check(db.insertWithOnConflict("local_retention",null,ContentValues().apply{put("peer",pin);put("ttl",days)},SQLiteDatabase.CONFLICT_REPLACE)!=-1L)
            // Changes affect future messages only. Cancel outstanding local expiry on explicit opt-out.
            if(days==0){
                db.delete("auto_expiry_mode","peer=?",arrayOf(pin))
                db.update("auto_expiry_queue",ContentValues().apply{put("state",AutoExpiryState.UNCONFIRMED.name)},
                    "peer=? AND state='CONFIRMED'",arrayOf(pin))
                db.delete("message_expiry","peer=?",arrayOf(pin))
            }
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }
    fun autoExpiryDays(pin:String):Int {
        require(validPin(pin))
        return readableDatabase.rawQuery("SELECT days FROM auto_expiry_mode WHERE peer=?",arrayOf(pin))
            .use{if(it.moveToFirst())it.getInt(0)else 0}
    }

    fun setAutoExpiryDays(pin:String,days:Int) {
        require(validPin(pin) && AutoExpiryPolicy.validMode(days))
        val db=writableDatabase;db.beginTransaction()
        try {
            if(days==0)db.delete("auto_expiry_mode","peer=?",arrayOf(pin))
            else {
                require(canCommunicate(pin))
                val updated=db.update("auto_expiry_mode",ContentValues().apply{put("days",days)},"peer=?",arrayOf(pin))
                if(updated==0)check(db.insertOrThrow("auto_expiry_mode",null,ContentValues().apply{
                    put("peer",pin);put("days",days)
                })!=-1L)
            }
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }

    private fun queueAutoExpiry(db:SQLiteDatabase,message:Message){
        val days=autoExpiryDays(message.peer)
        if(days==0 || !canCommunicate(message.peer))return
        check(db.insertOrThrow("auto_expiry_queue",null,ContentValues().apply{
            put("peer",message.peer);put("id",message.id);put("days",days)
            put("state",AutoExpiryState.WAITING.name)
        })!=-1L)
    }

    fun autoExpiryStatus(pin:String,id:String):AutoExpiryStatus? =
        readableDatabase.rawQuery("""SELECT q.days,q.state FROM auto_expiry_queue q
            JOIN messages m ON m.peer=q.peer AND m.id=q.id AND m.outgoing=1
            WHERE q.peer=? AND q.id=? AND NOT EXISTS(
                SELECT 1 FROM historical_messages h WHERE h.peer=m.peer AND h.id=m.id AND h.outgoing=1)""",
            arrayOf(pin,id)).use{if(it.moveToFirst())AutoExpiryStatus(it.getInt(0),
                AutoExpiryPolicy.displayed(AutoExpiryState.valueOf(it.getString(1))))else null}

    fun sharedExpiryEnabled(pin:String):Boolean {
        require(validPin(pin))
        return readableDatabase.rawQuery("SELECT 1 FROM shared_expiry_opt_in WHERE peer=?",arrayOf(pin))
            .use{it.moveToFirst()}
    }

    fun setSharedExpiry(pin:String,enabled:Boolean) {
        require(validPin(pin))
        val db=writableDatabase;db.beginTransaction()
        try {
            if(enabled){
                require(canCommunicate(pin))
                db.insertWithOnConflict("shared_expiry_opt_in",null,ContentValues().apply{put("peer",pin)},SQLiteDatabase.CONFLICT_IGNORE)
            }else db.delete("shared_expiry_opt_in","peer=?",arrayOf(pin))
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }

    private fun expiryArgs(pin:String,outgoing:Boolean,id:String)=arrayOf(pin,if(outgoing)"1" else "0",id)

    private fun existingExpiry(db:SQLiteDatabase,args:Array<String>):BackupExpiry? =
        db.rawQuery("SELECT ttl,expires FROM message_expiry WHERE peer=? AND outgoing=? AND id=?",args)
            .use{if(it.moveToFirst())BackupExpiry(it.getInt(0),it.getLong(1))else null}

    private fun sharedDays(db:SQLiteDatabase,args:Array<String>):Int? =
        db.rawQuery("SELECT days FROM shared_expiry_receipts WHERE peer=? AND outgoing=? AND id=?",args)
            .use{if(it.moveToFirst())it.getInt(0)else null}

    private fun originalExpiryRequest(db:SQLiteDatabase,pin:String,outgoing:Boolean,id:String,days:Int):SharedExpiryRequest? {
        require(days in SharedExpiryPolicy.durations && UUID.fromString(id).toString()==id)
        if(!canCommunicate(pin)||isHistorical(db,pin,outgoing,id))return null
        return db.rawQuery("SELECT kind,bytes FROM messages WHERE peer=? AND outgoing=? AND id=? AND delivered=1",
            expiryArgs(pin,outgoing,id)).use{c->
            if(!c.moveToFirst())null else {
                val kind=c.getInt(0)
                val bytes=clearMessage(pin,outgoing,id,kind,c.getBlob(1))
                try{SharedExpiryRequest(id,kind,days,SharedExpiryWire.hash(bytes))}
                finally{bytes.fill(0)}
            }
        }
    }

    fun pendingAutoExpiryPins():Set<String> = readableDatabase.rawQuery("""SELECT DISTINCT q.peer
        FROM auto_expiry_queue q JOIN auto_expiry_mode mode ON mode.peer=q.peer
        JOIN messages m ON m.peer=q.peer AND m.id=q.id AND m.outgoing=1
        JOIN peers p ON p.pin=q.peer LEFT JOIN conversation_state s ON s.peer=q.peer
        WHERE q.state='WAITING' AND m.delivered=1 AND coalesce(s.blocked,0)=0
        AND NOT EXISTS(SELECT 1 FROM historical_messages h WHERE h.peer=m.peer AND h.id=m.id AND h.outgoing=1)""",null)
        .use{c->buildSet{while(c.moveToNext())add(c.getString(0))}}

    private fun updateAutoExpiry(db:SQLiteDatabase,pin:String,id:String,from:AutoExpiryState,to:AutoExpiryState):Boolean =
        db.update("auto_expiry_queue",ContentValues().apply{put("state",to.name)},
            "peer=? AND id=? AND state=?",arrayOf(pin,id,from.name))==1

    /** Consume one durable attempt before touching the network. No automatic replay after ambiguity. */
    fun claimAutoExpiry(pin:String):SharedExpiryRequest? {
        val db=writableDatabase;db.beginTransaction()
        try {
            if(!canCommunicate(pin) || autoExpiryDays(pin)==0){db.setTransactionSuccessful();return null}
            data class Candidate(val id:String,val days:Int,val state:AutoExpiryState,
                                 val delivered:Boolean,val historical:Boolean)
            repeat(AutoExpiryPolicy.MAX_PER_SCAN){
                val row=db.rawQuery("""SELECT q.id,q.days,q.state,m.delivered,
                    EXISTS(SELECT 1 FROM historical_messages h WHERE h.peer=m.peer AND h.id=m.id AND h.outgoing=1)
                    FROM auto_expiry_queue q JOIN messages m ON m.peer=q.peer AND m.id=q.id AND m.outgoing=1
                    WHERE q.peer=? AND q.state='WAITING' AND m.delivered=1
                    ORDER BY m.time,m.rowid LIMIT 1""",arrayOf(pin)).use{c->
                    if(c.moveToFirst())Candidate(c.getString(0),c.getInt(1),AutoExpiryState.valueOf(c.getString(2)),
                        c.getInt(3)!=0,c.getInt(4)!=0) else null
                }
                if(row==null){db.setTransactionSuccessful();return null}
                val (id,days)=row
                if(!row.delivered){
                    db.setTransactionSuccessful()
                    return null
                }
                if(!AutoExpiryPolicy.claimable(row.state,row.delivered,row.historical,canCommunicate(pin),autoExpiryDays(pin))){
                    check(updateAutoExpiry(db,pin,id,AutoExpiryState.WAITING,AutoExpiryState.CANCELLED))
                    return@repeat
                }
                val args=expiryArgs(pin,true,id)
                val previous=sharedDays(db,args)
                val existing=existingExpiry(db,args)
                val request=originalExpiryRequest(db,pin,true,id,days)
                if(previous!=null || request==null){
                    val next=if(previous==days && existing!=null && existing.expires>0)
                        AutoExpiryState.CONFIRMED else AutoExpiryState.CANCELLED
                    check(updateAutoExpiry(db,pin,id,AutoExpiryState.WAITING,next))
                }else{
                    check(updateAutoExpiry(db,pin,id,AutoExpiryState.WAITING,AutoExpiryState.ATTEMPTING))
                    db.setTransactionSuccessful()
                    return request
                }
            }
            db.setTransactionSuccessful()
            return null
        }finally{db.endTransaction()}
    }

    fun autoExpiryAllowed(pin:String,request:SharedExpiryRequest):Boolean {
        if(!canCommunicate(pin) || autoExpiryDays(pin)==0)return false
        return readableDatabase.rawQuery("""SELECT 1 FROM auto_expiry_queue q JOIN messages m
            ON m.peer=q.peer AND m.id=q.id AND m.outgoing=1
            WHERE q.peer=? AND q.id=? AND q.days=? AND q.state='ATTEMPTING' AND m.delivered=1
            AND NOT EXISTS(SELECT 1 FROM historical_messages h WHERE h.peer=m.peer AND h.id=m.id AND h.outgoing=1)""",
            arrayOf(pin,request.id,request.days.toString())).use{it.moveToFirst()}
    }

    /** Commit a positive receipt and local expiry together; a revoked claim cannot rearm a timer. */
    fun finishAutoExpiry(pin:String,request:SharedExpiryRequest,accepted:Boolean?):AutoExpiryState {
        val db=writableDatabase;db.beginTransaction()
        try {
            val allowed=autoExpiryAllowed(pin,request)
            val committed=when {
                !allowed || accepted==null -> null
                !accepted -> false
                applySharedExpiry(pin,true,request) -> true
                else -> null
            }
            val state=AutoExpiryPolicy.outcome(AutoExpiryState.ATTEMPTING,committed,allowed)
            updateAutoExpiry(db,pin,request.id,AutoExpiryState.ATTEMPTING,state)
            db.setTransactionSuccessful()
            return state
        }finally{db.endTransaction()}
    }

    fun confirmManualExpiry(pin:String,request:SharedExpiryRequest):Boolean {
        val db=writableDatabase;db.beginTransaction()
        try {
            val accepted=applySharedExpiry(pin,true,request)
            if(accepted)db.update("auto_expiry_queue",ContentValues().apply{put("state",AutoExpiryState.CONFIRMED.name)},
                "peer=? AND id=? AND days=?",arrayOf(pin,request.id,request.days.toString()))
            db.setTransactionSuccessful()
            return accepted
        }finally{db.endTransaction()}
    }

    /** Explicit author action on an already delivered live original. No durable outbound command. */
    fun prepareSharedExpiry(message:Message,days:Int):SharedExpiryRequest {
        require(message.outgoing && message.delivered && !message.historical)
        val db=readableDatabase;db.beginTransaction()
        try {
            val args=expiryArgs(message.peer,true,message.id)
            require(SharedExpiryPolicy.canApply(sharedDays(db,args),existingExpiry(db,args),days))
            val result=requireNotNull(originalExpiryRequest(db,message.peer,true,message.id,days))
            require(result.kind==message.kind)
            db.setTransactionSuccessful()
            return result
        }finally{db.endTransaction()}
    }

    /** Commit an exact consented original; an ACK never extends an existing shorter timer. */
    fun applySharedExpiry(pin:String,outgoing:Boolean,request:SharedExpiryRequest):Boolean {
        val db=writableDatabase;db.beginTransaction()
        try {
            val args=expiryArgs(pin,outgoing,request.id)
            val current=originalExpiryRequest(db,pin,outgoing,request.id,request.days)
            val existing=existingExpiry(db,args)
            val previous=sharedDays(db,args)
            if(current!=request || (!outgoing && !sharedExpiryEnabled(pin)) ||
                !SharedExpiryPolicy.canApply(previous,existing,request.days)){
                db.setTransactionSuccessful();return false
            }
            if(previous==null){
                val chosen=SharedExpiryPolicy.choose(existing,request.days,System.currentTimeMillis())
                check(db.insertWithOnConflict("message_expiry",null,ContentValues().apply{
                    put("peer",pin);put("outgoing",if(outgoing)1 else 0);put("id",request.id)
                    put("ttl",chosen.days);put("expires",chosen.expires)
                },SQLiteDatabase.CONFLICT_REPLACE)!=-1L)
                check(db.insertOrThrow("shared_expiry_receipts",null,ContentValues().apply{
                    put("peer",pin);put("outgoing",if(outgoing)1 else 0);put("id",request.id);put("days",request.days)
                })!=-1L)
            }
            db.setTransactionSuccessful()
            return true
        }finally{db.endTransaction()}
    }

    private fun scheduleExpiry(db:SQLiteDatabase,pin:String,outgoing:Boolean,id:String,now:Long){
        val days=retentionDays(pin)
        if(days==0)return
        check(db.insertOrThrow("message_expiry",null,ContentValues().apply{
            put("peer",pin);put("outgoing",if(outgoing)1 else 0);put("id",id)
            put("ttl",days);put("expires",if(outgoing)0L else now+days*86_400_000L)
        })!=-1L)
    }
    /** Only delivered originals expire. A pending edit is retained until acknowledged.
     * Local device wall-clock retention is best effort, never remote deletion or secure erasure.
     */
    fun expireDue(now:Long=System.currentTimeMillis()):Int {
        require(now>=0)
        val db=writableDatabase
        db.beginTransaction()
        try{
            val count=db.rawQuery("SELECT count(*) FROM deleted_messages",null).use{check(it.moveToFirst());it.getInt(0)}
            val limit=(10000-count).coerceIn(0,25)
            if(limit==0){db.setTransactionSuccessful();return 0}
            val due=query("""WHERE (delivered=1 OR EXISTS(SELECT 1 FROM historical_messages h WHERE
                h.peer=messages.peer AND h.id=messages.id AND h.outgoing=messages.outgoing)) AND EXISTS(SELECT 1 FROM message_expiry e WHERE
                e.peer=messages.peer AND e.id=messages.id AND e.outgoing=messages.outgoing AND e.expires>0
                AND e.expires<=CAST(? AS INTEGER)) AND NOT EXISTS(SELECT 1 FROM message_mutations m WHERE
                m.peer=messages.peer AND m.id=messages.id AND m.outgoing=messages.outgoing AND m.pending=1)
                ORDER BY time LIMIT $limit""",arrayOf(now.toString()))
            due.forEach(::deleteLocal)
            db.setTransactionSuccessful()
            return due.size
        }finally{db.endTransaction()}
    }
    private fun createHistoricalMessages(db:SQLiteDatabase){
        db.execSQL("""CREATE TABLE IF NOT EXISTS historical_messages(
            peer TEXT NOT NULL,outgoing INTEGER NOT NULL,id TEXT NOT NULL,
            PRIMARY KEY(peer,outgoing,id))""")
    }
    private fun isHistorical(db:SQLiteDatabase,pin:String,outgoing:Boolean,id:String):Boolean =
        db.rawQuery("SELECT 1 FROM historical_messages WHERE peer=? AND outgoing=? AND id=?",
            arrayOf(pin,if(outgoing)"1" else "0",id)).use{it.moveToFirst()}
    private fun historical(db:SQLiteDatabase,pin:String,outgoing:Boolean,id:String){
        db.insertWithOnConflict("historical_messages",null,ContentValues().apply{
            put("peer",pin);put("outgoing",if(outgoing)1 else 0);put("id",id)
        },SQLiteDatabase.CONFLICT_IGNORE)
    }

    private fun createMessageSignals(db:SQLiteDatabase){
        db.execSQL("""CREATE TABLE IF NOT EXISTS message_signals(
            peer TEXT NOT NULL, id TEXT NOT NULL, author TEXT NOT NULL, actor TEXT NOT NULL,
            kind INTEGER NOT NULL, revision INTEGER NOT NULL, value TEXT NOT NULL,
            pending INTEGER NOT NULL, PRIMARY KEY(peer,id,author,actor,kind))""")
        db.execSQL("CREATE INDEX IF NOT EXISTS signals_pending ON message_signals(peer,pending)")
        db.execSQL("CREATE TABLE IF NOT EXISTS read_receipt_opt_in(peer TEXT PRIMARY KEY NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS pinned_messages(peer TEXT PRIMARY KEY NOT NULL,id TEXT NOT NULL,outgoing INTEGER NOT NULL)")
    }

    fun readReceiptsEnabled(pin:String):Boolean=readableDatabase.rawQuery(
        "SELECT 1 FROM read_receipt_opt_in WHERE peer=?",arrayOf(pin)).use{it.moveToFirst()}
    fun setReadReceipts(pin:String,enabled:Boolean){
        require(validPin(pin))
        val db=writableDatabase;db.beginTransaction()
        try{
            if(enabled)db.insertWithOnConflict("read_receipt_opt_in",null,ContentValues().apply{put("peer",pin)},SQLiteDatabase.CONFLICT_IGNORE)
            else {
                db.delete("read_receipt_opt_in","peer=?",arrayOf(pin))
                db.delete("message_signals","peer=? AND kind=? AND pending=1",arrayOf(pin,MessageSignalCodec.READ.toString()))
            }
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }
    private fun signalArgs(pin:String,s:MessageSignal,actor:String)=arrayOf(pin,s.id,s.author,actor,s.kind.toString())
    private fun hasOriginal(db:SQLiteDatabase,pin:String,id:String,outgoing:Boolean):Boolean =
        db.rawQuery("SELECT 1 FROM messages WHERE peer=? AND id=? AND outgoing=?",
            arrayOf(pin,id,if(outgoing)"1" else "0")).use{it.moveToFirst()}
    private fun saveSignal(db:SQLiteDatabase,pin:String,actor:String,s:MessageSignal,pending:Boolean){
        val args=signalArgs(pin,s,actor)
        val old=db.rawQuery("SELECT revision,value FROM message_signals WHERE peer=? AND id=? AND author=? AND actor=? AND kind=?",args)
            .use{if(it.moveToFirst())it.getLong(0) to it.getString(1) else null}
        if(old!=null){
            if(old.first==s.revision){require(old.second==s.value);return}
            require(s.kind==MessageSignalCodec.REACTION)
            if(s.revision<old.first){require(!pending);return}
        }else{
            require(db.rawQuery("SELECT count(*) FROM message_signals",null).use{check(it.moveToFirst());it.getInt(0)}<20000)
        }
        check(db.insertWithOnConflict("message_signals",null,ContentValues().apply{
            put("peer",pin);put("id",s.id);put("author",s.author);put("actor",actor)
            put("kind",s.kind);put("revision",s.revision);put("value",s.value);put("pending",if(pending)1 else 0)
        },SQLiteDatabase.CONFLICT_REPLACE)!=-1L)
    }

    fun queueSignal(message:Message,localPin:String,kind:Int,value:String=""){
        val pin=message.peer
        val db=writableDatabase;db.beginTransaction()
        try{
            require(canCommunicate(pin)&&hasOriginal(db,pin,message.id,message.outgoing) &&
                !isHistorical(db,pin,message.outgoing,message.id))
            if(kind==MessageSignalCodec.READ)require(readReceiptsEnabled(pin)&&!message.outgoing)
            val author=if(message.outgoing)localPin else pin
            val old=db.rawQuery("SELECT revision,value FROM message_signals WHERE peer=? AND id=? AND author=? AND actor=? AND kind=?",
                arrayOf(pin,message.id,author,localPin,kind.toString())).use{
                if(it.moveToFirst())it.getLong(0) to it.getString(1) else null
            }
            if(old?.second!=value){
                val signal=MessageSignal(message.id,author,kind,(old?.first?:0L)+1L,value)
                MessageSignalCodec.encode(signal,localPin,pin)
                saveSignal(db,pin,localPin,signal,true)
            }
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }

    fun receiveSignal(pin:String,localPin:String,frame:ByteArray){
        val signal=MessageSignalCodec.decode(frame,pin,localPin)
        val db=writableDatabase;db.beginTransaction()
        try{
            require(canCommunicate(pin))
            val outgoing=signal.author==localPin
            // A receipt for a locally deleted original can be acknowledged without restoring it.
            if(hasOriginal(db,pin,signal.id,outgoing)){
                if(!isHistorical(db,pin,outgoing,signal.id))saveSignal(db,pin,pin,signal,false)
            }
            else require(deleted(db,pin,outgoing,signal.id)!=null)
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }

    fun pendingSignals(pin:String,localPin:String):List<ByteArray>{
        if(!canCommunicate(pin))return emptyList()
        return readableDatabase.rawQuery("""SELECT id,author,kind,revision,value FROM message_signals
            WHERE peer=? AND actor=? AND pending=1 AND NOT EXISTS(
                SELECT 1 FROM historical_messages h WHERE h.peer=message_signals.peer AND h.id=message_signals.id
                AND h.outgoing=CASE WHEN message_signals.author=message_signals.actor THEN 1 ELSE 0 END
            ) AND (kind!=2 OR EXISTS(
            SELECT 1 FROM read_receipt_opt_in WHERE peer=?))
            AND EXISTS(SELECT 1 FROM messages m WHERE m.peer=message_signals.peer AND m.id=message_signals.id
                AND m.outgoing=CASE WHEN message_signals.author=? THEN 1 ELSE 0 END AND m.delivered=1)
            ORDER BY rowid LIMIT 25""",arrayOf(pin,localPin,pin,localPin)).use{cursor->
            buildList{while(cursor.moveToNext())add(MessageSignalCodec.encode(MessageSignal(
                cursor.getString(0),cursor.getString(1),cursor.getInt(2),cursor.getLong(3),cursor.getString(4)),localPin,pin))}
        }
    }
    fun pendingSignalPins():Set<String> = readableDatabase.rawQuery(
        "SELECT DISTINCT peer FROM message_signals WHERE pending=1",null).use{cursor->
        buildSet{while(cursor.moveToNext())add(cursor.getString(0))}
    }
    fun acknowledgeSignal(pin:String,localPin:String,frame:ByteArray){
        val signal=MessageSignalCodec.decode(frame,localPin,pin)
        // A stale ACK cannot clear a newly queued reaction.
        writableDatabase.update("message_signals",ContentValues().apply{put("pending",0)},
            "peer=? AND id=? AND author=? AND actor=? AND kind=? AND revision=? AND value=?",
            signalArgs(pin,signal,localPin)+arrayOf(signal.revision.toString(),signal.value))
    }
    fun signals(message:Message,localPin:String):List<Pair<String,MessageSignal>> =
        readableDatabase.rawQuery("SELECT actor,kind,revision,value FROM message_signals WHERE peer=? AND id=? AND author=?",
            arrayOf(message.peer,message.id,if(message.outgoing)localPin else message.peer)).use{cursor->
            buildList{while(cursor.moveToNext())add(cursor.getString(0) to MessageSignal(message.id,
                if(message.outgoing)localPin else message.peer,cursor.getInt(1),cursor.getLong(2),cursor.getString(3)))}
        }
    fun pinMessage(message:Message){
        val db=writableDatabase;db.beginTransaction()
        try{
            require(hasOriginal(db,message.peer,message.id,message.outgoing))
            check(db.insertWithOnConflict("pinned_messages",null,ContentValues().apply{
                put("peer",message.peer);put("id",message.id);put("outgoing",if(message.outgoing)1 else 0)
            },SQLiteDatabase.CONFLICT_REPLACE)!=-1L)
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }
    fun replyTarget(message:Message,localPin:String):Message?{
        val reference=signals(message,localPin).firstOrNull{it.second.kind==MessageSignalCodec.REPLY}?.second?.value?:return null
        val parts=reference.split(':')
        if(parts.size!=2 || parts[0] !in listOf(localPin,message.peer))return null
        return query("WHERE peer=? AND id=? AND outgoing=? LIMIT 1",arrayOf(message.peer,parts[1],if(parts[0]==localPin)"1" else "0")).singleOrNull()
    }
    fun pinnedMessage(pin:String):Message? = query(
        "WHERE peer=? AND EXISTS(SELECT 1 FROM pinned_messages p WHERE p.peer=messages.peer AND p.id=messages.id AND p.outgoing=messages.outgoing)",
        arrayOf(pin)).singleOrNull()
    fun unpinMessage(pin:String){writableDatabase.delete("pinned_messages","peer=?",arrayOf(pin))}

    private fun validPin(pin: String) = pin.matches(Regex("[0-9a-f]{64}"))
    private fun ensureConversation(db: SQLiteDatabase, pin: String) {
        require(validPin(pin))
        db.insertWithOnConflict("conversation_state", null, ContentValues().apply { put("peer",pin) },
            SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun preferences(pin: String): ChatPreferences {
        require(validPin(pin))
        return readableDatabase.rawQuery("SELECT pinned,archived,blocked,unread FROM conversation_state WHERE peer=?",
            arrayOf(pin)).use {
            if (it.moveToFirst()) ChatPreferences(it.getInt(0)!=0,it.getInt(1)!=0,it.getInt(2)!=0,it.getInt(3))
            else ChatPreferences()
        }
    }

    private fun changePreference(pin: String, column: String, value: Boolean) {
        require(column in setOf("pinned","archived","blocked"))
        val db=writableDatabase
        db.beginTransaction()
        try {
            ensureConversation(db,pin)
            check(db.update("conversation_state",ContentValues().apply { put(column,if(value) 1 else 0) },
                "peer=?",arrayOf(pin))==1)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun setPinned(pin: String,value: Boolean) = changePreference(pin,"pinned",value)
    fun setArchived(pin: String,value: Boolean) = changePreference(pin,"archived",value)
    fun setBlocked(pin: String,value: Boolean) = changePreference(pin,"blocked",value)
    fun markRead(pin: String) {
        require(validPin(pin))
        writableDatabase.update("conversation_state",ContentValues().apply { put("unread",0) },
            "peer=?",arrayOf(pin))
    }

    /** Pairing is retained for explicit unblocking; blocked identities cannot authenticate new traffic. */
    fun canCommunicate(pin: String): Boolean {
        require(validPin(pin))
        return readableDatabase.rawQuery("""SELECT 1 FROM peers p LEFT JOIN conversation_state s
            ON p.pin=s.peer WHERE p.pin=? AND coalesce(s.blocked,0)=0""",arrayOf(pin)).use { it.moveToFirst() }
    }

    private fun deleted(db: SQLiteDatabase,pin: String,outgoing: Boolean,id: String): Pair<Int,ByteArray>? =
        db.rawQuery("SELECT kind,digest FROM deleted_messages WHERE peer=? AND outgoing=? AND id=?",
            arrayOf(pin,if(outgoing)"1" else "0",id)).use {
            if(it.moveToFirst()) it.getInt(0) to it.getBlob(1) else null
        }

    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

    private data class MutationRow(val revision: Long,val action: Int,val body: ByteArray,
                                   val base: ByteArray,val frame: ByteArray,val pending: Boolean)
    private fun mutation(db: SQLiteDatabase,pin: String,outgoing: Boolean,id: String): MutationRow? =
        db.rawQuery("SELECT revision,action,body,base_digest,frame_digest,pending FROM message_mutations WHERE peer=? AND outgoing=? AND id=?",
            arrayOf(pin,if(outgoing)"1" else "0",id)).use {
            if(it.moveToFirst())MutationRow(it.getLong(0),it.getInt(1),clearMutation(pin,outgoing,id,it.getBlob(2)),it.getBlob(3),it.getBlob(4),it.getInt(5)!=0)
            else null
        }
    private fun effective(db: SQLiteDatabase,pin:String,outgoing:Boolean,id:String,original:ByteArray):ByteArray =
        mutation(db,pin,outgoing,id)?.takeIf { it.action==MessageMutation.EDIT }?.body ?: original

    private fun storeMutation(db:SQLiteDatabase,pin:String,outgoing:Boolean,m:MessageMutation,frame:ByteArray,pending:Boolean,retainBody:Boolean=true) {
        if(mutation(db,pin,outgoing,m.id)==null) {
            val count=db.rawQuery("SELECT count(*) FROM message_mutations",null).use { check(it.moveToFirst());it.getInt(0) }
            require(count<10000) { "Message mutation limit reached" }
        }
        check(db.insertWithOnConflict("message_mutations",null,ContentValues().apply {
            put("peer",pin);put("outgoing",if(outgoing)1 else 0);put("id",m.id)
            put("revision",m.revision);put("action",m.action);put("body",protectMutation(pin,outgoing,m.id,if(retainBody)m.body else ByteArray(0)))
            put("base_digest",m.baseDigest);put("frame_digest",digest(frame));put("pending",if(pending)1 else 0)
        },SQLiteDatabase.CONFLICT_REPLACE)!=-1L)
    }

    /** Only a delivered original authored locally may be changed remotely. */
    fun queueMutation(message:Message,localPin:String,action:Int,text:String="") {
        require(message.outgoing && message.delivered && !message.historical && canCommunicate(message.peer))
        val db=writableDatabase
        db.beginTransaction()
        try {
            require(canCommunicate(message.peer) && !isHistorical(db,message.peer,true,message.id))
            val original=db.rawQuery("SELECT kind,bytes,delivered FROM messages WHERE peer=? AND outgoing=1 AND id=?",
                arrayOf(message.peer,message.id)).use {
                require(it.moveToFirst() && it.getInt(2)!=0)
                it.getInt(0) to clearMessage(message.peer,true,message.id,it.getInt(0),it.getBlob(1))
            }
            require(original.first==message.kind &&
                effective(db,message.peer,true,message.id,original.second).contentEquals(message.bytes))
            val old=mutation(db,message.peer,true,message.id)
            require(old?.pending!=true && old?.action!=MessageMutation.DELETE)
            require(action!=MessageMutation.EDIT || original.first==DirectConnection.TEXT)
            val packet=MessageMutation(message.id,(old?.revision?:0L)+1L,action,digest(original.second),
                text.toByteArray(Charsets.UTF_8))
            val frame=MessageMutationCodec.encode(packet,localPin,message.peer)
            if(action==MessageMutation.DELETE) deleteLocal(message)
            storeMutation(db,message.peer,true,packet,frame,true)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** A remote actor can mutate only its own original incoming message, never our outgoing row. */
    fun receiveMutation(pin:String,localPin:String,frame:ByteArray) {
        val packet=MessageMutationCodec.decode(frame,pin,localPin)
        val db=writableDatabase
        db.beginTransaction()
        try {
            require(canCommunicate(pin) && !isHistorical(db,pin,false,packet.id))
            val old=mutation(db,pin,false,packet.id)
            if(old?.revision==packet.revision) {
                require(MessageDigest.isEqual(old.frame,digest(frame)))
                db.setTransactionSuccessful()
                return
            }
            require(old?.action!=MessageMutation.DELETE && packet.revision==(old?.revision?:0L)+1L)
            val original=db.rawQuery("SELECT kind,bytes,time FROM messages WHERE peer=? AND outgoing=0 AND id=?",
                arrayOf(pin,packet.id)).use {
                if(it.moveToFirst())Message(packet.id,pin,it.getInt(0),clearMessage(pin,false,packet.id,it.getInt(0),it.getBlob(1)),false,true,it.getLong(2))
                else null
            }
            val tombstone=deleted(db,pin,false,packet.id)
            val kind=original?.kind ?: requireNotNull(tombstone).first
            val base=original?.let { digest(it.bytes) } ?: requireNotNull(tombstone).second
            require(MessageDigest.isEqual(base,packet.baseDigest))
            require(packet.action!=MessageMutation.EDIT || kind==DirectConnection.TEXT)
            // A locally deleted message stays hidden, including subsequent remote edits.
            if(packet.action==MessageMutation.DELETE && original!=null) {
                deleteLocal(original.copy(bytes=effective(db,pin,false,packet.id,original.bytes)))
            }
            storeMutation(db,pin,false,packet,frame,false,retainBody=original!=null && packet.action!=MessageMutation.DELETE)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun pendingMutations(pin:String,localPin:String):List<Pair<String,ByteArray>> {
        if(!canCommunicate(pin)) return emptyList()
        return readableDatabase.rawQuery("""SELECT id,revision,action,base_digest,body,frame_digest FROM message_mutations
            WHERE peer=? AND outgoing=1 AND pending=1 AND NOT EXISTS(
                SELECT 1 FROM historical_messages h WHERE h.peer=message_mutations.peer AND h.id=message_mutations.id
                AND h.outgoing=1) ORDER BY rowid LIMIT 25""",arrayOf(pin)).use { cursor ->
            buildList {
                while(cursor.moveToNext()) {
                    val packet=MessageMutation(cursor.getString(0),cursor.getLong(1),cursor.getInt(2),cursor.getBlob(3),
                        clearMutation(pin,true,cursor.getString(0),cursor.getBlob(4)))
                    val frame=MessageMutationCodec.encode(packet,localPin,pin)
                    require(MessageDigest.isEqual(digest(frame),cursor.getBlob(5)))
                    add(packet.id to frame)
                }
            }
        }
    }
    fun pendingMutationPins():Set<String> = readableDatabase.rawQuery(
        "SELECT DISTINCT peer FROM message_mutations WHERE outgoing=1 AND pending=1",null
    ).use { cursor -> buildSet { while(cursor.moveToNext())add(cursor.getString(0)) } }

    fun acknowledgeMutation(pin:String,id:String,frameDigest:ByteArray) {
        require(canCommunicate(pin))
        val db=writableDatabase
        db.beginTransaction()
        try {
            val row=requireNotNull(mutation(db,pin,true,id))
            require(MessageDigest.isEqual(row.frame,frameDigest))
            check(db.update("message_mutations",ContentValues().apply { put("pending",0) },
                "peer=? AND outgoing=1 AND id=?",arrayOf(pin,id))==1)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** Local deletion removes the payload but retains a bounded replay tombstone.
     * No claim that a remote peer erased its copy or an existing backup was modified.
     */
    fun deleteLocal(message: Message) {
        val db=writableDatabase
        db.beginTransaction()
        try {
            val args=arrayOf(message.peer,if(message.outgoing)"1" else "0",message.id)
            val existing=db.rawQuery("SELECT kind,bytes FROM messages WHERE peer=? AND outgoing=? AND id=?",args).use {
                require(it.moveToFirst())
                it.getInt(0) to clearMessage(message.peer,message.outgoing,message.id,it.getInt(0),it.getBlob(1))
            }
            require(existing.first==message.kind && effective(db,message.peer,message.outgoing,message.id,existing.second).contentEquals(message.bytes))
            require(mutation(db,message.peer,message.outgoing,message.id)?.pending!=true) { "Wait for pending edit" }
            val count=db.rawQuery("SELECT count(*) FROM deleted_messages",null).use {
                check(it.moveToFirst());it.getInt(0)
            }
            require(count<10000) { "Local deletion record limit reached" }
            check(db.insertOrThrow("deleted_messages",null,ContentValues().apply {
                put("peer",message.peer);put("outgoing",if(message.outgoing)1 else 0);put("id",message.id)
                put("kind",existing.first);put("digest",digest(existing.second))
            })!=-1L)
            check(db.delete("messages","peer=? AND outgoing=? AND id=?",args)==1)
            db.delete("pinned_messages","peer=? AND outgoing=? AND id=?",args)
            db.delete("historical_messages","peer=? AND outgoing=? AND id=?",args)
            db.delete("message_expiry","peer=? AND outgoing=? AND id=?",args)
            // Leave only metadata keyed by the deleted original's direction; pending frames cannot be sent.
            // Do not retain reactions/replies containing content after deleting the message.
            db.delete("message_signals","peer=? AND id=? AND "+(if(message.outgoing)"author!=?" else "author=?"),
                arrayOf(message.peer,message.id,message.peer))
            db.update("message_mutations",ContentValues().apply { put("body",protectMutation(message.peer,message.outgoing,message.id,ByteArray(0))) },
                "peer=? AND outgoing=? AND id=?",args)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** Forwarding is a new explicitly addressed message, not impersonation of the original sender. */
    fun forwardLocal(message: Message,targetPin: String): Peer {
        val db=writableDatabase
        db.beginTransaction()
        try {
            val args=arrayOf(message.peer,if(message.outgoing)"1" else "0",message.id)
            val original=db.rawQuery("SELECT kind,bytes FROM messages WHERE peer=? AND outgoing=? AND id=?",args).use {
                require(it.moveToFirst());it.getInt(0) to clearMessage(message.peer,message.outgoing,message.id,it.getInt(0),it.getBlob(1))
            }
            val visible=effective(db,message.peer,message.outgoing,message.id,original.second)
            require(original.first==message.kind && visible.contentEquals(message.bytes))
            val target=queueForLinkedPin(targetPin,original.first,visible)
            db.setTransactionSuccessful()
            return target
        } finally { db.endTransaction() }
    }

    fun isMessageMuted(pin: String): Boolean {
        require(pin.matches(Regex("[0-9a-f]{64}")))
        return readableDatabase.rawQuery("SELECT 1 FROM muted_chats WHERE peer = ?", arrayOf(pin))
            .use { it.moveToFirst() }
    }

    fun setMessageMuted(pin: String, muted: Boolean) {
        require(pin.matches(Regex("[0-9a-f]{64}")))
        val db = writableDatabase
        if (muted) {
            db.insertWithOnConflict("muted_chats", null, ContentValues().apply {
                put("peer", pin)
            }, SQLiteDatabase.CONFLICT_REPLACE).also { check(it != -1L) }
        } else {
            db.delete("muted_chats", "peer = ?", arrayOf(pin))
        }
    }

    fun draft(pin: String): String = readableDatabase.rawQuery(
        "SELECT body FROM drafts WHERE peer = ?", arrayOf(pin)
    ).use { if (it.moveToFirst()) protection.open(it.getBlob(0),"draft",pin).toString(Charsets.UTF_8) else "" }

    fun saveDraft(pin: String, body: String) {
        require(pin.matches(Regex("[0-9a-f]{64}")))
        require(body.toByteArray(Charsets.UTF_8).size <= MAX_TEXT)
        val db = writableDatabase
        if (body.isEmpty()) {
            db.delete("drafts", "peer = ?", arrayOf(pin))
        } else {
            db.insertWithOnConflict("drafts", null, ContentValues().apply {
                put("peer", pin)
                put("body", protection.seal(body.toByteArray(Charsets.UTF_8),"draft",pin))
            }, SQLiteDatabase.CONFLICT_REPLACE).also { check(it != -1L) }
        }
    }

    /** A draft is removed only after its message has been durably queued. */
    fun queueDraft(peer: Peer, body: String,localPin:String?=null,reply:Message?=null) {
        require(body.isNotBlank())
        val db = writableDatabase
        db.beginTransaction()
        try {
            require(canCommunicate(peer.pin))
            val current=requireNotNull(peers().firstOrNull{it.pin==peer.pin})
            val message=queue(current,DirectConnection.TEXT,body.toByteArray(Charsets.UTF_8))
            if(reply!=null){
                require(reply.peer==current.pin && hasOriginal(db,reply.peer,reply.id,reply.outgoing))
                val actor=requireNotNull(localPin)
                val targetAuthor=if(reply.outgoing)actor else current.pin
                queueSignal(message,actor,MessageSignalCodec.REPLY,targetAuthor+":"+reply.id)
            }
            db.delete("drafts", "peer = ?", arrayOf(peer.pin))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun peers(): List<Peer> = readableDatabase.rawQuery(
        "SELECT invitation FROM peers ORDER BY number", null
    ).use { cursor ->
        buildList { while (cursor.moveToNext()) add(Peer.parse(cursor.getString(0))) }
    }

    fun pair(peer: Peer) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val existing = peers().firstOrNull { it.number == peer.number }
            require(existing == null || existing.pin == peer.pin)
            val values = ContentValues().apply {
                put("number", peer.number)
                put("pin", peer.pin)
                put("invitation", peer.invitation())
            }
            if (existing == null) db.insertOrThrow("peers", null, values)
            else db.update("peers", values, "number = ?", arrayOf(peer.number))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun unlink(number: String) {
        writableDatabase.delete("peers", "number = ?", arrayOf(number))
    }

    /** Re-resolve the identity captured at an explicit picker action, within the insert transaction. */
    fun queueForLinkedPin(pin: String, kind: Int, bytes: ByteArray): Peer {
        require(pin.matches(Regex("[0-9a-f]{64}")))
        val db = writableDatabase
        db.beginTransaction()
        try {
            require(canCommunicate(pin))
            val peer = requireNotNull(peers().firstOrNull { it.pin == pin })
            queue(peer, kind, bytes)
            db.setTransactionSuccessful()
            return peer
        } finally { db.endTransaction() }
    }

    fun queue(peer: Peer, kind: Int, bytes: ByteArray):Message {
        require(!preferences(peer.pin).blocked)
        requireValidPayload(kind, bytes)
        val db=writableDatabase;db.beginTransaction()
        try{
            val message=Message(UUID.randomUUID().toString(), peer.pin, kind, bytes, true, false, System.currentTimeMillis())
            insert(message, strict = true)
            scheduleExpiry(db,peer.pin,true,message.id,message.time)
            queueAutoExpiry(db,message)
            db.setTransactionSuccessful()
            return message
        }finally{db.endTransaction()}
    }

    fun receive(pin: String, id: String, kind: Int, bytes: ByteArray) {
        receiveInserted(pin,id,kind,bytes)
    }

    /** Exact retries and retained deletion witnesses ACK normally without another notification. */
    fun receiveInserted(pin: String, id: String, kind: Int, bytes: ByteArray, requireLinked:Boolean=false): Boolean {
        require(pin.matches(Regex("[0-9a-f]{64}")))
        require(UUID.fromString(id).toString()==id)
        requireValidPayload(kind, bytes)
        // Open/migrate/check existing key before a write may create a key for an empty store.
        val db = writableDatabase
        val values = ContentValues().apply {
            put("id", id)
            put("peer", pin)
            put("kind", kind)
            put("bytes", protectMessage(pin,false,id,kind,bytes))
            put("outgoing", false)
            put("delivered", true)
            put("time", System.currentTimeMillis())
        }
        db.beginTransaction()
        try {
            require(if(requireLinked)canCommunicate(pin)else !preferences(pin).blocked)
            val tombstone=deleted(db,pin,false,id)
            if(tombstone!=null) {
                require(tombstone.first==kind && MessageDigest.isEqual(tombstone.second,digest(bytes)))
                db.setTransactionSuccessful()
                return false
            }
            val inserted = db.insertWithOnConflict("messages", null, values, SQLiteDatabase.CONFLICT_IGNORE)
            if (inserted == -1L) {
                val matchesStoredMessage = db.rawQuery(
                    "SELECT kind, bytes FROM messages WHERE peer = ? AND outgoing = 0 AND id = ?",
                    arrayOf(pin, id)
                ).use { cursor ->
                    cursor.moveToFirst() && cursor.getInt(0) == kind && clearMessage(pin,false,id,kind,cursor.getBlob(1)).contentEquals(bytes)
                }
                require(matchesStoredMessage) { "Conflicting payload for an existing message ID" }
            } else {
                ensureConversation(db,pin)
                scheduleExpiry(db,pin,false,id,System.currentTimeMillis())
                db.execSQL("UPDATE conversation_state SET unread=min(unread+1,9999) WHERE peer=?",arrayOf(pin))
            }
            db.setTransactionSuccessful()
            return inserted != -1L
        } finally {
            db.endTransaction()
        }
    }

    private fun insert(message: Message, strict: Boolean = false) {
        val values = ContentValues().apply {
            put("id", message.id)
            put("peer", message.peer)
            put("kind", message.kind)
            put("bytes", protectMessage(message.peer,message.outgoing,message.id,message.kind,message.bytes))
            put("outgoing", message.outgoing)
            put("delivered", message.delivered)
            put("time", message.time)
        }
        val db = writableDatabase
        if (strict) {
            // A new outgoing message must be durably inserted or the caller must see a failure.
            check(db.insertOrThrow("messages", null, values) != -1L)
        } else {
            // Import remains idempotent and retains existing local records.
            db.insertWithOnConflict("messages", null, values, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    fun acknowledge(message: Message) = acknowledge(message.peer, message.id)

    fun acknowledge(pin: String, id: String) {
        val db=writableDatabase;db.beginTransaction()
        try{
            db.update("messages", ContentValues().apply { put("delivered", true) },
                "peer = ? AND id = ? AND outgoing = 1", arrayOf(pin, id))
            db.execSQL("""UPDATE message_expiry SET expires=CAST(? AS INTEGER)+ttl*86400000
                WHERE peer=? AND id=? AND outgoing=1 AND expires=0 AND EXISTS(
                SELECT 1 FROM messages m WHERE m.peer=message_expiry.peer AND m.id=message_expiry.id AND m.outgoing=1 AND m.delivered=1)""",
                arrayOf(System.currentTimeMillis().toString(),pin,id))
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }

    fun messages(pin: String): List<Message> = query(
        "WHERE peer = ? ORDER BY time DESC, rowid DESC LIMIT 30", arrayOf(pin)
    ).asReversed()

    /** Stable page boundary even when several messages share a timestamp. */
    fun messagesBefore(pin: String, before: MessageCursor): List<Message> = query(
        """WHERE peer = ? AND (time < ? OR (time = ? AND rowid <
            COALESCE(NULLIF(CAST(? AS INTEGER),0),(SELECT rowid FROM messages WHERE peer=? AND outgoing=? AND id=?))))
            ORDER BY time DESC, rowid DESC LIMIT 30""",
        arrayOf(pin, before.time.toString(), before.time.toString(),before.storageRowId.toString(),pin,
            if (before.outgoing) "1" else "0", before.id)
    ).asReversed()

    /** Literal search over decrypted text; never indexes plaintext in SQLite.
     * Bound memory and return count; page newest-first until 50 matches or end.
     */
    fun searchMessages(pin: String, term: String): List<Message> {
        val needle=term.trim()
        require(needle.length in 1..200)
        val db=readableDatabase
        db.beginTransaction()
        try{
            val matches=ArrayList<Message>(50)
            var time=Long.MAX_VALUE
            var row=Long.MAX_VALUE
            while(matches.size<50){
                var scanned=0
                db.rawQuery("""SELECT rowid,id,kind,bytes,outgoing,delivered,time FROM messages
                    WHERE peer=? AND kind=1 AND (time<? OR (time=? AND rowid<?))
                    ORDER BY time DESC,rowid DESC LIMIT 64""",
                    arrayOf(pin,time.toString(),time.toString(),row.toString())).use{c->
                    while(matches.size<50 && c.moveToNext()){
                        scanned++;row=c.getLong(0);time=c.getLong(6)
                        val id=c.getString(1);val outgoing=c.getInt(4)!=0
                        val change=mutation(db,pin,outgoing,id)
                        val bytes=change?.takeIf{it.action==MessageMutation.EDIT}?.body
                            ?:clearMessage(pin,outgoing,id,c.getInt(2),c.getBlob(3))
                        if(bytes.toString(Charsets.UTF_8).contains(needle,ignoreCase=true)){
                            matches.add(Message(id,pin,c.getInt(2),bytes,outgoing,c.getInt(5)!=0,time,
                                change?.action==MessageMutation.EDIT,change?.pending==true,isHistorical(db,pin,outgoing,id),row))
                        }
                    }
                }
                if(scanned<64)break
            }
            db.setTransactionSuccessful()
            return matches.asReversed()
        }finally{db.endTransaction()}
    }

    fun storageUsage():LocalStorageUsage = readableDatabase.rawQuery("""SELECT count(*),
        coalesce(sum(length(bytes)-29),0),coalesce(sum(CASE WHEN kind IN (2,3) THEN length(bytes)-29 ELSE 0 END),0),
        coalesce(sum(CASE WHEN outgoing=1 AND delivered=0 AND NOT EXISTS(
            SELECT 1 FROM historical_messages h WHERE h.peer=messages.peer AND h.id=messages.id AND h.outgoing=1)
            THEN length(bytes)-29 ELSE 0 END),0) FROM messages""",null).use{c->
        check(c.moveToFirst());LocalStorageUsage(c.getInt(0),c.getLong(1),c.getLong(2),c.getLong(3))
    }

    /** Only explicit, local media removal; queue entries that are not delivered remain untouched. */
    fun mediaPage(pin:String,before:MessageCursor?=null):List<Message>{
        require(validPin(pin))
        return if(before==null)query("WHERE peer=? AND kind IN (2,3) ORDER BY time DESC,rowid DESC LIMIT 8",arrayOf(pin))
        else query("""WHERE peer=? AND kind IN (2,3) AND (time<? OR (time=? AND rowid<
            COALESCE(NULLIF(CAST(? AS INTEGER),0),(SELECT rowid FROM messages WHERE peer=? AND outgoing=? AND id=?))))
            ORDER BY time DESC,rowid DESC LIMIT 8""",arrayOf(pin,before.time.toString(),before.time.toString(),
                before.storageRowId.toString(),pin,if(before.outgoing)"1" else "0",before.id))
    }
    fun deleteDeliveredMedia(reviewed:Message){
        val db=writableDatabase;db.beginTransaction()
        try{
            val current=query("WHERE peer=? AND outgoing=? AND id=? LIMIT 1",
                arrayOf(reviewed.peer,if(reviewed.outgoing)"1" else "0",reviewed.id)).single()
            require(current.kind in 2..3 && current.delivered && current.kind==reviewed.kind &&
                current.bytes.contentEquals(reviewed.bytes))
            deleteLocal(current)
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }
    fun currentMedia(reviewed:Message):Message{
        val current=query("WHERE peer=? AND outgoing=? AND id=? LIMIT 1",
            arrayOf(reviewed.peer,if(reviewed.outgoing)"1" else "0",reviewed.id)).single()
        require(current.kind in 2..3 && current.kind==reviewed.kind && current.bytes.contentEquals(reviewed.bytes))
        return current
    }

    fun pendingPeerPins(): Set<String> = readableDatabase.rawQuery(
        "SELECT DISTINCT peer FROM messages WHERE outgoing = 1 AND delivered = 0 AND NOT EXISTS(SELECT 1 FROM historical_messages h WHERE h.peer=messages.peer AND h.id=messages.id AND h.outgoing=messages.outgoing)", null
    ).use { cursor ->
        buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
    }

    fun pending(pin: String, attachmentOnly: Boolean? = null, limit: Int = 25): List<Message> {
        require(limit in 1..25)
        if(preferences(pin).blocked) return emptyList()
        val kind = when (attachmentOnly) {
            true -> "AND kind = 3"
            false -> "AND kind IN (1, 2)"
            null -> ""
        }
        return query(
            "WHERE peer = ? AND outgoing = 1 AND delivered = 0 $kind AND NOT EXISTS(SELECT 1 FROM historical_messages h WHERE h.peer=messages.peer AND h.id=messages.id AND h.outgoing=messages.outgoing) ORDER BY time, rowid LIMIT $limit",
            arrayOf(pin)
        )
    }

    /** Queue scan returns only metadata. Decrypt one original at a time immediately before sending. */
    fun pendingRefs(pin: String, attachmentOnly: Boolean, limit: Int = 5): List<PendingMessageRef> {
        require(limit in 1..25)
        val kind = if (attachmentOnly) "m.kind=3" else "m.kind IN (1,2)"
        return readableDatabase.rawQuery("""SELECT m.id,m.kind FROM messages m JOIN peers p ON p.pin=m.peer
            LEFT JOIN conversation_state s ON s.peer=m.peer
            WHERE m.peer=? AND m.outgoing=1 AND m.delivered=0 AND $kind
            AND coalesce(s.blocked,0)=0 AND NOT EXISTS(SELECT 1 FROM historical_messages h
            WHERE h.peer=m.peer AND h.id=m.id AND h.outgoing=m.outgoing)
            ORDER BY m.time,m.rowid LIMIT $limit""", arrayOf(pin)).use { c ->
            buildList { while(c.moveToNext()) add(PendingMessageRef(c.getString(0),c.getInt(1))) }
        }
    }

    /** Resolve the original (not an edited display body) immediately before a wire write.
     * Missing, blocked, unpaired, acknowledged and historical rows cannot be sent. */
    fun pendingOriginal(pin:String,id:String,kind:Int):ByteArray? =
        readableDatabase.rawQuery("""SELECT m.kind,m.bytes FROM messages m JOIN peers p ON p.pin=m.peer
            LEFT JOIN conversation_state s ON s.peer=m.peer
            WHERE m.peer=? AND m.id=? AND m.kind=? AND m.outgoing=1 AND m.delivered=0
            AND coalesce(s.blocked,0)=0 AND NOT EXISTS(SELECT 1 FROM historical_messages h
            WHERE h.peer=m.peer AND h.id=m.id AND h.outgoing=m.outgoing)""",
            arrayOf(pin,id,kind.toString())).use{
                if(it.moveToFirst())clearMessage(pin,true,id,it.getInt(0),it.getBlob(1))else null
            }

    /** Version 3 keeps original replay digests and edits, and distinguishes restored historical identities.
     * A different device imports history without reactivating old peer trust or pending transmissions.
     */
    fun writeBackupV3(output:java.io.DataOutputStream,mode:Int,localPin:String)=
        writeBackupInternal(output,mode,localPin,3)

    fun writeBackupV4(output:java.io.DataOutputStream,mode:Int,localPin:String)=
        writeBackupInternal(output,mode,localPin,4)

    fun writeBackupV5(output:java.io.DataOutputStream,mode:Int,localPin:String)=
        writeBackupInternal(output,mode,localPin,5)

    private fun writeBackupInternal(output:java.io.DataOutputStream,mode:Int,localPin:String,version:Int){
        require(mode in 1..3 && validPin(localPin))
        val db=readableDatabase;db.beginTransaction()
        try{
            output.writeUTF(localPin);output.writeByte(mode)
            // Keep deletion witnesses first, even for category exports.
            db.rawQuery("SELECT peer,outgoing,id,kind,digest FROM deleted_messages",null).use{c->
                while(c.moveToNext()){
                    output.writeByte(3);output.writeUTF(c.getString(0));output.writeBoolean(c.getInt(1)!=0)
                    output.writeUTF(c.getString(2));output.writeByte(c.getInt(3));output.write(c.getBlob(4))
                }
            }
            peers().forEach{output.writeByte(1);output.writeUTF(it.invitation())}
            db.rawQuery("""SELECT id,peer,kind,bytes,outgoing,delivered,time FROM messages
                WHERE kind=? OR CAST(? AS INTEGER)=3 ORDER BY time,rowid""",arrayOf(mode.toString(),mode.toString())).use{c->
                while(c.moveToNext()){
                    val id=c.getString(0);val pin=c.getString(1);val outgoing=c.getInt(4)!=0
                    output.writeByte(2);output.writeUTF(id);output.writeUTF(pin);output.writeByte(c.getInt(2))
                    output.writeBoolean(outgoing);output.writeBoolean(c.getInt(5)!=0);output.writeLong(c.getLong(6))
                    val bytes=clearMessage(pin,outgoing,id,c.getInt(2),c.getBlob(3))
                    try{output.writeInt(bytes.size);output.write(bytes)}finally{bytes.fill(0)}
                    output.writeBoolean(isHistorical(db,pin,outgoing,id))
                }
            }
            db.rawQuery("""SELECT m.peer,m.outgoing,m.id,m.revision,m.action,m.body,m.base_digest,m.frame_digest,m.pending
                FROM message_mutations m WHERE EXISTS(SELECT 1 FROM messages t WHERE t.peer=m.peer AND t.id=m.id
                    AND t.outgoing=m.outgoing AND (t.kind=? OR CAST(? AS INTEGER)=3))
                OR EXISTS(SELECT 1 FROM deleted_messages t WHERE t.peer=m.peer AND t.id=m.id AND t.outgoing=m.outgoing)""",
                arrayOf(mode.toString(),mode.toString())).use{c->
                while(c.moveToNext()){
                    output.writeByte(4);output.writeUTF(c.getString(0));output.writeBoolean(c.getInt(1)!=0)
                    output.writeUTF(c.getString(2));output.writeLong(c.getLong(3));output.writeByte(c.getInt(4))
                    val body=clearMutation(c.getString(0),c.getInt(1)!=0,c.getString(2),c.getBlob(5))
                    try{output.writeInt(body.size);output.write(body)}finally{body.fill(0)}
                    output.write(c.getBlob(6));output.write(c.getBlob(7));output.writeBoolean(c.getInt(8)!=0)
                }
            }
            output.writeByte(0)
            if(version>=4)writeMetadata(db,output,mode,version,localPin)
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }

    fun restoreBackupV3(input:java.io.DataInputStream,localPin:String)=restoreBackupInternal(input,localPin,3)

    fun restoreBackupV4(input:java.io.DataInputStream,localPin:String)=restoreBackupInternal(input,localPin,4)

    fun restoreBackupV5(input:java.io.DataInputStream,localPin:String)=restoreBackupInternal(input,localPin,5)

    private fun restoreBackupInternal(input:java.io.DataInputStream,localPin:String,version:Int){
        val withMetadata=version>=4
        require(validPin(localPin))
        val source=input.readUTF();require(validPin(source))
        val sameIdentity=source==localPin
        val mode=input.readUnsignedByte();require(mode in 1..3)
        val db=writableDatabase;db.beginTransaction()
        try{
            var records=0
            var lastType=0
            while(true){
                val type=input.readUnsignedByte()
                if(type==0)break
                require(++records<=100000)
                // Witnesses, paired addresses, history, then edits. Reject out-of-order records.
                val order=when(type){3->1;1->2;2->3;4->4;else->error("Unknown backup record")}
                require(order>=lastType);lastType=order
                when(type){
                    3->{
                        val pin=input.readUTF();require(validPin(pin))
                        val outgoing=input.readBoolean()
                        val id=input.readUTF();require(UUID.fromString(id).toString()==id)
                        val kind=input.readUnsignedByte();require(kind in 1..3)
                        val hash=ByteArray(32).apply(input::readFully)
                        val old=deleted(db,pin,outgoing,id)
                        if(old!=null)require(old.first==kind && MessageDigest.isEqual(old.second,hash))
                        else {
                            val original=query("WHERE peer=? AND outgoing=? AND id=?",
                                arrayOf(pin,if(outgoing)"1" else "0",id)).singleOrNull()
                            if(original!=null){
                                // An authenticated archive cannot delete an unrelated live message on a different identity.
                                require(sameIdentity || original.historical)
                                BackupReplayPolicy.requireNoPendingConflict(version,original.outgoing,original.delivered,
                                    original.historical,original.mutationPending)
                                val originalBytes=db.rawQuery("SELECT bytes FROM messages WHERE peer=? AND outgoing=? AND id=?",
                                    arrayOf(pin,if(outgoing)"1" else "0",id)).use{check(it.moveToFirst());clearMessage(pin,outgoing,id,kind,it.getBlob(0))}
                                try{require(original.kind==kind&&MessageDigest.isEqual(digest(originalBytes),hash))}
                                finally{originalBytes.fill(0)}
                                deleteLocal(original)
                            }else{
                                require(db.rawQuery("SELECT count(*) FROM deleted_messages",null).use{check(it.moveToFirst());it.getInt(0)}<10000)
                                check(db.insertOrThrow("deleted_messages",null,ContentValues().apply{
                                    put("peer",pin);put("outgoing",if(outgoing)1 else 0);put("id",id);put("kind",kind);put("digest",hash)
                                })!=-1L)
                            }
                        }
                    }
                    1->{
                        val peer=Peer.parse(input.readUTF())
                        // Legacy HFB3 behavior remains compatible. HFB4 never reactivates a removed pairing.
                        if(!withMetadata && sameIdentity && peers().none{it.number==peer.number || it.pin==peer.pin})pair(peer)
                    }
                    2->{
                        val id=input.readUTF();require(UUID.fromString(id).toString()==id)
                        val pin=input.readUTF();require(validPin(pin))
                        val kind=input.readUnsignedByte();require(mode==3||kind==mode)
                        val outgoing=input.readBoolean();val delivered=input.readBoolean();val time=input.readLong()
                        val size=input.readInt();require(validPayloadSize(kind,size))
                        val bytes=ByteArray(size).apply(input::readFully);requireValidPayload(kind,bytes)
                        val archived=BackupReplayPolicy.historical(version,input.readBoolean(),sameIdentity,
                            if(version>=4)canCommunicate(pin)else true,outgoing,delivered)
                        val tomb=deleted(db,pin,outgoing,id)
                        if(tomb!=null){require(tomb.first==kind&&MessageDigest.isEqual(tomb.second,digest(bytes)))}
                        else if(!hasOriginal(db,pin,id,outgoing)){
                            insert(Message(id,pin,kind,bytes,outgoing,delivered,time),strict=true)
                            if(archived)historical(db,pin,outgoing,id)
                        }else {
                            val existing=db.rawQuery("SELECT kind,bytes FROM messages WHERE peer=? AND id=? AND outgoing=?",
                                arrayOf(pin,id,if(outgoing)"1" else "0")).use{check(it.moveToFirst());it.getInt(0) to clearMessage(pin,outgoing,id,it.getInt(0),it.getBlob(1))}
                            require(existing.first==kind&&existing.second.contentEquals(bytes))
                        }
                    }
                    4->{
                        val pin=input.readUTF();require(validPin(pin))
                        val outgoing=input.readBoolean();val id=input.readUTF();require(UUID.fromString(id).toString()==id)
                        val revision=input.readLong();require(revision in 1L..Long.MAX_VALUE-1)
                        val action=input.readUnsignedByte();require(action in listOf(MessageMutation.EDIT,MessageMutation.DELETE))
                        val size=input.readInt();require(size in 0..MAX_TEXT)
                        val body=ByteArray(size).apply(input::readFully)
                        val base=ByteArray(32).apply(input::readFully);val frame=ByteArray(32).apply(input::readFully)
                        val pending=input.readBoolean()
                        val exists=hasOriginal(db,pin,id,outgoing)
                        val tomb=deleted(db,pin,outgoing,id)
                        require(exists||tomb!=null)
                        if(exists){
                            require(sameIdentity||isHistorical(db,pin,outgoing,id))
                            val original=db.rawQuery("SELECT kind,bytes FROM messages WHERE peer=? AND id=? AND outgoing=?",
                                arrayOf(pin,id,if(outgoing)"1" else "0")).use{check(it.moveToFirst());it.getInt(0) to clearMessage(pin,outgoing,id,it.getInt(0),it.getBlob(1))}
                            require(action==MessageMutation.EDIT && original.first==DirectConnection.TEXT &&
                                MessageDigest.isEqual(base,digest(original.second)) && body.isNotEmpty())
                        }else require(MessageDigest.isEqual(base,requireNotNull(tomb).second))
                        // Re-import of a HFB5 archive after local expiry/deletion must not
                        // restore the old edited content or fail because the original is gone.
                        if(version>=5 && !exists && action==MessageMutation.EDIT && body.isNotEmpty()){
                            val text=body.toString(Charsets.UTF_8)
                            require(text.isNotBlank() && text.toByteArray(Charsets.UTF_8).contentEquals(body))
                            continue
                        }
                        val packet=MessageMutation(id,revision,action,base,body)
                        if(!sameIdentity && !exists && !outgoing && action==MessageMutation.DELETE){
                            // Preserve the authenticated deletion witness, not an old identity's wire ACK state.
                            continue
                        }
                        if(exists&&isHistorical(db,pin,outgoing,id)){
                            require(action==MessageMutation.EDIT)
                            val text=body.toString(Charsets.UTF_8)
                            require(text.isNotBlank()&&text.toByteArray(Charsets.UTF_8).contentEquals(body))
                        }else if(exists||pending){
                            val canonical=MessageMutationCodec.encode(packet,if(outgoing)source else pin,if(outgoing)pin else source)
                            require(MessageDigest.isEqual(frame,digest(canonical)))
                        }else require(body.isEmpty())
                        require(!pending || outgoing && (exists || action==MessageMutation.DELETE))
                        val old=mutation(db,pin,outgoing,id)
                        if(old==null||revision>old.revision){
                            if(old?.pending==true)error("Existing local mutation pending")
                            if(version>=5 && exists){
                                val local=query("WHERE peer=? AND outgoing=? AND id=?",
                                    arrayOf(pin,if(outgoing)"1" else "0",id)).single()
                                try{BackupReplayPolicy.requireNoPendingConflict(version,local.outgoing,local.delivered,
                                    local.historical,local.mutationPending)}finally{local.bytes.fill(0)}
                            }
                            if(old==null)require(db.rawQuery("SELECT count(*) FROM message_mutations",null).use{check(it.moveToFirst());it.getInt(0)}<10000)
                            // Preserve only pending controls generated by this exact device, not a migrated identity.
                            check(db.insertWithOnConflict("message_mutations",null,ContentValues().apply{
                                put("peer",pin);put("outgoing",if(outgoing)1 else 0);put("id",id)
                                put("revision",revision);put("action",action);put("body",protectMutation(pin,outgoing,id,body));put("base_digest",base);put("frame_digest",frame)
                                put("pending",if(BackupReplayPolicy.restorePendingMutation(version,sameIdentity,outgoing,pending,
                                    isHistorical(db,pin,outgoing,id),if(version>=4)canCommunicate(pin)else true))1 else 0)
                            },SQLiteDatabase.CONFLICT_REPLACE)!=-1L)
                        }else if(old.revision==revision)require(MessageDigest.isEqual(old.frame,frame))
                    }
                }
            }
            if(withMetadata)BackupMetadataCodec.read(input,mode==3,version,source){restoreMetadata(db,it,sameIdentity,localPin,mode)}
            else require(input.read()==-1)
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }

    /** Full HFB4 exports include local organization and history; category exports omit metadata. */
    private fun writeMetadata(db:SQLiteDatabase,output:java.io.DataOutputStream,mode:Int,version:Int,localPin:String) {
        BackupMetadataCodec.start(output,version)
        if(mode==3) {
            db.rawQuery("""SELECT p.peer,coalesce(s.pinned,0),coalesce(s.archived,0),coalesce(s.blocked,0),
                EXISTS(SELECT 1 FROM muted_chats m WHERE m.peer=p.peer)
                FROM (SELECT peer FROM conversation_state UNION SELECT peer FROM muted_chats) p
                LEFT JOIN conversation_state s ON s.peer=p.peer ORDER BY p.peer""",null).use{cursor->
                while(cursor.moveToNext())BackupMetadataCodec.write(output,BackupMetadata.Conversation(
                    cursor.getString(0),cursor.getInt(1)!=0,cursor.getInt(2)!=0,cursor.getInt(3)!=0,cursor.getInt(4)!=0))
            }
            db.rawQuery("SELECT peer,body FROM drafts ORDER BY peer",null).use{cursor->
                while(cursor.moveToNext()){
                    val peer=cursor.getString(0)
                    val bytes=protection.open(cursor.getBlob(1),"draft",peer)
                    try{
                        val body=bytes.toString(Charsets.UTF_8)
                        require(body.toByteArray(Charsets.UTF_8).contentEquals(bytes))
                        BackupMetadataCodec.write(output,BackupMetadata.Draft(peer,body))
                    }finally{bytes.fill(0)}
                }
            }
            db.rawQuery("""SELECT p.peer,p.id,p.outgoing FROM pinned_messages p WHERE EXISTS(
                SELECT 1 FROM messages m WHERE m.peer=p.peer AND m.id=p.id AND m.outgoing=p.outgoing)
                ORDER BY p.peer""",null).use{cursor->
                while(cursor.moveToNext())BackupMetadataCodec.write(output,BackupMetadata.Pin(
                    cursor.getString(0),cursor.getString(1),cursor.getInt(2)!=0))
            }
            db.rawQuery("SELECT id,peer,outgoing,kind,outcome,started,duration FROM call_history ORDER BY id",null).use{cursor->
                while(cursor.moveToNext())BackupMetadataCodec.write(output,BackupMetadata.Call(
                    cursor.getString(0),cursor.getString(1),cursor.getInt(2)!=0,cursor.getString(3),cursor.getString(4),
                    cursor.getLong(5),cursor.getLong(6)))
            }
        }
        if(version>=5) {
            db.rawQuery("""SELECT e.peer,e.id,e.outgoing,e.ttl,e.expires FROM message_expiry e
                JOIN messages m ON m.peer=e.peer AND m.id=e.id AND m.outgoing=e.outgoing
                WHERE m.kind=? OR CAST(? AS INTEGER)=3 ORDER BY e.peer,e.outgoing,e.id""",
                arrayOf(mode.toString(),mode.toString())).use{cursor->
                while(cursor.moveToNext())BackupMetadataCodec.write(output,BackupMetadata.Expiry(
                    cursor.getString(0),cursor.getString(1),cursor.getInt(2)!=0,
                    BackupExpiry(cursor.getInt(3),cursor.getLong(4))),version,localPin)
            }
            if(mode==3)db.rawQuery("""SELECT s.peer,s.actor,s.id,s.author,s.kind,s.revision,s.value FROM message_signals s
                JOIN messages m ON m.peer=s.peer AND m.id=s.id AND
                    m.outgoing=CASE WHEN s.author=? THEN 1 ELSE 0 END
                WHERE s.pending=0 AND (s.actor=? OR s.actor=s.peer) AND (s.author=? OR s.author=s.peer)
                AND NOT EXISTS(SELECT 1 FROM historical_messages h WHERE h.peer=m.peer AND h.id=m.id AND h.outgoing=m.outgoing)
                ORDER BY s.peer,s.id,s.author,s.actor,s.kind""",arrayOf(localPin,localPin,localPin)).use{cursor->
                while(cursor.moveToNext())BackupMetadataCodec.write(output,BackupMetadata.Signal(
                    cursor.getString(0),cursor.getString(1),MessageSignal(cursor.getString(2),cursor.getString(3),
                        cursor.getInt(4),cursor.getLong(5),cursor.getString(6))),version,localPin)
            }
        }
        BackupMetadataCodec.end(output)
    }

    /** Import inside the same message transaction. Never overwrite current drafts/pins, unblock,
     * enable outbound privacy opt-ins or evict current call history to make room for old records. */
    private fun restoreMetadata(db:SQLiteDatabase,record:BackupMetadata,sameIdentity:Boolean,localPin:String,mode:Int) {
        when(record) {
            is BackupMetadata.Conversation -> if(sameIdentity) {
                db.insertWithOnConflict("conversation_state",null,ContentValues().apply{
                    put("peer",record.peer);put("pinned",if(record.pinned)1 else 0)
                    put("archived",if(record.archived)1 else 0);put("blocked",if(record.blocked)1 else 0)
                },SQLiteDatabase.CONFLICT_IGNORE)
                if(record.blocked)check(db.update("conversation_state",ContentValues().apply{put("blocked",1)},
                    "peer=?",arrayOf(record.peer))==1)
                if(record.muted)db.insertWithOnConflict("muted_chats",null,ContentValues().apply{put("peer",record.peer)},
                    SQLiteDatabase.CONFLICT_IGNORE)
            }
            is BackupMetadata.Draft -> if(sameIdentity && db.rawQuery("SELECT 1 FROM peers WHERE pin=?",
                arrayOf(record.peer)).use{it.moveToFirst()} && !db.rawQuery("SELECT 1 FROM drafts WHERE peer=?",
                arrayOf(record.peer)).use{it.moveToFirst()}) {
                val bytes=record.body.toByteArray(Charsets.UTF_8)
                try{check(db.insertOrThrow("drafts",null,ContentValues().apply{
                    put("peer",record.peer);put("body",protection.seal(bytes,"draft",record.peer))
                })!=-1L)}finally{bytes.fill(0)}
            }
            is BackupMetadata.Pin -> if(sameIdentity && hasOriginal(db,record.peer,record.id,record.outgoing)) {
                db.insertWithOnConflict("pinned_messages",null,ContentValues().apply{
                    put("peer",record.peer);put("id",record.id);put("outgoing",if(record.outgoing)1 else 0)
                },SQLiteDatabase.CONFLICT_IGNORE)
            }
            is BackupMetadata.Call -> if(db.rawQuery("SELECT count(*) FROM call_history",null).use{
                check(it.moveToFirst());it.getInt(0)<500
            }) {
                db.insertWithOnConflict("call_history",null,ContentValues().apply{
                    put("id",record.id);put("peer",record.peer);put("outgoing",if(record.outgoing)1 else 0)
                    put("kind",record.kind);put("outcome",record.outcome);put("started",record.started);put("duration",record.duration)
                },SQLiteDatabase.CONFLICT_IGNORE)
            }
            is BackupMetadata.Expiry -> {
                val args=arrayOf(record.peer,if(record.outgoing)"1" else "0",record.id)
                val message=query("WHERE peer=? AND outgoing=? AND id=?",args).singleOrNull()
                if(message!=null && (sameIdentity || message.historical)){
                    require(mode==3 || message.kind==mode)
                    val existing=db.rawQuery("SELECT ttl,expires FROM message_expiry WHERE peer=? AND outgoing=? AND id=?",args)
                        .use{if(it.moveToFirst())BackupExpiry(it.getInt(0),it.getLong(1))else null}
                    val merged=BackupExpiryPolicy.merge(existing,record.expiry,record.outgoing,message.delivered,message.historical)
                    if(merged!=null){
                        if(BackupExpiryPolicy.due(merged,System.currentTimeMillis(),message.delivered,message.historical,message.mutationPending)){
                            deleteLocal(message)
                        }else if(merged!=existing)check(db.insertWithOnConflict("message_expiry",null,ContentValues().apply{
                            put("peer",record.peer);put("outgoing",if(record.outgoing)1 else 0);put("id",record.id)
                            put("ttl",merged.days);put("expires",merged.expires)
                        },SQLiteDatabase.CONFLICT_REPLACE)!=-1L)
                    }
                }
            }
            is BackupMetadata.Signal -> if(sameIdentity){
                val s=record.signal
                val outgoing=s.author==localPin
                if(hasOriginal(db,record.peer,s.id,outgoing) && !isHistorical(db,record.peer,outgoing,s.id)){
                    val args=signalArgs(record.peer,s,record.actor)
                    val exists=db.rawQuery("SELECT 1 FROM message_signals WHERE peer=? AND id=? AND author=? AND actor=? AND kind=?",args)
                        .use{it.moveToFirst()}
                    // Existing local state wins, including a pending reaction/read receipt.
                    if(!exists)saveSignal(db,record.peer,record.actor,s,false)
                }
            }
        }
    }

    fun writeBackup(output: java.io.DataOutputStream, mode: Int) {
        require(mode in 1..3)
        val db = readableDatabase
        db.beginTransaction()
        try {
            peers().forEach {
                output.writeByte(1)
                output.writeUTF(it.invitation())
            }
            db.rawQuery(
                "SELECT id, peer, kind, bytes, outgoing, delivered, time FROM messages WHERE kind = ? OR CAST(? AS INTEGER) = 3 ORDER BY time",
                arrayOf(mode.toString(), mode.toString())
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    output.writeByte(2)
                    output.writeUTF(cursor.getString(0))
                    output.writeUTF(cursor.getString(1))
                    output.writeByte(cursor.getInt(2))
                    output.writeBoolean(cursor.getInt(4) != 0)
                    output.writeBoolean(cursor.getInt(5) != 0)
                    output.writeLong(cursor.getLong(6))
                    val bytes = clearMessage(cursor.getString(1),cursor.getInt(4)!=0,cursor.getString(0),cursor.getInt(2),cursor.getBlob(3))
                    output.writeInt(bytes.size)
                    output.write(bytes)
                }
            }
            output.writeByte(0)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun restoreBackup(input: java.io.DataInputStream) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            var record = input.readUnsignedByte()
            while (record != 0) {
                when (record) {
                    1 -> {
                        val restored = Peer.parse(input.readUTF())
                        val existing = peers().firstOrNull { it.number == restored.number || it.pin == restored.pin }
                        if (existing == null) {
                            db.insertOrThrow("peers", null, ContentValues().apply {
                                put("number", restored.number)
                                put("pin", restored.pin)
                                put("invitation", restored.invitation())
                            })
                        }
                    }
                    2 -> {
                        val id = UUID.fromString(input.readUTF()).toString()
                        val peer = input.readUTF()
                        require(peer.matches(Regex("[0-9a-f]{64}")))
                        val kind = input.readUnsignedByte()
                        val outgoing = input.readBoolean()
                        val delivered = input.readBoolean()
                        val time = input.readLong()
                        val size = input.readInt()
                        require(validPayloadSize(kind, size))
                        val bytes = ByteArray(size).apply { input.readFully(this) }
                        requireValidPayload(kind, bytes)
                        if(deleted(db,peer,outgoing,id)==null) {
                            insert(Message(id, peer, kind, bytes, outgoing, delivered, time))
                        }
                    }
                    else -> error("Unknown record")
                }
                record = input.readUnsignedByte()
            }
            require(input.read() == -1)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun query(clause: String, arguments: Array<String>): List<Message> = readableDatabase.rawQuery(
        "SELECT id, peer, kind, bytes, outgoing, delivered, time, rowid FROM messages $clause", arguments
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                val id=cursor.getString(0); val pin=cursor.getString(1)
                val outgoing=cursor.getInt(4)!=0
                val change=mutation(readableDatabase,pin,outgoing,id)
                add(Message(id,pin,cursor.getInt(2),
                    change?.takeIf { it.action==MessageMutation.EDIT }?.body ?: clearMessage(pin,outgoing,id,cursor.getInt(2),cursor.getBlob(3)),
                    outgoing,cursor.getInt(5)!=0,cursor.getLong(6),
                    change?.action==MessageMutation.EDIT,change?.pending==true,isHistorical(readableDatabase,pin,outgoing,id),cursor.getLong(7)))
            }
        }
    }
}
