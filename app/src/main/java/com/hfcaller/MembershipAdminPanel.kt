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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** All actions are explicit and server-authorized. No raw number directory or private content. */
@Composable
internal fun MembershipAdminPanel(api: PhoneServiceClient, token: String, share: (String) -> Unit) {
    key(api, token) {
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
                    status = "تعذّر إكمال الطلب. تحقّق من الاتصال والصلاحيات."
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
        }) { Text("إدارة العضوية") }

        if (open) AlertDialog(
            onDismissRequest = {
                if (!busy) { open = false; invitation = null; confirmation = null; page = null }
            },
            title = { Text("إدارة العضوية") },
            text = {
                val current = actor
                LazyColumn(Modifier.heightIn(max = 440.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        if (busy) Text("جارٍ تنفيذ الطلب…")
                        if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.error)
                        Text(when (current?.role) {
                            "admin" -> "الصلاحية: مدير"
                            "moderator" -> "الصلاحية: مشرف"
                            "member" -> "الصلاحية: عضو"
                            else -> "لم تُتحقق الصلاحية بعد."
                        })
                    }
                    if (current?.role in listOf("admin", "moderator")) {
                        item {
                            TextButton(enabled = !busy, onClick = {
                                runRequest { invitation = api.issueMembershipInvitation(token) }
                            }) { Text("إنشاء دعوة صالحة لمدة ساعة") }
                            invitation?.let { code ->
                                Text("الدعوة سرية، للاستخدام مرة واحدة فقط.")
                                TextButton(enabled = !busy, onClick = {
                                    share(code)
                                    invitation = null
                                }) { Text("مشاركة الدعوة") }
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
                                    }) { Text((if (state == filter) "✓ " else "") + memberState(filter)) }
                                }
                            }
                        }
                        items(page?.members.orEmpty(), key = { it.id }) { member ->
                            Column(Modifier.fillMaxWidth()) {
                                Text(member.name, style = MaterialTheme.typography.titleMedium)
                                Text(memberState(member.state) + " · " + member.role)
                                AdminPolicy.availableActions(current, member).forEach { action ->
                                    TextButton(enabled = !busy, onClick = { confirmation = member to action }) {
                                        Text(actionLabel(action))
                                    }
                                }
                            }
                        }
                        item {
                            if (page?.members?.isEmpty() == true) Text("لا توجد نتائج.")
                            Row {
                                TextButton(enabled = !busy, onClick = {
                                    after = ""; page = null
                                    runRequest { page = api.adminMembers(token, state, "") }
                                }) { Text("تحديث / الأولى") }
                                TextButton(enabled = !busy && page?.nextAfter != null, onClick = {
                                    val next = page?.nextAfter ?: return@TextButton
                                    runRequest { page = api.adminMembers(token, state, next); after = next }
                                }) { Text("التالي") }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    open = false; invitation = null; confirmation = null; page = null
                }) { Text("إغلاق") }
            }
        )
        confirmation?.let { (member, action) ->
            AlertDialog(
                onDismissRequest = { if (!busy) confirmation = null },
                title = { Text("تأكيد الإجراء") },
                text = { Text(actionLabel(action) + " — " + member.name + "؟") },
                confirmButton = {
                    TextButton(enabled = !busy, onClick = {
                        confirmation = null
                        runRequest {
                            api.changeMembership(token, member.id, action)
                            page = api.adminMembers(token, state, after)
                        }
                    }) { Text("تأكيد") }
                },
                dismissButton = { TextButton(onClick = { confirmation = null }) { Text("إلغاء") } }
            )
        }
    }
}

private fun memberState(state: String) = when (state) {
    "pending" -> "قيد الموافقة"
    "active" -> "نشط"
    "suspended" -> "موقوف"
    "revoked" -> "ملغى"
    else -> state
}

private fun actionLabel(action: String) = when (action) {
    "approve" -> "قبول العضوية"
    "suspend" -> "تعليق العضوية"
    "reinstate" -> "إعادة التفعيل"
    "revoke" -> "إلغاء العضوية نهائيًا"
    "promoteModerator" -> "ترقية إلى مشرف"
    "demoteMember" -> "إعادة إلى عضو"
    else -> action
}
