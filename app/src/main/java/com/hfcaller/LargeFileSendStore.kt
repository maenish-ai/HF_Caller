package com.hfcaller

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID

internal enum class FileSendState { STAGED, REMOTE_ACCEPTED, CHUNKS_ACKED, COMPLETE, CANCELLED }
internal data class FileSendProgress(val manifest: LargeFileManifest, val state: FileSendState,
                                     val acknowledged: Set<Int>, val remoteCancelConfirmed: Boolean = false)

/** Local outgoing snapshot. No network, implicit send or source URI retention. */
internal class LargeFileSendStore(
    context: Context, private val localPin: String, private val isPaired: (String) -> Boolean,
    name: String = "hfcaller_large_outgoing.db"
) : SQLiteOpenHelper(context, name, null, 3) {
    private val protection=LocalRecordCipher("large-send:"+name+":"+localPin)

    override fun onConfigure(db:SQLiteDatabase){
        super.onConfigure(db)
        db.rawQuery("PRAGMA secure_delete=ON",null).use{check(it.moveToFirst() && it.getInt(0)==1)}
    }
    override fun onOpen(db:SQLiteDatabase){
        super.onOpen(db)
        val exists=db.rawQuery("SELECT EXISTS(SELECT 1 FROM outgoing) OR EXISTS(SELECT 1 FROM outgoing_parts)",null)
            .use{check(it.moveToFirst());it.getInt(0)!=0}
        if(exists)protection.requireExistingKey()
    }
    private fun manifestBytes(pin:String,id:String,raw:ByteArray)=protection.open(raw,"manifest",pin,id)
    private fun partBytes(pin:String,id:String,index:Int,raw:ByteArray)=protection.open(raw,"part",pin,id,index.toString())
    init { require(localPin.matches(Regex("[0-9a-f]{64}"))) }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE outgoing (
            recipient TEXT NOT NULL, transfer_id TEXT NOT NULL, manifest BLOB NOT NULL,
            state TEXT NOT NULL, size INTEGER NOT NULL, PRIMARY KEY(recipient,transfer_id)
        )""")
        db.execSQL("""CREATE TABLE outgoing_parts (
            recipient TEXT NOT NULL, transfer_id TEXT NOT NULL, part INTEGER NOT NULL,
            bytes BLOB NOT NULL, acked INTEGER NOT NULL DEFAULT 0,
            PRIMARY KEY(recipient,transfer_id,part)
        )""")
        createCancelTable(db)
    }

    private fun createCancelTable(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS outgoing_cancel_ack (recipient TEXT NOT NULL, transfer_id TEXT NOT NULL, PRIMARY KEY(recipient,transfer_id))")
    }

    override fun onUpgrade(db: SQLiteDatabase, previous: Int, current: Int) {
        require(previous in 1..2 && current==3)
        createCancelTable(db)
        if(previous==2)return // Existing encrypted records remain unchanged.
        // SQLiteOpenHelper wraps the upgrade in a transaction. Never mark a partial migration complete.
        var manifestRow=Long.MIN_VALUE
        while(true){
            val row=db.rawQuery("SELECT rowid,recipient,transfer_id,manifest FROM outgoing WHERE rowid>? ORDER BY rowid LIMIT 1",
                arrayOf(manifestRow.toString())).use{cursor->
                if(cursor.moveToFirst())MigrationPart(cursor.getLong(0),cursor.getString(1),cursor.getString(2),0,cursor.getBlob(3))else null
            }?:break
            check(db.update("outgoing",ContentValues().apply{put("manifest",protection.seal(row.bytes,"manifest",row.pin,row.id))},
                "rowid=?",arrayOf(row.row.toString()))==1)
            manifestRow=row.row
        }
        // Keyset pagination prevents a large CursorWindow and avoids updating a live scan.
        var last=Long.MIN_VALUE
        while(true){
            val row=db.rawQuery("SELECT rowid,recipient,transfer_id,part,bytes FROM outgoing_parts WHERE rowid>? ORDER BY rowid LIMIT 1",
                arrayOf(last.toString())).use{cursor->
                if(cursor.moveToFirst())MigrationPart(cursor.getLong(0),cursor.getString(1),cursor.getString(2),cursor.getInt(3),cursor.getBlob(4))else null
            }?:break
            check(db.update("outgoing_parts",ContentValues().apply{
                put("bytes",protection.seal(row.bytes,"part",row.pin,row.id,row.index.toString()))
            },"rowid=?",arrayOf(row.row.toString()))==1)
            last=row.row
        }
    }

    private data class MigrationPart(val row:Long,val pin:String,val id:String,val index:Int,val bytes:ByteArray)

    private fun <T> transaction(block: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val result = block(db)
            db.setTransactionSuccessful()
            return result
        } finally { db.endTransaction() }
    }

    private fun key(recipient: String, id: String): Array<String> {
        require(recipient.matches(Regex("[0-9a-f]{64}")) && recipient != localPin)
        require(UUID.fromString(id).toString() == id)
        return arrayOf(recipient, id)
    }

    private data class Entry(val manifest: LargeFileManifest, val state: FileSendState)

    private fun read(db: SQLiteDatabase, recipient: String, id: String): Entry? =
        db.rawQuery("SELECT manifest,state,size FROM outgoing WHERE recipient=? AND transfer_id=?",
            key(recipient,id)).use {
            if (!it.moveToFirst()) null else {
                val m = LargeFileCodec.decodeManifest(manifestBytes(recipient,id,it.getBlob(0)), localPin, recipient)
                check(m.transferId == id && m.size == it.getLong(2))
                Entry(m, FileSendState.valueOf(it.getString(1)))
            }
        }

    private fun setState(db: SQLiteDatabase, recipient: String, id: String, state: FileSendState) {
        check(db.update("outgoing", ContentValues().apply { put("state", state.name) },
            "recipient=? AND transfer_id=?", key(recipient,id)) == 1)
    }

    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }

    /** Caller owns and closes the selected source. Read only bounded chunks, once.
     * Any short/long source, I/O error or quota failure rolls back every part.
     */
    fun stage(input: InputStream, size: Long, name: String?, mime: String?, recipient: String): LargeFileManifest {
        require(size in 1..LargeFileCodec.MAX_FILE && isPaired(recipient))
        val id = UUID.randomUUID().toString()
        key(recipient,id)
        return transaction { db ->
            require(isPaired(recipient))
            val records = db.rawQuery("SELECT count(*) FROM outgoing", null).use {
                check(it.moveToFirst()); it.getInt(0)
            }
            val reserved = db.rawQuery("SELECT coalesce(sum(size),0),count(*) FROM outgoing WHERE state NOT IN ('CANCELLED','COMPLETE')", null).use {
                check(it.moveToFirst()); it.getLong(0) to it.getInt(1)
            }
            val recipientCount = db.rawQuery("SELECT count(*) FROM outgoing WHERE recipient=? AND state NOT IN ('CANCELLED','COMPLETE')",
                arrayOf(recipient)).use { check(it.moveToFirst()); it.getInt(0) }
            require(records < MAX_RECORDS && reserved.second < MAX_ACTIVE &&
                recipientCount < MAX_PER_RECIPIENT && size <= MAX_RESERVED - reserved.first)
            val whole = MessageDigest.getInstance("SHA-256")
            val count = ((size + LargeFileCodec.CHUNK_SIZE - 1) / LargeFileCodec.CHUNK_SIZE).toInt()
            val hashes = ArrayList<String>(count)
            repeat(count) { index ->
                val bytes = ExactTransferInput.read(input, LargeFileCodec.chunkLength(size, index), LargeFileCodec.CHUNK_SIZE)
                try {
                    whole.update(bytes)
                    hashes.add(hex(digest(bytes)))
                    check(db.insertOrThrow("outgoing_parts", null, ContentValues().apply {
                        put("recipient", recipient); put("transfer_id", id); put("part", index)
                        put("bytes", protection.seal(bytes,"part",recipient,id,index.toString())); put("acked", 0)
                    }) != -1L)
                } finally { bytes.fill(0) }
            }
            ExactTransferInput.requireEnd(input)
            require(isPaired(recipient))
            val manifest = LargeFileManifest(id, localPin, recipient, AttachmentCodec.safeName(name),
                AttachmentCodec.safeMime(mime), size, hex(whole.digest()), hashes.toList())
            val encoded = LargeFileCodec.encodeManifest(manifest)
            check(db.insertOrThrow("outgoing", null, ContentValues().apply {
                put("recipient", recipient); put("transfer_id", id); put("manifest", protection.seal(encoded,"manifest",recipient,id))
                put("state", FileSendState.STAGED.name); put("size", size)
            }) != -1L)
            manifest
        }
    }

    fun progress(recipient: String, id: String): FileSendProgress? = transaction { db ->
        val entry = read(db,recipient,id) ?: return@transaction null
        val acknowledged = if (entry.state == FileSendState.COMPLETE) entry.manifest.chunkHashes.indices.toSet()
            else db.rawQuery("SELECT part FROM outgoing_parts WHERE recipient=? AND transfer_id=? AND acked=1",
                key(recipient,id)).use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getInt(0)) } }
        val confirmed = entry.state == FileSendState.CANCELLED && db.rawQuery(
            "SELECT 1 FROM outgoing_cancel_ack WHERE recipient=? AND transfer_id=?", key(recipient,id)).use { it.moveToFirst() }
        FileSendProgress(entry.manifest, entry.state, acknowledged, confirmed)
    }

    fun list(recipient: String): List<FileSendProgress> = transaction { db ->
        require(recipient.matches(Regex("[0-9a-f]{64}")) && recipient != localPin)
        val ids=db.rawQuery("SELECT transfer_id FROM outgoing WHERE recipient=? ORDER BY rowid DESC",
            arrayOf(recipient)).use { cursor -> buildList { while(cursor.moveToNext()) add(cursor.getString(0)) } }
        ids.map { requireNotNull(progress(recipient,it)) }
    }

    /** Manifest bytes are offered only to the explicitly selected, still-linked recipient. */
    fun offer(recipient: String, id: String): ByteArray = transaction { db ->
        val e = requireNotNull(read(db,recipient,id))
        require(isPaired(recipient) && e.state != FileSendState.CANCELLED)
        LargeFileCodec.encodeManifest(e.manifest)
    }

    /** Caller must pass the authenticated recipient pin and its exact accepted manifest digest. */
    fun remoteAccepted(recipient: String, id: String, manifestDigest: ByteArray) = transaction { db ->
        val e = requireNotNull(read(db,recipient,id))
        require(isPaired(recipient) && e.state != FileSendState.CANCELLED &&
            MessageDigest.isEqual(manifestDigest, LargeFileCodec.manifestDigest(e.manifest)))
        if (e.state == FileSendState.STAGED) setState(db,recipient,id,FileSendState.REMOTE_ACCEPTED)
    }

    /** The exact manifest was rejected/deleted by its authenticated recipient. */
    fun remoteCancelled(recipient: String, id: String, manifestDigest: ByteArray) = transaction { db ->
        val e = requireNotNull(read(db,recipient,id))
        require(isPaired(recipient) && MessageDigest.isEqual(manifestDigest,LargeFileCodec.manifestDigest(e.manifest)))
        // A recipient may delete a completed file; retain the historical successful send.
        if (e.state == FileSendState.COMPLETE) return@transaction
        db.delete("outgoing_parts","recipient=? AND transfer_id=?",key(recipient,id))
        setState(db,recipient,id,FileSendState.CANCELLED)
        recordCancelConfirmation(db,recipient,id)
    }

    private fun chunk(db: SQLiteDatabase, e: Entry, index: Int): ByteArray {
        val m = e.manifest
        val bytes = db.rawQuery("SELECT bytes FROM outgoing_parts WHERE recipient=? AND transfer_id=? AND part=?",
            key(m.recipientPin,m.transferId) + index.toString()).use {
            require(it.moveToFirst()); partBytes(m.recipientPin,m.transferId,index,it.getBlob(0))
        }
        return try { LargeFileCodec.encodeChunk(m,index,bytes,localPin) } finally { bytes.fill(0) }
    }

    /** No bytes before exact remote acceptance. Reload one missing part per negotiated request. */
    fun nextChunk(recipient: String, id: String): Pair<Int,ByteArray>? = transaction { db ->
        val e = requireNotNull(read(db,recipient,id))
        require(isPaired(recipient) && e.state in listOf(FileSendState.REMOTE_ACCEPTED, FileSendState.CHUNKS_ACKED))
        val index = db.rawQuery("SELECT part FROM outgoing_parts WHERE recipient=? AND transfer_id=? AND acked=0 ORDER BY part LIMIT 1",
            key(recipient,id)).use { if (it.moveToFirst()) it.getInt(0) else null }
        index?.let { it to chunk(db,e,it) }
    }

    /** ACK is scoped to the exact recipient and framed chunk, not merely its index. */
    fun acknowledge(recipient: String, id: String, index: Int, frameDigest: ByteArray) = transaction { db ->
        val e = requireNotNull(read(db,recipient,id))
        require(isPaired(recipient) && e.state in listOf(FileSendState.REMOTE_ACCEPTED,FileSendState.CHUNKS_ACKED))
        val frame = chunk(db,e,index)
        try { require(MessageDigest.isEqual(frameDigest,digest(frame))) }
        finally { frame.fill(0) }
        check(db.update("outgoing_parts", ContentValues().apply { put("acked",1) },
            "recipient=? AND transfer_id=? AND part=?", key(recipient,id) + index.toString()) == 1)
        val left = db.rawQuery("SELECT count(*) FROM outgoing_parts WHERE recipient=? AND transfer_id=? AND acked=0",
            key(recipient,id)).use { check(it.moveToFirst()); it.getInt(0) }
        if (left == 0) setState(db,recipient,id,FileSendState.CHUNKS_ACKED)
    }

    /** Only a separate authenticated whole-file completion acknowledgement releases the snapshot. */
    fun complete(recipient: String, id: String, manifestDigest: ByteArray) = transaction { db ->
        val e = requireNotNull(read(db,recipient,id))
        require(isPaired(recipient) && e.state in listOf(FileSendState.CHUNKS_ACKED,FileSendState.COMPLETE))
        require(MessageDigest.isEqual(manifestDigest,LargeFileCodec.manifestDigest(e.manifest)))
        db.delete("outgoing_parts","recipient=? AND transfer_id=?",key(recipient,id))
        setState(db,recipient,id,FileSendState.COMPLETE)
    }

    fun cancel(recipient: String, id: String) = transaction { db ->
        val e = requireNotNull(read(db,recipient,id))
        require(e.state != FileSendState.COMPLETE)
        db.delete("outgoing_parts","recipient=? AND transfer_id=?",key(recipient,id))
        setState(db,recipient,id,FileSendState.CANCELLED)
    }

    /** Only an already locally cancelled transfer can request remote cancellation. */
    fun cancellationDigest(recipient: String, id: String): ByteArray = transaction { db ->
        val e = requireNotNull(read(db,recipient,id))
        require(isPaired(recipient) && e.state == FileSendState.CANCELLED)
        LargeFileCodec.manifestDigest(e.manifest)
    }

    fun confirmRemoteCancellation(recipient: String, id: String, manifestDigest: ByteArray) = transaction { db ->
        val e = requireNotNull(read(db,recipient,id))
        require(isPaired(recipient) && e.state == FileSendState.CANCELLED)
        require(MessageDigest.isEqual(manifestDigest, LargeFileCodec.manifestDigest(e.manifest)))
        recordCancelConfirmation(db,recipient,id)
    }

    private fun recordCancelConfirmation(db: SQLiteDatabase,recipient: String,id: String) {
        db.insertWithOnConflict("outgoing_cancel_ack",null,ContentValues().apply {
            put("recipient",recipient); put("transfer_id",id)
        },SQLiteDatabase.CONFLICT_IGNORE)
        check(db.rawQuery("SELECT 1 FROM outgoing_cancel_ack WHERE recipient=? AND transfer_id=?",key(recipient,id)).use { it.moveToFirst() })
    }

    fun storedPayloadBytes():Long=readableDatabase.rawQuery(
        "SELECT coalesce(sum(length(bytes)-29),0) FROM outgoing_parts",null).use{check(it.moveToFirst());it.getLong(0)}

    companion object {
        const val MAX_RECORDS = 128
        const val MAX_ACTIVE = 8
        const val MAX_PER_RECIPIENT = 4
        const val MAX_RESERVED = 64L * 1024 * 1024
    }
}
