package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class GroupDeliveryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val owner = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()
    private val pin = GroupRosterCodec.pin(owner.public.encoded)
    private val first = "a".repeat(64)
    private val second = "b".repeat(64)
    private val id = UUID.randomUUID().toString()

    private fun sign(revision: Long, members: List<String> = listOf(pin, first, second)): ByteArray {
        val roster = GroupRoster(id, revision, "Private", pin, owner.public.encoded, members.sorted())
        return GroupRosterCodec.sign(roster) {
            val signature = Signature.getInstance("SHA256withECDSA")
            signature.initSign(owner.private)
            signature.update(it)
            signature.sign()
        }
    }

    private fun digest(frame: ByteArray) = MessageDigest.getInstance("SHA-256").digest(frame)

    @Test fun fanoutAndRecipientSpecificAckPersistAndOldRevisionCannotSend() {
        val name = "delivery-${UUID.randomUUID()}"
        try {
            var message = ""
            GroupStore(context, pin, { it == first || it == second }, name).use { store ->
                store.createOwned(sign(1))
                message = store.queueText(id, "مرحبا")
                assertEquals(0 to 2, store.deliveryCounts(id, message))
                assertEquals(setOf(id),store.pendingGroupIds())
                val a = store.pendingText(id, first).single()
                val b = store.pendingText(id, second).single()
                assertTrue(runCatching { store.acknowledgeText(id, message, 1, digest(a.frame), second) }.isFailure)
                store.acknowledgeText(id, message, 1, digest(a.frame), first)
                store.acknowledgeText(id, message, 1, digest(a.frame), first)
                assertEquals(1 to 2, store.deliveryCounts(id, message))
                assertTrue(store.pendingText(id, first).isEmpty())
                assertArrayEquals(b.frame, store.pendingText(id, second).single().frame)
            }
            GroupStore(context, pin, { it == first || it == second }, name).use { store ->
                assertEquals(1 to 2, store.deliveryCounts(id, message))
                val old = store.pendingText(id, second).single()
                store.updateOwned(sign(2, listOf(pin, second)))
                assertTrue(store.pendingText(id, second).isEmpty())
                assertTrue(store.pendingGroupIds().isEmpty())
                assertTrue(runCatching { store.pendingText(id, first) }.isFailure)
                assertTrue(runCatching { store.acknowledgeText(id, message, 1, digest(old.frame), second) }.isFailure)
                val fresh = store.queueText(id, "new")
                assertEquals(0 to 1, store.deliveryCounts(id, fresh))
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun receiveRequiresExplicitAcceptanceAndRejectsConflictingMessageId() {
        val name = "group-receive-${UUID.randomUUID()}"
        try {
            val envelope = sign(1)
            val verified = GroupRosterCodec.verify(envelope, pin)
            val packet = GroupTextPacket(id, 1, pin, first, UUID.randomUUID().toString(), "message")
            val frame = GroupPacketCodec.encode(packet, verified, pin)
            GroupStore(context, first, { it == pin || it == second }, name).use { store ->
                store.offer(envelope, pin)
                assertTrue(runCatching { store.receiveText(id, frame, pin) }.isFailure)
                store.accept(store.get(id)!!.verified)
                assertTrue(store.receiveText(id, frame, pin))
                assertFalse(store.receiveText(id, frame, pin))
                assertTrue(runCatching { store.receiveText(id, frame, second) }.isFailure)
                val conflict = GroupPacketCodec.encode(packet.copy(text = "changed"), verified, pin)
                assertTrue(runCatching { store.receiveText(id, conflict, pin) }.isFailure)
                store.offer(sign(3), pin)
                assertTrue(runCatching { store.receiveText(id, frame, pin) }.isFailure)
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun rosterQueuesForDifferentGroupsAreIndependent() {
        val name="roster-independent-${UUID.randomUUID()}"
        try {
            GroupStore(context,pin,{it==first || it==second},name).use{store->
                store.createOwned(sign(1))
                val another=UUID.randomUUID().toString()
                val roster=GroupRoster(id,1,"Private",pin,owner.public.encoded,listOf(pin,first).sorted()).copy(groupId=another)
                val frame=GroupRosterCodec.sign(roster){body->
                    Signature.getInstance("SHA256withECDSA").apply{initSign(owner.private);update(body)}.sign()
                }
                store.createOwned(frame)
                assertTrue((id to first) in store.pendingRosterTargets())
                assertTrue((another to first) in store.pendingRosterTargets())
                val independent=store.nextRoster(first,another)!!
                assertEquals(another,independent.groupId)
                store.acknowledgeRoster(independent,digest(independent.frame))
                assertNull(store.nextRoster(first,another))
                assertNotNull(store.nextRoster(first,id))
            }
        }finally{context.deleteDatabase(name)}
    }

    @Test fun ownerRosterOutboxSurvivesReopenAndDoesNotSendNewRevisionToRemovedMember() {
        val name="roster-outbox-${UUID.randomUUID()}"
        try {
            GroupStore(context,pin,{it==first || it==second},name).use{store->
                store.createOwned(sign(1))
                store.updateOwned(sign(2,listOf(pin,second)))
                store.updateOwned(sign(3,listOf(pin,second)))
                assertEquals(setOf(first,second),store.pendingRosterRecipients())
                val initial=store.nextRoster(first)!!
                assertEquals(1L,initial.revision)
                assertTrue(runCatching{store.acknowledgeRoster(initial,ByteArray(32))}.isFailure)
                store.acknowledgeRoster(initial,digest(initial.frame))
            }
            GroupStore(context,pin,{it==first || it==second},name).use{store->
                val removal=store.nextRoster(first)!!
                assertEquals(2L,removal.revision)
                assertFalse(first in GroupRosterCodec.verify(removal.frame,pin).roster.memberPins)
                store.acknowledgeRoster(removal,digest(removal.frame))
                assertNull(store.nextRoster(first))
                for(rev in 1L..3L){val next=store.nextRoster(second)!!;assertEquals(rev,next.revision);store.acknowledgeRoster(next,digest(next.frame))}
                assertTrue(store.pendingRosterRecipients().isEmpty())
            }
        }finally{context.deleteDatabase(name)}
    }

    @Test fun mutePersistsAcrossReopenAndRosterChangeWithoutSuppressingDelivery() {
        val name = "group-mute-${UUID.randomUUID()}"
        try {
            val envelope = sign(1)
            val verified = GroupRosterCodec.verify(envelope, pin)
            fun frame(text: String): ByteArray = GroupPacketCodec.encode(
                GroupTextPacket(id, 1, pin, first, UUID.randomUUID().toString(), text), verified, pin)
            val silent = frame("silent")
            GroupStore(context, first, { it == pin || it == second }, name).use { store ->
                store.offer(envelope, pin)
                store.accept(store.get(id)!!.verified)
                assertFalse(store.isMuted(id))
                store.setMuted(id, true)
                store.setMuted(id, true)
                assertEquals(GroupReceiveResult(true, false), store.receiveTextResult(id, silent, pin))
                assertEquals(GroupReceiveResult(false, false), store.receiveTextResult(id, silent, pin))
                assertEquals("silent", store.history(id).single().body)
            }
            GroupStore(context, first, { it == pin || it == second }, name).use { store ->
                assertTrue(store.isMuted(id))
                store.setMuted(id, false)
                assertEquals(GroupReceiveResult(true, true), store.receiveTextResult(id, frame("audible"), pin))
                store.setMuted(id, true)
                store.offer(sign(2), pin)
                assertTrue(store.isMuted(id))
                assertEquals(2, store.history(id).size)
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun schemaV3UpgradeDoesNotReencryptExistingRosterOrText() {
        val name = "group-mute-upgrade-${UUID.randomUUID()}"
        try {
            GroupStore(context, pin, { it == first || it == second }, name).use { store ->
                store.createOwned(sign(1))
                store.queueText(id, "encrypted history")
                store.writableDatabase.execSQL("DROP TABLE group_mute")
                store.writableDatabase.execSQL("DROP TABLE group_roster_outbox")
                store.writableDatabase.version = 3
            }
            GroupStore(context, pin, { it == first || it == second }, name).use { store ->
                assertFalse(store.isMuted(id))
                assertEquals("encrypted history", store.history(id).single().body)
                assertEquals(1L, store.get(id)!!.verified.roster.revision)
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun allRecipientsMustBePairedAndSchemaV1UpgradeKeepsRoster() {
        val name = "group-upgrade-${UUID.randomUUID()}"
        try {
            GroupStore(context, pin, { it == first }, name).use { store ->
                store.createOwned(sign(1))
                assertTrue(runCatching { store.queueText(id, "cannot reach every member") }.isFailure)
                store.writableDatabase.execSQL("UPDATE groups SET envelope=?",arrayOf(store.ownedInvitation(id)))
                store.writableDatabase.execSQL("DROP TABLE group_delivery")
                store.writableDatabase.execSQL("DROP TABLE group_text")
                store.writableDatabase.execSQL("DROP TABLE group_mute")
                store.writableDatabase.execSQL("DROP TABLE group_roster_outbox")
                store.writableDatabase.version = 1
            }
            GroupStore(context, pin, { it == first || it == second }, name).use { store ->
                assertEquals(GroupLocalState.ACTIVE, store.get(id)!!.state)
                val message = store.queueText(id, "new")
                assertEquals(0 to 2, store.deliveryCounts(id, message))
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun outgoingGroupRetentionStartsOnlyAfterEveryRecipientAckAndSurvivesReopen() {
        val name="group-expiry-outgoing-"+UUID.randomUUID()
        var message=""
        var deadline=0L
        try {
            GroupStore(context,pin,{it==first || it==second},name).use{store->
                store.createOwned(sign(1))
                store.setExpiryDays(id,1)
                message=store.queueText(id,"deliver to everyone")
                assertEquals(GroupTextExpiryStatus(1,0),store.textExpiry(id,pin,message))
                assertTrue(store.history(id).single().expiryPending)
                assertEquals(0,store.expireDue(Long.MAX_VALUE))
                val a=store.pendingText(id,first).single()
                val b=store.pendingText(id,second).single()
                store.acknowledgeText(id,message,1,digest(a.frame),first)
                assertEquals(0L,store.textExpiry(id,pin,message)!!.expiresAt)
                assertEquals(0,store.expireDue(Long.MAX_VALUE))
                store.acknowledgeText(id,message,1,digest(b.frame),second)
                deadline=store.textExpiry(id,pin,message)!!.expiresAt
                assertTrue(deadline>0)
                assertFalse(store.history(id).single().expiryPending)
                assertEquals(1,store.expiryDays(id))
            }
            GroupStore(context,pin,{it==first || it==second},name).use{store->
                assertEquals(1,store.expiryDays(id))
                assertEquals(deadline,store.textExpiry(id,pin,message)!!.expiresAt)
                assertEquals(0,store.expireDue(deadline-1))
                assertEquals(1,store.expireDue(deadline))
                assertTrue(store.history(id).isEmpty())
                assertNull(store.textExpiry(id,pin,message))
                assertEquals(0 to 0,store.deliveryCounts(id,message))
            }
        }finally{context.deleteDatabase(name)}
    }

    @Test fun incomingGroupExpiryIsLocalAndTombstonePreventsReplayOrIdReuse() {
        val name="group-expiry-incoming-"+UUID.randomUUID()
        try {
            val envelope=sign(1)
            val verified=GroupRosterCodec.verify(envelope,pin)
            val messageId=UUID.randomUUID().toString()
            val packet=GroupTextPacket(id,1,pin,first,messageId,"expire locally")
            val frame=GroupPacketCodec.encode(packet,verified,pin)
            var deadline=0L
            GroupStore(context,first,{it==pin || it==second},name).use{store->
                store.offer(envelope,pin)
                store.accept(store.get(id)!!.verified)
                store.setExpiryDays(id,1)
                assertTrue(store.receiveText(id,frame,pin))
                val expiry=store.textExpiry(id,pin,messageId)!!
                assertEquals(1,expiry.days)
                assertTrue(expiry.expiresAt>0)
                deadline=expiry.expiresAt
                assertEquals(1,store.history(id).single().expiryDays)
                assertFalse(store.history(id).single().expiryPending)
                assertEquals(1,store.expireDue(deadline))
                assertTrue(store.history(id).isEmpty())
                val witness=store.readableDatabase.rawQuery(
                    "SELECT digest FROM group_text_deleted WHERE group_id=? AND sender=? AND message_id=?",
                    arrayOf(id,pin,messageId)).use{assertTrue(it.moveToFirst());it.getBlob(0)}
                assertTrue(witness.size>32)
                assertFalse(MessageDigest.isEqual(witness,MessageDigest.getInstance("SHA-256")
                    .digest(packet.text.toByteArray(Charsets.UTF_8))))
            }
            GroupStore(context,first,{it==pin || it==second},name).use{store->
                assertFalse(store.receiveText(id,frame,pin))
                val reused=GroupPacketCodec.encode(packet.copy(text="different content"),verified,pin)
                assertTrue(runCatching{store.receiveText(id,reused,pin)}.isFailure)
                assertTrue(store.history(id).isEmpty())
            }
        }finally{context.deleteDatabase(name)}
    }

    @Test fun disablingGroupRetentionOnlyAffectsFutureMessages() {
        val name="group-expiry-disable-"+UUID.randomUUID()
        try {
            val envelope=sign(1)
            val verified=GroupRosterCodec.verify(envelope,pin)
            fun frame(text:String)=GroupPacketCodec.encode(
                GroupTextPacket(id,1,pin,first,UUID.randomUUID().toString(),text),verified,pin)
            GroupStore(context,first,{it==pin || it==second},name).use{store->
                store.offer(envelope,pin);store.accept(store.get(id)!!.verified)
                assertTrue(runCatching{store.setExpiryDays(id,2)}.isFailure)
                store.setExpiryDays(id,7)
                val retained=frame("captured before off")
                val retainedId=GroupPacketCodec.decode(retained,verified,pin,first).messageId
                store.receiveText(id,retained,pin)
                store.setExpiryDays(id,0)
                val permanent=frame("sent after off")
                val permanentId=GroupPacketCodec.decode(permanent,verified,pin,first).messageId
                store.receiveText(id,permanent,pin)
                assertEquals(0,store.expiryDays(id))
                assertNotNull(store.textExpiry(id,pin,retainedId))
                assertNull(store.textExpiry(id,pin,permanentId))
                val deadline=store.textExpiry(id,pin,retainedId)!!.expiresAt
                assertEquals(1,store.expireDue(deadline))
                assertEquals(listOf("sent after off"),store.history(id).map{it.body})
            }
        }finally{context.deleteDatabase(name)}
    }

    @Test fun fullReplayWitnessStoreFailsSafeAndRetainsDueMessages() {
        val name="group-expiry-cap-"+UUID.randomUUID()
        try {
            val envelope=sign(1)
            val verified=GroupRosterCodec.verify(envelope,pin)
            val packet=GroupTextPacket(id,1,pin,first,UUID.randomUUID().toString(),"keep until witness capacity exists")
            val frame=GroupPacketCodec.encode(packet,verified,pin)
            GroupStore(context,first,{it==pin || it==second},name).use{store->
                store.offer(envelope,pin);store.accept(store.get(id)!!.verified)
                store.setExpiryDays(id,1);store.receiveText(id,frame,pin)
                val deadline=store.textExpiry(id,pin,packet.messageId)!!.expiresAt
                val db=store.writableDatabase
                db.beginTransaction()
                try{
                    for(index in 0 until GroupRetentionPolicy.MAX_EXPIRED_ROWS){
                        db.execSQL("INSERT INTO group_text_deleted(group_id,sender,message_id,revision,digest,deleted) VALUES(?,?,?,?,?,?)",
                            arrayOf(UUID.randomUUID().toString(),first,UUID.randomUUID().toString(),1,ByteArray(32),1))
                    }
                    db.setTransactionSuccessful()
                }finally{db.endTransaction()}
                assertEquals(0,store.expireDue(deadline))
                assertEquals("keep until witness capacity exists",store.history(id).single().body)
            }
        }finally{context.deleteDatabase(name)}
    }


    @Test fun schemaV9UpgradePreservesEncryptedHistoryAndAddsDisabledRetention() {
        val name="group-retention-v9-"+UUID.randomUUID()
        try {
            GroupStore(context,pin,{it==first || it==second},name).use{store->
                store.createOwned(sign(1))
                store.queueText(id,"existing encrypted history")
                val db=store.writableDatabase
                db.execSQL("DROP TRIGGER IF EXISTS group_text_expiry_cleanup")
                db.execSQL("DROP TABLE group_expiry_mode")
                db.execSQL("DROP TABLE group_text_expiry")
                db.execSQL("DROP TABLE group_text_deleted")
                db.version=9
            }
            GroupStore(context,pin,{it==first || it==second},name).use{store->
                assertEquals(0,store.expiryDays(id))
                assertEquals("existing encrypted history",store.history(id).single().body)
                store.setExpiryDays(id,7)
                val next=store.queueText(id,"new after migration")
                assertEquals(GroupTextExpiryStatus(7,0),store.textExpiry(id,pin,next))
                assertEquals(2,store.history(id).size) // Existing and newly queued rows remain visible.
            }
        }finally{context.deleteDatabase(name)}
    }


    @Test fun groupExpiryWorkerDeletesAtMostTwentyFiveRowsPerPass() {
        val name="group-expiry-batch-"+UUID.randomUUID()
        try {
            val envelope=sign(1)
            val verified=GroupRosterCodec.verify(envelope,pin)
            GroupStore(context,first,{it==pin || it==second},name).use{store->
                store.offer(envelope,pin);store.accept(store.get(id)!!.verified);store.setExpiryDays(id,1)
                repeat(26){index->
                    val packet=GroupTextPacket(id,1,pin,first,UUID.randomUUID().toString(),"batch-$index")
                    store.receiveText(id,GroupPacketCodec.encode(packet,verified,pin),pin)
                }
                assertEquals(25,store.expireDue(Long.MAX_VALUE))
                assertEquals(1,store.history(id).size)
                assertEquals(1,store.expireDue(Long.MAX_VALUE))
                assertTrue(store.history(id).isEmpty())
                assertEquals(26,store.readableDatabase.rawQuery(
                    "SELECT count(*) FROM group_text_deleted WHERE group_id=?",arrayOf(id)).use{assertTrue(it.moveToFirst());it.getInt(0)})
            }
        }finally{context.deleteDatabase(name)}
    }


    @Test fun expiryWitnessInsertFailureRollsBackMessageAndExpiryMetadata() {
        val name = "group-expiry-rollback-" + UUID.randomUUID()
        try {
            val envelope = sign(1)
            val verified = GroupRosterCodec.verify(envelope, pin)
            val messageId = UUID.randomUUID().toString()
            val packet = GroupTextPacket(id, 1, pin, first, messageId, "retain on rollback")
            GroupStore(context, first, { it == pin || it == second }, name).use { store ->
                store.offer(envelope, pin)
                store.accept(store.get(id)!!.verified)
                store.setExpiryDays(id, 1)
                assertTrue(store.receiveText(id, GroupPacketCodec.encode(packet, verified, pin), pin))
                val deadline = store.textExpiry(id, pin, messageId)!!.expiresAt
                store.writableDatabase.execSQL("""CREATE TRIGGER reject_expiry_witness
                    BEFORE INSERT ON group_text_deleted
                    BEGIN SELECT RAISE(ABORT, 'injected witness failure'); END""")

                assertTrue(runCatching { store.expireDue(deadline) }.isFailure)
                assertEquals("retain on rollback", store.history(id).single().body)
                assertEquals(deadline, store.textExpiry(id, pin, messageId)!!.expiresAt)
                assertEquals(0, store.readableDatabase.rawQuery(
                    "SELECT count(*) FROM group_text_deleted WHERE group_id=? AND message_id=?",
                    arrayOf(id, messageId)).use { assertTrue(it.moveToFirst()); it.getInt(0) })

                store.writableDatabase.execSQL("DROP TRIGGER reject_expiry_witness")
                assertEquals(1, store.expireDue(deadline))
                assertTrue(store.history(id).isEmpty())
                assertNull(store.textExpiry(id, pin, messageId))
                assertEquals(1, store.readableDatabase.rawQuery(
                    "SELECT count(*) FROM group_text_deleted WHERE group_id=? AND message_id=?",
                    arrayOf(id, messageId)).use { assertTrue(it.moveToFirst()); it.getInt(0) })
            }
        } finally {
            context.deleteDatabase(name)
        }
    }


    @Test fun expiryStopsWithoutDeletingWhenReplayWitnessCapacityIsFull() {
        val name = "group-expiry-witness-cap-" + UUID.randomUUID()
        try {
            val envelope = sign(1)
            val verified = GroupRosterCodec.verify(envelope, pin)
            val messageId = UUID.randomUUID().toString()
            val packet = GroupTextPacket(id, 1, pin, first, messageId, "must remain while witness store is full")
            GroupStore(context, first, { it == pin || it == second }, name).use { store ->
                store.offer(envelope, pin)
                store.accept(store.get(id)!!.verified)
                store.setExpiryDays(id, 1)
                assertTrue(store.receiveText(id, GroupPacketCodec.encode(packet, verified, pin), pin))
                val deadline = store.textExpiry(id, pin, messageId)!!.expiresAt

                val db = store.writableDatabase
                db.beginTransaction()
                try {
                    repeat(GroupRetentionPolicy.MAX_EXPIRED_ROWS) { index ->
                        db.execSQL(
                            """INSERT INTO group_text_deleted(group_id,sender,message_id,revision,digest,deleted)
                               VALUES(?,?,?,?,?,?)""",
                            arrayOf(UUID.randomUUID().toString(), first, UUID.randomUUID().toString(),
                                1, byteArrayOf(1), index.toLong())
                        )
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }

                assertEquals(0, store.expireDue(deadline))
                assertEquals("must remain while witness store is full", store.history(id).single().body)
                assertEquals(deadline, store.textExpiry(id, pin, messageId)!!.expiresAt)
                assertEquals(GroupRetentionPolicy.MAX_EXPIRED_ROWS, db.rawQuery(
                    "SELECT count(*) FROM group_text_deleted", null
                ).use { assertTrue(it.moveToFirst()); it.getInt(0) })
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

}
