package com.hfcaller

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun AccountSessionPanel(
    api: PhoneServiceClient,
    token: String,
    onLeasesCleared: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clearLeases by rememberUpdatedState(onLeasesCleared)
    var expanded by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf<AccountSessionPage?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<AccountSession?>(null) }

    fun load(after: String = "") {
        if (busy) return
        busy = true
        page = null
        status = ""
        scope.launch {
            try {
                page = api.ownSessions(token, after)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = context.getString(R.string.session_inventory_load_error)
            } finally {
                busy = false
            }
        }
    }

    Column {
        TextButton(enabled = !busy, onClick = {
            expanded = !expanded
            if (expanded) load() else {
                page = null
                selected = null
                status = ""
            }
        }) { Text(stringResource(R.string.session_inventory_title)) }
        if (expanded) {
            Text(stringResource(R.string.session_inventory_note),
                style = MaterialTheme.typography.bodySmall)
            TextButton(enabled = !busy, onClick = { load() }) {
                Text(stringResource(R.string.profile_refresh))
            }
            if (busy) CircularProgressIndicator()
            val visible = page
            if (visible != null) {
                if (visible.sessions.isEmpty()) Text(stringResource(R.string.session_inventory_empty))
                visible.sessions.forEach { row ->
                    Text(stringResource(if (row.current) R.string.session_inventory_current
                        else R.string.session_inventory_other), style = MaterialTheme.typography.titleSmall)
                    Text(row.id, style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(R.string.session_inventory_expiry,
                        (row.refreshExpiresInSeconds + 59L) / 60L))
                    if (AccountSessionInventoryPolicy.canRevoke(row)) {
                        TextButton(enabled = !busy, onClick = { selected = row }) {
                            Text(stringResource(R.string.profile_revoke))
                        }
                    }
                }
                visible.nextAfter?.let { cursor ->
                    TextButton(enabled = !busy, onClick = { load(cursor) }) {
                        Text(stringResource(R.string.session_inventory_next))
                    }
                }
            }
            if (status.isNotEmpty()) Text(status)
        }
    }
    val reviewed = selected
    if (reviewed != null) AlertDialog(
        onDismissRequest = { selected = null },
        title = { Text(stringResource(R.string.session_inventory_revoke_title)) },
        text = { Column {
            Text(reviewed.id)
            Text(stringResource(R.string.session_inventory_revoke_note))
        } },
        confirmButton = {
            TextButton(enabled = !busy && AccountSessionInventoryPolicy.canRevoke(reviewed), onClick = {
                selected = null
                busy = true
                status = ""
                page = null
                scope.launch {
                    try {
                        api.revokeSession(token, reviewed)
                        clearLeases()
                        status = context.getString(R.string.session_inventory_revoked)
                        try { page = api.ownSessions(token) }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) {
                            status += " " + context.getString(R.string.session_inventory_load_error)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        status = context.getString(R.string.session_inventory_revoke_error)
                    } finally {
                        busy = false
                    }
                }
            }) { Text(stringResource(R.string.profile_revoke)) }
        },
        dismissButton = {
            TextButton(onClick = { selected = null }) { Text(stringResource(R.string.ui_back)) }
        })
}
