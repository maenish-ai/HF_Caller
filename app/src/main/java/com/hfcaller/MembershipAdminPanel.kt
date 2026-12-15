package com.hfcaller

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** All actions are explicit and server-authorized. No raw number directory or private content. */
@Composable
internal fun MembershipAdminPanel(api: PhoneServiceClient, token: String, share: (String) -> Unit) {
    key(api, token) {
        val context=LocalContext.current
        val scope = rememberCoroutineScope()
        var open by remember { mutableStateOf(false) }
        var actor by remember { mutableStateOf<AdminIdentity?>(null) }
        var busy by remember { mutableStateOf(false) }
        var status by remember { mutableStateOf("") }
        var state by remember { mutableStateOf("pending") }
        var after by remember { mutableStateOf("") }
        var page by remember { mutableStateOf<AdminMemberPage?>(null) }
        var invitation by remember { mutableStateOf<String?>(null) }
        var confirmation by remember { mutableStateOf<Pair<AdminMember, String>?>(null) }

        fun runRequest(operation: suspend () -> Unit) {
            if (busy) return
            busy = true
            status = ""
            scope.launch {
                try {
                    operation()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    status = context.getString(R.string.admin_error)
                    page = null
                    invitation = null
                } finally { busy = false }
            }
        }
        TextButton(enabled = !busy, onClick = {
            open = true
            actor = null
            page = null
            invitation = null
            confirmation = null
            runRequest {
                actor = api.membershipRole(token)
                if (actor?.role == "admin") {
                    after = ""
                    page = api.adminMembers(token, state, "")
                }
            }
        }) { Text(context.getString(R.string.admin_title)) }

        if (open) AlertDialog(
            onDismissRequest = {
                if (!busy) { open = false; invitation = null; confirmation = null; page = null }
            },
            title = { Text(context.getString(R.string.admin_title)) },
            text = {
                val current = actor
                LazyColumn(Modifier.heightIn(max = 440.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        if (busy) Text(context.getString(R.string.admin_busy))
                        if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.error)
                        Text(when (current?.role) {
                            "admin" -> context.getString(R.string.admin_role_admin)
                            "moderator" -> context.getString(R.string.admin_role_moderator)
                            "member" -> context.getString(R.string.admin_role_member)
                            else -> context.getString(R.string.admin_role_unknown)
                        })
                    }
                    if (current?.role in listOf("admin", "moderator")) {
                        item {
                            TextButton(enabled = !busy, onClick = {
                                runRequest { invitation = api.issueMembershipInvitation(token) }
                            }) { Text(context.getString(R.string.admin_invite)) }
                            invitation?.let { code ->
                                Text(context.getString(R.string.admin_invite_note))
                                TextButton(enabled = !busy, onClick = {
                                    share(code)
                                    invitation = null
                                }) { Text(context.getString(R.string.admin_share_invite)) }
                            }
                        }
                    }
                    if (current?.role == "admin") {
                        item {
                            Column {
                                AdminPolicy.states.forEach { filter ->
                                    TextButton(enabled = !busy, onClick = {
                                        state = filter; after = ""; page = null
                                        runRequest { page = api.adminMembers(token, state, "") }
                                    }) { Text((if (state == filter) "✓ " else "") + memberState(context,filter)) }
                                }
                            }
                        }
                        items(page?.members.orEmpty(), key = { it.id }) { member ->
                            Column(Modifier.fillMaxWidth()) {
                                Text(member.name, style = MaterialTheme.typography.titleMedium)
                                Text(memberState(context,member.state) + " · " + member.role)
                                AdminPolicy.availableActions(current, member).forEach { action ->
                                    TextButton(enabled = !busy, onClick = { confirmation = member to action }) {
                                        Text(actionLabel(context,action))
                                    }
                                }
                            }
                        }
                        item {
                            if (page?.members?.isEmpty() == true) Text(context.getString(R.string.admin_empty))
                            Row {
                                TextButton(enabled = !busy, onClick = {
                                    after = ""; page = null
                                    runRequest { page = api.adminMembers(token, state, "") }
                                }) { Text(context.getString(R.string.admin_first)) }
                                TextButton(enabled = !busy && page?.nextAfter != null, onClick = {
                                    val next = page?.nextAfter ?: return@TextButton
                                    runRequest { page = api.adminMembers(token, state, next); after = next }
                                }) { Text(context.getString(R.string.ui_next)) }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    open = false; invitation = null; confirmation = null; page = null
                }) { Text(context.getString(R.string.ui_close)) }
            }
        )
        confirmation?.let { (member, action) ->
            AlertDialog(
                onDismissRequest = { if (!busy) confirmation = null },
                title = { Text(context.getString(R.string.admin_confirm)) },
                text = { Text(actionLabel(context,action) + " — " + member.name + "؟") },
                confirmButton = {
                    TextButton(enabled = !busy, onClick = {
                        confirmation = null
                        runRequest {
                            api.changeMembership(token, member.id, action)
                            page = api.adminMembers(token, state, after)
                        }
                    }) { Text(context.getString(R.string.ui_confirm)) }
                },
                dismissButton = { TextButton(onClick = { confirmation = null }) { Text(context.getString(R.string.ui_cancel)) } }
            )
        }
    }
}

private fun memberState(context:android.content.Context,state: String) = when (state) {
    "pending" -> context.getString(R.string.admin_pending)
    "active" -> context.getString(R.string.admin_active)
    "suspended" -> context.getString(R.string.admin_suspended)
    "revoked" -> context.getString(R.string.admin_revoked)
    else -> state
}

private fun actionLabel(context:android.content.Context,action: String) = when (action) {
    "approve" -> context.getString(R.string.admin_approve)
    "suspend" -> context.getString(R.string.admin_suspend)
    "reinstate" -> context.getString(R.string.admin_reinstate)
    "revoke" -> context.getString(R.string.admin_revoke)
    "promoteModerator" -> context.getString(R.string.admin_promote)
    "demoteMember" -> context.getString(R.string.admin_demote)
    else -> action
}
