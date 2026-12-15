package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class GroupStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val owner = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()
    private val pin = GroupRosterCodec.pin(owner.public.encoded)
    private val local = "a".repeat(64)
    private val other = "b".repeat(64)
    private val id = UUID.randomUUID().toString()

    private fun roster(revision: Long, members: List<String> = listOf(pin, local, other), title: String = "Group") =
        GroupRoster(id, revision, title, pin, owner.public.encoded, members.sorted())

    private fun sign(roster: GroupRoster) = GroupRosterCodec.sign(roster) {
        val signature = Signature.getInstance("SHA256withECDSA")
        signature.initSign(owner.private)
        signature.update(it)
        signature.sign()
    }

    @Test fun explicitAcceptanceAndDurableRemovalPreventTraffic() {
        val name = "groups-${UUID.randomUUID()}"
        try {
            val first = sign(roster(1))
            GroupStore(context, local, { it == pin || it == other }, name).use { store ->
                assertEquals(RosterResult.STORED, store.offer(first, pin))
                assertFalse(store.permitsTraffic(id, other, 1))
                val reviewed = store.get(id)!!.verified
                store.accept(reviewed)
                assertTrue(store.permitsTraffic(id, other, 1))
                assertEquals(RosterResult.STORED, store.offer(sign(roster(2, listOf(pin, other))), pin))
                assertFalse(store.permitsTraffic(id, other, 2))
            }
            GroupStore(context, local, { it == pin || it == other }, name).use { store ->
                assertEquals(GroupLocalState.REMOVED, store.get(id)!!.state)
                assertEquals(RosterResult.STALE, store.offer(first, pin))
                assertFalse(store.permitsTraffic(id, pin, 1))
                assertEquals(RosterResult.STORED, store.offer(sign(roster(3)), pin))
                assertEquals(GroupLocalState.PENDING, store.get(id)!!.state)
                assertFalse(store.permitsTraffic(id, other, 3))
                store.accept(store.get(id)!!.verified)
                assertTrue(store.permitsTraffic(id, other, 3))
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun gapsEquivocationAndUnpairedOwnerFailClosed() {
        val name = "groups-gap-${UUID.randomUUID()}"
        try {
            var paired = true
            GroupStore(context, local, { paired && it == pin }, name).use { store ->
                val first = sign(roster(1))
                assertTrue(runCatching { store.offer(first, other) }.isFailure)
                store.offer(first, pin)
                val review = store.get(id)!!.verified
                store.accept(review)
                assertFalse(store.permitsTraffic(id, other, 1))
                assertTrue(store.permitsTraffic(id, pin, 1))
                assertEquals(RosterResult.GAP, store.offer(sign(roster(3)), pin))
                assertFalse(store.permitsTraffic(id, pin, 1))
                store.offer(sign(roster(2)), pin)
                assertFalse(store.permitsTraffic(id, pin, 2))
                store.offer(sign(roster(3)), pin)
                assertTrue(store.permitsTraffic(id, pin, 3))
                paired = false
                assertFalse(store.permitsTraffic(id, pin, 3))
                assertTrue(runCatching { store.offer(sign(roster(4)), pin) }.isFailure)
                paired = true
                assertEquals(RosterResult.CONFLICT, store.offer(sign(roster(3, title = "Changed")), pin))
                assertFalse(store.permitsTraffic(id, pin, 3))
                assertEquals(RosterResult.CONFLICT, store.offer(sign(roster(4)), pin))
            }
            GroupStore(context, local, { it == pin }, name).use { store ->
                assertTrue(store.get(id)!!.conflicted)
                assertFalse(store.permitsTraffic(id, pin, 3))
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun signedGapRecoveryPersistsAndRequiresNewAcceptance() {
        val name="groups-recovery-${UUID.randomUUID()}"
        try {
            GroupStore(context,local,{it==pin || it==other},name).use{store->
                store.offer(sign(roster(1)),pin);store.accept(store.get(id)!!.verified)
                store.queueText(id,"old pending")
                assertEquals(RosterResult.GAP,store.offer(sign(roster(4)),pin))
                assertFalse(store.permitsTraffic(id,pin,1))
                assertEquals(4L,store.recoveryCandidate(id)!!.verified.roster.revision)
            }
            GroupStore(context,local,{it==pin || it==other},name).use{store->
                val old=store.recoveryCandidate(id)!!
                assertEquals(RosterResult.GAP,store.offer(sign(roster(6)),pin))
                assertTrue(runCatching{store.recoverGap(old)}.isFailure)
                val reviewed=store.recoveryCandidate(id)!!
                assertEquals(GroupLocalState.PENDING,store.recoverGap(reviewed))
                assertFalse(store.permitsTraffic(id,pin,6))
                assertNull(store.recoveryCandidate(id))
                store.accept(store.get(id)!!.verified)
                assertTrue(store.permitsTraffic(id,pin,6))
                assertTrue(store.pendingText(id,pin).isEmpty())
                assertEquals("old pending",store.history(id).single().body)
                assertEquals(RosterResult.UNCHANGED,store.offer(sign(roster(6)),pin))
            }
        }finally{context.deleteDatabase(name)}
    }

    @Test fun recoveryCannotBypassConflictOrUnpairedOwnerAndCanRecordRemoval() {
        val name="groups-recovery-removal-${UUID.randomUUID()}"
        var paired=true
        try{
            GroupStore(context,local,{paired && it==pin},name).use{store->
                store.offer(sign(roster(1)),pin);store.accept(store.get(id)!!.verified)
                val removed=sign(roster(3,listOf(pin,other)))
                assertEquals(RosterResult.GAP,store.offer(removed,pin))
                val review=store.recoveryCandidate(id)!!
                paired=false
                assertNull(store.recoveryCandidate(id))
                assertTrue(runCatching{store.recoverGap(review)}.isFailure)
                paired=true
                assertEquals(GroupLocalState.REMOVED,store.recoverGap(review))
                assertFalse(store.permitsTraffic(id,pin,3))
                assertEquals(RosterResult.GAP,store.offer(sign(roster(5)),pin))
                val rejoin=store.recoveryCandidate(id)!!
                assertEquals(RosterResult.CONFLICT,store.offer(sign(roster(5,title="Different")),pin))
                assertNull(store.recoveryCandidate(id))
                assertTrue(runCatching{store.recoverGap(rejoin)}.isFailure)
                assertFalse(store.permitsTraffic(id,pin,5))
            }
        }finally{context.deleteDatabase(name)}
    }

    @Test fun staleReviewCannotAcceptChangedOfferAndDeclinePersists() {
        val name = "groups-review-${UUID.randomUUID()}"
        try {
            GroupStore(context, local, { it == pin }, name).use { store ->
                store.offer(sign(roster(1)), pin)
                val review = store.get(id)!!.verified
                store.offer(sign(roster(2)), pin)
                assertTrue(runCatching { store.accept(review) }.isFailure)
                store.decline(store.get(id)!!.verified)
                assertEquals(RosterResult.UNCHANGED, store.offer(sign(roster(2)), pin))
                assertEquals(GroupLocalState.DECLINED, store.get(id)!!.state)
                assertFalse(store.permitsTraffic(id, pin, 2))
            }
        } finally { context.deleteDatabase(name) }
    }
    @Test fun witnessedFutureRosterCannotBeReplacedAfterRestart() {
        val name = "groups-witness-${UUID.randomUUID()}"
        try {
            GroupStore(context, local, { it == pin }, name).use { store ->
                store.offer(sign(roster(1)), pin)
                store.accept(store.get(id)!!.verified)
                assertEquals(RosterResult.GAP, store.offer(sign(roster(3, title = "Original")), pin))
            }
            GroupStore(context, local, { it == pin }, name).use { store ->
                assertEquals(RosterResult.STORED, store.offer(sign(roster(2)), pin))
                assertFalse(store.permitsTraffic(id, pin, 2))
                assertEquals(RosterResult.CONFLICT, store.offer(sign(roster(3, title = "Different")), pin))
                assertTrue(store.get(id)!!.conflicted)
                assertFalse(store.permitsTraffic(id, pin, 3))
            }
        } finally { context.deleteDatabase(name) }
    }

}
