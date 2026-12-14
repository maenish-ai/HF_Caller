package com.hfcaller

import org.junit.Assert.*
import org.junit.Test

class AdminPolicyTest {
    @Test fun controlsAreScopedToRoleAndMemberState() {
        val admin = AdminPolicy.identity("a".repeat(32), "admin")
        val member = AdminPolicy.member("b".repeat(32), "Member", "pending", "member", "pending")
        assertEquals(listOf("approve", "revoke"), AdminPolicy.availableActions(admin, member))
        assertTrue(AdminPolicy.availableActions(admin.copy(role = "moderator"), member).isEmpty())
        assertTrue(AdminPolicy.availableActions(admin, member.copy(id = admin.id)).isEmpty())
        assertTrue(AdminPolicy.availableActions(admin, member.copy(role = "admin")).isEmpty())
        assertEquals(listOf("reinstate", "revoke"), AdminPolicy.availableActions(admin, member.copy(state = "suspended")))
        assertTrue(AdminPolicy.availableActions(admin, member.copy(state = "revoked")).isEmpty())
        assertTrue("demoteMember" in AdminPolicy.availableActions(admin, member.copy(state = "active", role = "moderator")))
    }
    @Test fun rejectsInvalidIdentityAndUnexpectedRows() {
        assertTrue(runCatching { AdminPolicy.identity("invalid", "admin") }.isFailure)
        assertTrue(runCatching { AdminPolicy.identity("a".repeat(32), "owner") }.isFailure)
        assertTrue(runCatching {
            AdminPolicy.member("b".repeat(32), "Name", "active", "member", "pending")
        }.isFailure)
    }
}
