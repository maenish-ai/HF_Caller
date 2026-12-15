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
    val time: Long
)

internal data class ChatPreferences(val pinned: Boolean = false, val archived: Boolean = false,
                                    val blocked: Boolean = false, val unread: Int = 0)

internal data class MessageCursor(val id: String, val outgoing: Boolean, val time: Long) {
    constructor(message: Message) : this(message.id, message.outgoing, message.time)
}

internal class ChatStore(context: Context, name: String = "hfcaller.db") : SQLiteOpenHelper(context, name, null, 4) {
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

    override fun onUpgrade(db: SQLiteDatabase, previous: Int, current: Int) {
        if (previous < 2) createDrafts(db)
        if (previous < 3) createChatPreferences(db)
        if (previous < 4) createConversationState(db)
    }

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
                it.getInt(0) to it.getBlob(1)
            }
            require(existing.first==message.kind && existing.second.contentEquals(message.bytes))
            val count=db.rawQuery("SELECT count(*) FROM deleted_messages",null).use {
                check(it.moveToFirst());it.getInt(0)
            }
            require(count<10000) { "Local deletion record limit reached" }
            check(db.insertOrThrow("deleted_messages",null,ContentValues().apply {
                put("peer",message.peer);put("outgoing",if(message.outgoing)1 else 0);put("id",message.id)
                put("kind",existing.first);put("digest",digest(existing.second))
            })!=-1L)
            check(db.delete("messages","peer=? AND outgoing=? AND id=?",args)==1)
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
                require(it.moveToFirst());it.getInt(0) to it.getBlob(1)
            }
            require(original.first==message.kind && original.second.contentEquals(message.bytes))
            val target=queueForLinkedPin(targetPin,original.first,original.second)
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
    ).use { if (it.moveToFirst()) it.getString(0) else "" }

    fun saveDraft(pin: String, body: String) {
        require(pin.matches(Regex("[0-9a-f]{64}")))
        require(body.toByteArray(Charsets.UTF_8).size <= MAX_TEXT)
        val db = writableDatabase
        if (body.isEmpty()) {
            db.delete("drafts", "peer = ?", arrayOf(pin))
        } else {
            db.insertWithOnConflict("drafts", null, ContentValues().apply {
                put("peer", pin)
                put("body", body)
            }, SQLiteDatabase.CONFLICT_REPLACE).also { check(it != -1L) }
        }
    }

    /** A draft is removed only after its message has been durably queued. */
    fun queueDraft(peer: Peer, body: String) {
        require(body.isNotBlank())
        val db = writableDatabase
        db.beginTransaction()
        try {
            queueForLinkedPin(peer.pin, 1, body.toByteArray(Charsets.UTF_8))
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

    fun queue(peer: Peer, kind: Int, bytes: ByteArray) {
        require(!preferences(peer.pin).blocked)
        requireValidPayload(kind, bytes)
        insert(Message(UUID.randomUUID().toString(), peer.pin, kind, bytes, true, false, System.currentTimeMillis()), strict = true)
    }

    fun receive(pin: String, id: String, kind: Int, bytes: ByteArray) {
        require(pin.matches(Regex("[0-9a-f]{64}")))
        requireValidPayload(kind, bytes)
        val values = ContentValues().apply {
            put("id", id)
            put("peer", pin)
            put("kind", kind)
            put("bytes", bytes)
            put("outgoing", false)
            put("delivered", true)
            put("time", System.currentTimeMillis())
        }
        val db = writableDatabase
        db.beginTransaction()
        try {
            require(!preferences(pin).blocked)
            val tombstone=deleted(db,pin,false,id)
            if(tombstone!=null) {
                require(tombstone.first==kind && MessageDigest.isEqual(tombstone.second,digest(bytes)))
                db.setTransactionSuccessful()
                return
            }
            val inserted = db.insertWithOnConflict("messages", null, values, SQLiteDatabase.CONFLICT_IGNORE)
            if (inserted == -1L) {
                val matchesStoredMessage = db.rawQuery(
                    "SELECT kind, bytes FROM messages WHERE peer = ? AND outgoing = 0 AND id = ?",
                    arrayOf(pin, id)
                ).use { cursor ->
                    cursor.moveToFirst() && cursor.getInt(0) == kind && cursor.getBlob(1).contentEquals(bytes)
                }
                require(matchesStoredMessage) { "Conflicting payload for an existing message ID" }
            } else {
                ensureConversation(db,pin)
                db.execSQL("UPDATE conversation_state SET unread=min(unread+1,9999) WHERE peer=?",arrayOf(pin))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun insert(message: Message, strict: Boolean = false) {
        val values = ContentValues().apply {
            put("id", message.id)
            put("peer", message.peer)
            put("kind", message.kind)
            put("bytes", message.bytes)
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

    fun acknowledge(message: Message) {
        writableDatabase.update("messages", ContentValues().apply { put("delivered", true) },
            "peer = ? AND id = ? AND outgoing = 1", arrayOf(message.peer, message.id))
    }

    fun messages(pin: String): List<Message> = query(
        "WHERE peer = ? ORDER BY time DESC, rowid DESC LIMIT 30", arrayOf(pin)
    ).asReversed()

    /** Stable page boundary even when several messages share a timestamp. */
    fun messagesBefore(pin: String, before: MessageCursor): List<Message> = query(
        """WHERE peer = ? AND (time < ? OR (time = ? AND rowid <
            (SELECT rowid FROM messages WHERE peer = ? AND outgoing = ? AND id = ?)))
            ORDER BY time DESC, rowid DESC LIMIT 30""",
        arrayOf(pin, before.time.toString(), before.time.toString(), pin,
            if (before.outgoing) "1" else "0", before.id)
    ).asReversed()

    /** Literal, peer-scoped text search; no image decoding and no SQL wildcard interpretation. */
    fun searchMessages(pin: String, term: String): List<Message> {
        val needle = term.trim()
        require(needle.length in 1..200)
        return query(
            "WHERE peer = ? AND kind = 1 AND instr(lower(CAST(bytes AS TEXT)), lower(?)) > 0 ORDER BY time DESC, rowid DESC LIMIT 50",
            arrayOf(pin, needle)
        ).asReversed()
    }

    fun pendingPeerPins(): Set<String> = readableDatabase.rawQuery(
        "SELECT DISTINCT peer FROM messages WHERE outgoing = 1 AND delivered = 0", null
    ).use { cursor ->
        buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
    }

    fun pending(pin: String, attachmentOnly: Boolean? = null): List<Message> {
        if(preferences(pin).blocked) return emptyList()
        val kind = when (attachmentOnly) {
            true -> "AND kind = 3"
            false -> "AND kind IN (1, 2)"
            null -> ""
        }
        return query(
            "WHERE peer = ? AND outgoing = 1 AND delivered = 0 $kind ORDER BY time, rowid LIMIT 25",
            arrayOf(pin)
        )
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
                    val bytes = cursor.getBlob(3)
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
        "SELECT id, peer, kind, bytes, outgoing, delivered, time FROM messages $clause", arguments
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(Message(
                cursor.getString(0), cursor.getString(1), cursor.getInt(2), cursor.getBlob(3),
                cursor.getInt(4) != 0, cursor.getInt(5) != 0, cursor.getLong(6)
            ))
        }
    }
}
