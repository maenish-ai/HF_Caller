package com.hfcaller

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.OutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID

internal enum class FileReceiveState { OFFERED, ACCEPTED, COMPLETE, CANCELLED }
internal data class FileOfferResult(val state:FileReceiveState,val created:Boolean)
internal data class FileReceiveProgress(val manifest: LargeFileManifest, val state: FileReceiveState,
                                        val received: Set<Int>)

/** Staged receive-only foundation. No network, automatic export or UI wired up. */
internal class LargeFileReceiveStore(
    context: Context, private val localPin: String, private val isPaired: (String) -> Boolean,
    name: String = "hfcaller_large_files.db"
) : SQLiteOpenHelper(context, name, null, 3) {
    private val protection=LocalRecordCipher("large-receive:"+name+":"+localPin)

    override fun onConfigure(db:SQLiteDatabase){
        super.onConfigure(db)
        db.rawQuery("PRAGMA secure_delete=ON",null).use{check(it.moveToFirst() && it.getInt(0)==1)}
    }
    override fun onOpen(db:SQLiteDatabase){
        super.onOpen(db)
        val exists=db.rawQuery("SELECT EXISTS(SELECT 1 FROM transfers) OR EXISTS(SELECT 1 FROM chunks) OR EXISTS(SELECT 1 FROM file_archives) OR EXISTS(SELECT 1 FROM file_archive_parts)",null)
            .use{check(it.moveToFirst());it.getInt(0)!=0}
        if(exists)protection.requireExistingKey()
    }
    private fun manifestBytes(pin:String,id:String,raw:ByteArray)=protection.open(raw,"manifest",pin,id)
    private fun partBytes(pin:String,id:String,index:Int,raw:ByteArray)=protection.open(raw,"part",pin,id,index.toString())
    init { require(localPin.matches(Regex("[0-9a-f]{64}"))) }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE transfers (
            sender TEXT NOT NULL, transfer_id TEXT NOT NULL, manifest BLOB NOT NULL,
            state TEXT NOT NULL, size INTEGER NOT NULL, PRIMARY KEY(sender,transfer_id)
        )""")
        db.execSQL("""CREATE TABLE chunks (
            sender TEXT NOT NULL, transfer_id TEXT NOT NULL, part INTEGER NOT NULL,
            bytes BLOB NOT NULL, PRIMARY KEY(sender,transfer_id,part)
        )""")
        createArchiveTables(db)
    }

    private fun createArchiveTables(db:SQLiteDatabase){
        db.execSQL("""CREATE TABLE IF NOT EXISTS file_archives(
            sender TEXT NOT NULL,recipient TEXT NOT NULL,transfer_id TEXT NOT NULL,
            manifest BLOB NOT NULL,size INTEGER NOT NULL,PRIMARY KEY(sender,recipient,transfer_id))""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS file_archive_parts(
            sender TEXT NOT NULL,recipient TEXT NOT NULL,transfer_id TEXT NOT NULL,part INTEGER NOT NULL,
            bytes BLOB NOT NULL,PRIMARY KEY(sender,recipient,transfer_id,part))""")
    }

    override fun onUpgrade(db: SQLiteDatabase, previous: Int, current: Int) {
        require(previous in 1..2 && current==3)
        createArchiveTables(db)
        if(previous==2)return
        // SQLiteOpenHelper wraps the upgrade in a transaction. Never mark a partial migration complete.
        var manifestRow=Long.MIN_VALUE
        while(true){
            val row=db.rawQuery("SELECT rowid,sender,transfer_id,manifest FROM transfers WHERE rowid>? ORDER BY rowid LIMIT 1",
                arrayOf(manifestRow.toString())).use{cursor->
                if(cursor.moveToFirst())MigrationPart(cursor.getLong(0),cursor.getString(1),cursor.getString(2),0,cursor.getBlob(3))else null
            }?:break
            check(db.update("transfers",ContentValues().apply{put("manifest",protection.seal(row.bytes,"manifest",row.pin,row.id))},
                "rowid=?",arrayOf(row.row.toString()))==1)
            manifestRow=row.row
        }
        // Keyset pagination prevents a large CursorWindow and avoids updating a live scan.
        var last=Long.MIN_VALUE
        while(true){
            val row=db.rawQuery("SELECT rowid,sender,transfer_id,part,bytes FROM chunks WHERE rowid>? ORDER BY rowid LIMIT 1",
                arrayOf(last.toString())).use{cursor->
                if(cursor.moveToFirst())MigrationPart(cursor.getLong(0),cursor.getString(1),cursor.getString(2),cursor.getInt(3),cursor.getBlob(4))else null
            }?:break
            check(db.update("chunks",ContentValues().apply{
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

    private fun key(sender: String, id: String): Array<String> {
        require(sender.matches(Regex("[0-9a-f]{64}")) && sender != localPin)
        require(UUID.fromString(id).toString() == id)
        return arrayOf(sender, id)
    }

    private data class Entry(val manifest: LargeFileManifest, val state: FileReceiveState, val raw: ByteArray)

    private fun read(db: SQLiteDatabase, sender: String, id: String): Entry? =
        db.rawQuery("SELECT manifest,state,size FROM transfers WHERE sender=? AND transfer_id=?", key(sender, id)).use {
            if (!it.moveToFirst()) null else {
                val raw = manifestBytes(sender,id,it.getBlob(0))
                val manifest = LargeFileCodec.decodeManifest(raw, sender, localPin)
                check(manifest.transferId == id && manifest.size == it.getLong(2))
                Entry(manifest, FileReceiveState.valueOf(it.getString(1)), raw)
            }
        }

    private fun setState(db: SQLiteDatabase, sender: String, id: String, state: FileReceiveState) {
        check(db.update("transfers", ContentValues().apply { put("state", state.name) },
            "sender=? AND transfer_id=?", key(sender, id)) == 1)
    }

    private fun indices(db: SQLiteDatabase, sender: String, id: String): Set<Int> =
        db.rawQuery("SELECT part FROM chunks WHERE sender=? AND transfer_id=? ORDER BY part", key(sender, id))
            .use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getInt(0)) } }

    /** The authenticated pin comes from the pinned TLS certificate; metadata never authorizes itself. */
    fun offer(frame:ByteArray,authenticatedSenderPin:String):FileReceiveState =
        offerDetailed(frame,authenticatedSenderPin).state
    fun offerDetailed(frame: ByteArray, authenticatedSenderPin: String): FileOfferResult {
        require(frame.size in 1..LargeFileCodec.MAX_MANIFEST && isPaired(authenticatedSenderPin))
        val input = frame.copyOf()
        val manifest = LargeFileCodec.decodeManifest(input, authenticatedSenderPin, localPin)
        val id = manifest.transferId
        return transaction { db ->
            require(isPaired(authenticatedSenderPin))
            val previous = read(db, authenticatedSenderPin, id)
            if (previous != null) {
                require(previous.raw.contentEquals(input)) { "Conflicting transfer ID" }
                return@transaction FileOfferResult(previous.state,false)
            }
            val total = db.rawQuery("SELECT count(*) FROM transfers", null).use {
                check(it.moveToFirst()); it.getInt(0)
            }
            require(total < MAX_RECORDS)
            val (reserved, active) = db.rawQuery(
                "SELECT coalesce(sum(size),0),count(*) FROM transfers WHERE state!='CANCELLED'", null
            ).use { check(it.moveToFirst()); it.getLong(0) to it.getInt(1) }
            val senderCount = db.rawQuery("SELECT count(*) FROM transfers WHERE sender=? AND state!='CANCELLED'",
                arrayOf(authenticatedSenderPin)).use { check(it.moveToFirst()); it.getInt(0) }
            require(active < MAX_ACTIVE && senderCount < MAX_PER_SENDER &&
                manifest.size <= MAX_RESERVED_BYTES - reserved) { "Local file quota reached" }
            check(db.insertOrThrow("transfers", null, ContentValues().apply {
                put("sender", authenticatedSenderPin)
                put("transfer_id", id)
                put("manifest", protection.seal(input,"manifest",authenticatedSenderPin,id))
                put("state", FileReceiveState.OFFERED.name)
                put("size", manifest.size)
            }) != -1L)
            FileOfferResult(FileReceiveState.OFFERED,true)
        }
    }

    fun progress(sender: String, id: String): FileReceiveProgress? = transaction { db ->
        val entry = read(db, sender, id) ?: return@transaction null
        FileReceiveProgress(entry.manifest, entry.state, indices(db, sender, id))
    }

    fun list(sender: String): List<FileReceiveProgress> = transaction { db ->
        require(sender.matches(Regex("[0-9a-f]{64}")) && sender != localPin)
        val ids=db.rawQuery("SELECT transfer_id FROM transfers WHERE sender=? ORDER BY rowid DESC",
            arrayOf(sender)).use { cursor -> buildList { while(cursor.moveToNext()) add(cursor.getString(0)) } }
        ids.map { requireNotNull(progress(sender,it)) }
    }

    /** Explicit user acceptance binds the exact displayed offer, not just an arbitrary transfer ID. */
    fun accept(reviewed: LargeFileManifest) = transaction { db ->
        val entry = requireNotNull(read(db, reviewed.senderPin, reviewed.transferId))
        require(isPaired(reviewed.senderPin) && entry.state == FileReceiveState.OFFERED)
        require(LargeFileCodec.encodeManifest(reviewed).contentEquals(entry.raw))
        setState(db, reviewed.senderPin, reviewed.transferId, FileReceiveState.ACCEPTED)
    }

    /** A duplicate exact chunk is idempotent; no partial or unverified chunk commits. */
    fun receive(sender: String, id: String, frame: ByteArray): Boolean {
        require(frame.size in 1..LargeFileCodec.MAX_FRAME)
        val input = frame.copyOf()
        try {
            return transaction { db ->
                val entry = requireNotNull(read(db, sender, id))
                require(isPaired(sender) && entry.state in listOf(FileReceiveState.ACCEPTED, FileReceiveState.COMPLETE))
                val chunk = LargeFileCodec.decodeChunk(entry.manifest, input, sender, localPin)
                try {
                    val existing = db.rawQuery("SELECT bytes FROM chunks WHERE sender=? AND transfer_id=? AND part=?",
                        key(sender, id) + chunk.index.toString()).use { if (it.moveToFirst()) partBytes(sender,id,chunk.index,it.getBlob(0)) else null }
                    if (existing != null) {
                        try { require(existing.contentEquals(chunk.bytes)) }
                        finally { existing.fill(0) }
                        return@transaction false
                    }
                    require(entry.state == FileReceiveState.ACCEPTED)
                    check(db.insertOrThrow("chunks", null, ContentValues().apply {
                        put("sender", sender)
                        put("transfer_id", id)
                        put("part", chunk.index)
                        put("bytes", protection.seal(chunk.bytes,"part",sender,id,chunk.index.toString()))
                    }) != -1L)
                    true
                } finally { chunk.bytes.fill(0) }
            }
        } finally { input.fill(0) }
    }

    private fun scan(db: SQLiteDatabase, entry: Entry, output: OutputStream? = null) {
        val m = entry.manifest
        val whole = MessageDigest.getInstance("SHA-256")
        var size = 0L
        val parts = indices(db, m.senderPin, m.transferId)
        require(parts == m.chunkHashes.indices.toSet())
        for (index in m.chunkHashes.indices) {
            val bytes = db.rawQuery("SELECT bytes FROM chunks WHERE sender=? AND transfer_id=? AND part=?",
                key(m.senderPin, m.transferId) + index.toString()).use {
                require(it.moveToFirst()); partBytes(m.senderPin,m.transferId,index,it.getBlob(0))
            }
            // Reverify every stored part without assembling the whole file in memory.
            try{
                LargeFileCodec.encodeChunk(m, index, bytes, m.senderPin).fill(0)
                whole.update(bytes)
                size += bytes.size
                output?.write(bytes)
            }finally{bytes.fill(0)}
        }
        val actual = whole.digest()
        try {
            val hash = actual.joinToString("") { "%02x".format(it.toInt() and 255) }
            require(size == m.size && hash == m.wholeHash) { "Whole-file integrity mismatch" }
        } finally {
            actual.fill(0)
        }
    }

    /** Do not expose bytes until every chunk and the entire file have been verified. */
    fun finish(sender: String, id: String) = transaction { db ->
        val entry = requireNotNull(read(db, sender, id))
        require(isPaired(sender) && entry.state in listOf(FileReceiveState.ACCEPTED, FileReceiveState.COMPLETE))
        scan(db, entry)
        setState(db, sender, id, FileReceiveState.COMPLETE)
    }

    /** Explicit export only; caller owns output stream, destination and partial-write error handling. */
    fun export(sender: String, id: String, output: OutputStream) = transaction { db ->
        val entry = requireNotNull(read(db, sender, id))
        require(entry.state == FileReceiveState.COMPLETE)
        scan(db, entry) // Verify the entire file before writing any bytes to the destination.
        scan(db, entry, output)
    }

    /** Validate the reviewed complete file before opening the chosen output provider. */
    fun exportReviewed(reviewed:LargeFileManifest,open:()->OutputStream)=transaction{db->
        val entry=requireNotNull(read(db,reviewed.senderPin,reviewed.transferId))
        require(entry.state==FileReceiveState.COMPLETE && entry.manifest==reviewed)
        scan(db,entry)
        open().use{scan(db,entry,it)}
    }

    /** Cancel/delete content, releasing quota; retain manifest tombstone to prevent silent replay. */
    fun cancel(sender: String, id: String) = transaction { db ->
        requireNotNull(read(db, sender, id))
        db.delete("chunks", "sender=? AND transfer_id=?", key(sender, id))
        setState(db, sender, id, FileReceiveState.CANCELLED)
    }

    /** A paired sender may cancel only its exact, already known incomplete transfer.
     * Completed or exported files cannot be deleted by a sender. Duplicate cancellation is safe. */
    fun cancelFromSender(sender: String, id: String, expected: ByteArray) = transaction { db ->
        require(expected.size == 32 && isPaired(sender))
        val entry = requireNotNull(read(db,sender,id))
        val actualDigest = LargeFileCodec.manifestDigest(entry.manifest)
        try {
            require(MessageDigest.isEqual(expected, actualDigest))
        } finally {
            actualDigest.fill(0)
        }
        require(entry.state != FileReceiveState.COMPLETE)
        db.delete("chunks","sender=? AND transfer_id=?",key(sender,id))
        setState(db,sender,id,FileReceiveState.CANCELLED)
    }

    /** Import/export only completed files. Archived records never participate in direct transfer. */
    fun writeLiveArchive(reviewed:LargeFileManifest,password:CharArray,output:OutputStream)=transaction{db->
        val entry=requireNotNull(read(db,reviewed.senderPin,reviewed.transferId))
        require(entry.state==FileReceiveState.COMPLETE && entry.manifest==reviewed)
        require(indices(db,reviewed.senderPin,reviewed.transferId)==reviewed.chunkHashes.indices.toSet())
        LargeFileArchiveCodec.write(output,password,entry.manifest){index->
            db.rawQuery("SELECT bytes FROM chunks WHERE sender=? AND transfer_id=? AND part=?",
                key(reviewed.senderPin,reviewed.transferId)+index.toString()).use{
                require(it.moveToFirst());partBytes(reviewed.senderPin,reviewed.transferId,index,it.getBlob(0))
            }
        }
    }

    private fun archiveKey(m:LargeFileManifest)=arrayOf(m.senderPin,m.recipientPin,m.transferId)
    private fun archiveFields(m:LargeFileManifest)=ContentValues().apply{
        put("sender",m.senderPin);put("recipient",m.recipientPin);put("transfer_id",m.transferId)
    }
    private fun archiveManifest(sender:String,recipient:String,id:String,packed:ByteArray,size:Long):LargeFileManifest {
        val raw=protection.open(packed,"archive-manifest",sender,recipient,id)
        return try{LargeFileCodec.decodeManifest(raw,sender,recipient).also{require(it.transferId==id && it.size==size)}}
        finally{raw.fill(0)}
    }
    private fun readArchive(db:SQLiteDatabase,m:LargeFileManifest):LargeFileManifest? =
        db.rawQuery("SELECT manifest,size FROM file_archives WHERE sender=? AND recipient=? AND transfer_id=?",archiveKey(m)).use{
            if(!it.moveToFirst())null else archiveManifest(m.senderPin,m.recipientPin,m.transferId,it.getBlob(0),it.getLong(1))
        }
    private fun archivePart(db:SQLiteDatabase,m:LargeFileManifest,index:Int):ByteArray? =
        db.rawQuery("SELECT bytes FROM file_archive_parts WHERE sender=? AND recipient=? AND transfer_id=? AND part=?",
            archiveKey(m)+index.toString()).use{
            if(!it.moveToFirst())null else protection.open(it.getBlob(0),"archive-part",m.senderPin,m.recipientPin,m.transferId,index.toString())
        }
    fun archives():List<LargeFileManifest> = transaction{db->
        db.rawQuery("SELECT sender,recipient,transfer_id,manifest,size FROM file_archives ORDER BY rowid DESC",null).use{c->
            buildList{while(c.moveToNext())add(archiveManifest(c.getString(0),c.getString(1),c.getString(2),c.getBlob(3),c.getLong(4)))}
        }
    }
    fun restoreArchive(input:InputStream,password:CharArray)=transaction{db->
        var reviewed:LargeFileManifest?=null
        LargeFileArchiveCodec.read(input,password,{m->
            reviewed=m
            val existing=readArchive(db,m)
            if(existing!=null)require(existing==m){"Conflicting archived file"}
            else{
                val usage=db.rawQuery("SELECT coalesce(sum(size),0),count(*) FROM file_archives",null).use{
                    check(it.moveToFirst());it.getLong(0) to it.getInt(1)
                }
                require(usage.second<MAX_ARCHIVE_RECORDS && m.size<=MAX_ARCHIVE_BYTES-usage.first)
                val raw=LargeFileCodec.encodeManifest(m)
                try{check(db.insertOrThrow("file_archives",null,archiveFields(m).apply{
                    put("manifest",protection.seal(raw,"archive-manifest",m.senderPin,m.recipientPin,m.transferId));put("size",m.size)
                })!=-1L)}finally{raw.fill(0)}
            }
        },{m,index,bytes->
            val previous=archivePart(db,m,index)
            if(previous!=null){try{require(previous.contentEquals(bytes))}finally{previous.fill(0)}}
            else check(db.insertOrThrow("file_archive_parts",null,archiveFields(m).apply{
                put("part",index)
                put("bytes",protection.seal(bytes,"archive-part",m.senderPin,m.recipientPin,m.transferId,index.toString()))
            })!=-1L)
        })
        requireArchiveCount(db,requireNotNull(reviewed))
    }
    fun writeArchivedFile(reviewed:LargeFileManifest,password:CharArray,output:OutputStream)=transaction{db->
        require(readArchive(db,reviewed)==reviewed)
        requireArchiveCount(db,reviewed)
        LargeFileArchiveCodec.write(output,password,reviewed){index->requireNotNull(archivePart(db,reviewed,index))}
    }
    private fun requireArchiveCount(db:SQLiteDatabase,m:LargeFileManifest){
        val count=db.rawQuery("SELECT count(*) FROM file_archive_parts WHERE sender=? AND recipient=? AND transfer_id=?",archiveKey(m)).use{
            check(it.moveToFirst());it.getInt(0)
        }
        require(count==m.chunkHashes.size)
    }
    private fun scanArchive(db:SQLiteDatabase,m:LargeFileManifest,output:OutputStream?=null){
        requireArchiveCount(db,m)
        val whole=MessageDigest.getInstance("SHA-256")
        var size=0L
        for(index in m.chunkHashes.indices){
            val bytes=requireNotNull(archivePart(db,m,index))
            try{
                LargeFileCodec.encodeChunk(m,index,bytes,m.senderPin).fill(0)
                whole.update(bytes);size+=bytes.size;output?.write(bytes)
            }finally{bytes.fill(0)}
        }
        val actual=whole.digest()
        try {
            require(size==m.size && actual.joinToString(""){"%02x".format(it.toInt() and 255)}==m.wholeHash)
        } finally {
            actual.fill(0)
        }
    }
    /** Verify before opening a user-selected destination; provider write errors may still be partial. */
    fun exportArchivedFile(reviewed:LargeFileManifest,open:()->OutputStream)=transaction{db->
        require(readArchive(db,reviewed)==reviewed)
        scanArchive(db,reviewed)
        open().use{scanArchive(db,reviewed,it)}
    }
    fun deleteArchive(reviewed:LargeFileManifest)=transaction{db->
        require(readArchive(db,reviewed)==reviewed)
        db.delete("file_archive_parts","sender=? AND recipient=? AND transfer_id=?",archiveKey(reviewed))
        check(db.delete("file_archives","sender=? AND recipient=? AND transfer_id=?",archiveKey(reviewed))==1)
    }
    fun archivedPayloadBytes():Long=readableDatabase.rawQuery(
        "SELECT coalesce(sum(size),0) FROM file_archives",null).use{check(it.moveToFirst());it.getLong(0)}

    fun storedPayloadBytes():Long=readableDatabase.rawQuery(
        "SELECT coalesce(sum(length(bytes)-29),0) FROM chunks",null).use{check(it.moveToFirst());it.getLong(0)}

    companion object {
        const val MAX_ARCHIVE_RECORDS=128
        const val MAX_ARCHIVE_BYTES=64L*1024*1024
        const val MAX_RECORDS = 128
        const val MAX_ACTIVE = 8
        const val MAX_PER_SENDER = 4
        const val MAX_RESERVED_BYTES = 64L * 1024 * 1024
    }
}
