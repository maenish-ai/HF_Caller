package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class GroupRosterIdentityTest {
    @Test fun existingKeystoreIdentitySignsOnlyOwnedRoster() {
        val alias = "group-proof-" + UUID.randomUUID()
        val otherAlias = "group-other-" + UUID.randomUUID()
        try {
            val owner = PeerIdentity(alias)
            val other = PeerIdentity(otherAlias)
            val roster = GroupRoster(UUID.randomUUID().toString(), 1, "Private group", owner.pin,
                owner.registrationPublicKey(), listOf(owner.pin, other.pin).sorted())
            val signed = owner.signGroupRoster(roster)
            assertEquals(roster.memberPins, GroupRosterCodec.verify(signed, owner.pin).roster.memberPins)
            assertTrue(runCatching { other.signGroupRoster(roster) }.isFailure)
            assertEquals(owner.pin, PeerIdentity(alias).pin)
        } finally {
            KeyStore.getInstance("AndroidKeyStore").apply {
                load(null)
                deleteEntry(alias)
                deleteEntry(otherAlias)
            }
        }
    }
}
