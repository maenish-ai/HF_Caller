package com.hfcaller

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun AccountPrivacyPanel(
    api: PhoneServiceClient,
    token: String,
    onName: (String) -> Unit,
    onDiscoverable: (Boolean) -> Unit,
    onLeasesCleared: () -> Unit
) {
    val context=LocalContext.current
    val scope = rememberCoroutineScope()
    var expanded by remember(token) { mutableStateOf(false) }
    var profile by remember(token) { mutableStateOf<AccountProfile?>(null) }
    var name by remember(token) { mutableStateOf("") }
    var discoverable by remember(token) { mutableStateOf(false) }
    var avatar by remember(token){mutableStateOf("initials")}
    var busy by remember(token) { mutableStateOf(false) }
    var confirm by remember(token) { mutableStateOf(false) }
    var message by remember(token) { mutableStateOf("") }
    fun show(value: AccountProfile): Boolean {
        profile = value
        val safe = runCatching { AccountProfilePolicy.validate(value) }.isSuccess
        name = if (safe) value.displayName else ""
        discoverable = value.discoverable
        avatar=value.avatar
        if (safe) onName(value.displayName)
        onDiscoverable(value.discoverable)
        if (!value.discoverable) onLeasesCleared()
        return safe
    }
    fun load() {
        if (busy) return
        busy = true
        scope.launch {
            try { message = if (show(api.ownProfile(token))) "" else context.getString(R.string.profile_repair) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { profile = null; message = context.getString(R.string.profile_load_error) }
            finally { busy = false }
        }
    }
    LaunchedEffect(token) { load() }
    Column {
        TextButton(onClick = { expanded = !expanded }) { Text(context.getString(R.string.profile_privacy)) }
        if (expanded) {
            val current = profile
            TextButton(enabled = !busy, onClick = { load() }) { Text(context.getString(R.string.profile_refresh)) }
            if (current != null) {
                OutlinedTextField(name, { name = it.take(200) }, enabled = !busy,
                    label = { Text(context.getString(R.string.profile_name)) }, singleLine = true)
                Text(stringResource(R.string.profile_avatar_preview,AccountProfilePolicy.avatarGlyph(avatar,name)),
                    style=MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.profile_avatar_scope),style=MaterialTheme.typography.labelSmall)
                val labels=listOf(R.string.avatar_initials,R.string.avatar_circle,R.string.avatar_star,
                    R.string.avatar_shield,R.string.avatar_leaf,R.string.avatar_sun)
                AccountProfilePolicy.avatars.zip(labels).chunked(2).forEach{pair->
                    Row{
                        pair.forEach{(preset,label)->
                            FilterChip(selected=avatar==preset,enabled=!busy,onClick={avatar=preset},
                                label={Text(AccountProfilePolicy.avatarGlyph(preset,name)+" "+stringResource(label))})
                        }
                    }
                }
                TextButton(enabled = !busy, onClick = { discoverable = !discoverable }) {
                    Text(if (discoverable) context.getString(R.string.profile_visible) else context.getString(R.string.profile_hidden))
                }
                Text(context.getString(R.string.profile_visibility_note))
                val draft = AccountProfile(name.trim(), discoverable, current.revision,avatar)
                Button(enabled = !busy && draft != current && runCatching { AccountProfilePolicy.validate(draft) }.isSuccess,
                    onClick = {
                        busy = true
                        scope.launch {
                            try { show(api.updateProfile(token, draft,avatarChanged=avatar!=current.avatar)); message = context.getString(R.string.profile_saved) }
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (failure: PhoneServiceException) {
                                if (failure.httpStatus == 409) { profile = null; message = context.getString(R.string.profile_conflict) }
                                else message = context.getString(R.string.profile_save_error)
                            }
                            catch (_: Exception) { message = context.getString(R.string.profile_save_error) }
                            finally { busy = false }
                        }
                    }) { Text(context.getString(R.string.profile_save)) }
                TextButton(enabled = !busy, onClick = { confirm = true }) { Text(context.getString(R.string.profile_revoke_others)) }
                key(token) { AccountSessionPanel(api, token, onLeasesCleared) }
            }
            if (message.isNotBlank()) Text(message)
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text(context.getString(R.string.profile_revoke_title)) },
        text = { Text(context.getString(R.string.profile_revoke_note)) },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                confirm = false; busy = true
                scope.launch {
                    try { api.revokeOtherSessions(token); onLeasesCleared(); message = context.getString(R.string.profile_revoke_success) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { message = context.getString(R.string.profile_revoke_error) }
                    finally { busy = false }
                }
            }) { Text(context.getString(R.string.profile_revoke)) }
        }, dismissButton = { TextButton(onClick = { confirm = false }) { Text(context.getString(R.string.ui_back)) } })
}
