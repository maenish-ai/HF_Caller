package com.hfcaller

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.UUID
import java.security.MessageDigest

internal enum class GroupLocalState { PENDING, ACTIVE, REMOVED, DECLINED }
internal enum class RosterResult { STORED, UNCHANGED, GAP, CONFLICT, STALE }

internal data class StoredGroup(
    val verified: VerifiedGroupRoster,
    val state: GroupLocalState,
    val requiredRevision: Long,
    val conflicted: Boolean
)

/**
 * Local durable membership policy. Callers must obtain authenticatedOwnerPin from
 * the existing pinned TLS session or an explicitly selected paired owner.
 * No network or UI is connected yet. Group data is not part of HFB1/HFB2 backups.
 */
internal class GroupStore(
    context: Context,
    private val localPin: String,
    private val isPaired: (String) -> Boolean,
    name: String = "hfcaller_groups.db"
) : SQLiteOpenHelper(context, name, null, 1) {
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
    }

    override fun onUpgrade(db: SQLiteDatabase, previous: Int, current: Int) {
        error("Unsupported group database upgrade")
    }

    private fun validId(id: String) = UUID.fromString(id).toString() == id

    private fun trusted(owner: String): Boolean = owner == localPin || isPaired(owner)

    private fun read(db: SQLiteDatabase, id: String): StoredGroup? =
        db.rawQuery("SELECT owner,envelope,state,required_revision,conflicted FROM groups WHERE id=?",
            arrayOf(id)).use { cursor ->
            if (!cursor.moveToFirst()) null else {
                val verified = GroupRosterCodec.verify(cursor.getBlob(1), cursor.getString(0))
                check(verified.roster.groupId == id)
                StoredGroup(verified, GroupLocalState.valueOf(cursor.getString(2)),
                    cursor.getLong(3), cursor.getInt(4) != 0)
            }
        }

    fun get(id: String): StoredGroup? {
        require(validId(id))
        return read(readableDatabase, id)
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
            put("envelope", envelope)
            put("state", state.name)
            put("required_revision", requiredRevision)
            put("conflicted", if (conflicted) 1 else 0)
        }
        check(db.insertWithOnConflict("groups", null, values, SQLiteDatabase.CONFLICT_REPLACE) != -1L)
    }

    private fun markConflict(db: SQLiteDatabase, id: String): RosterResult {
        check(db.update("groups", ContentValues().apply { put("conflicted", 1) },
            "id=?", arrayOf(id)) == 1)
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
            db.delete("roster_witnesses", "group_id=? AND revision<=?",
                arrayOf(roster.groupId, roster.revision.toString()))
            RosterResult.STORED
        }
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

    /** Fail closed for unknown or stale revisions, unpaired peers, gaps and tombstones. */
    fun permitsTraffic(id: String, senderPin: String, revision: Long): Boolean {
        val current = get(id) ?: return false
        return current.state == GroupLocalState.ACTIVE && !current.conflicted &&
            current.requiredRevision == current.verified.roster.revision &&
            trusted(current.verified.roster.ownerPin) && trusted(senderPin) &&
            GroupRosterCodec.permitsTraffic(current.verified, localPin, senderPin, revision)
    }

    companion object {
        const val MAX_GROUPS = 128 // includes retained tombstones; no silent eviction
        const val MAX_GAP_WITNESSES = 16 // overflow suspends group for reviewed recovery
    }
}
