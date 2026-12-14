package com.hfcaller

internal data class AdminIdentity(val id: String, val role: String)
internal data class AdminMember(val id: String, val name: String, val state: String, val role: String)
internal data class AdminMemberPage(val members: List<AdminMember>, val nextAfter: String?)

internal object AdminPolicy {
    val states = listOf("pending", "active", "suspended", "revoked")
    val roles = setOf("admin", "moderator", "member")
    val actions = setOf("approve", "suspend", "reinstate", "revoke", "promoteModerator", "demoteMember")
    fun validId(id: String) = id.matches(Regex("[0-9a-f]{32}"))
    fun identity(id: String, role: String): AdminIdentity {
        require(validId(id) && role in roles)
        return AdminIdentity(id, role)
    }
    fun member(id: String, name: String, state: String, role: String, expectedState: String): AdminMember {
        require(validId(id) && state in states && state == expectedState && role in roles)
        require(name.isNotBlank() && name.length <= 100 && name.none { Character.isISOControl(it) })
        return AdminMember(id, name, state, role)
    }
    fun availableActions(actor: AdminIdentity, member: AdminMember): List<String> {
        if (actor.role != "admin" || actor.id == member.id || member.role == "admin") return emptyList()
        return when (member.state) {
            "pending" -> listOf("approve", "revoke")
            "active" -> listOf("suspend", "revoke",
                if (member.role == "moderator") "demoteMember" else "promoteModerator")
            "suspended" -> listOf("reinstate", "revoke")
            else -> emptyList()
        }
    }
}
