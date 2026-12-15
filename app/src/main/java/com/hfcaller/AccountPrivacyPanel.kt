package com.hfcaller

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.res.stringResource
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
            try { message = if (show(api.ownProfile(token))) "" else "اسم الحساب القديم يحتاج تصحيحاً. أدخل اسماً صالحاً ثم احفظه." }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { profile = null; message = "تعذّر تحميل إعدادات الحساب." }
            finally { busy = false }
        }
    }
    LaunchedEffect(token) { load() }
    Column {
        TextButton(onClick = { expanded = !expanded }) { Text("الملف الشخصي والخصوصية") }
        if (expanded) {
            val current = profile
            TextButton(enabled = !busy, onClick = { load() }) { Text("تحديث من الخدمة") }
            if (current != null) {
                OutlinedTextField(name, { name = it.take(200) }, enabled = !busy,
                    label = { Text("اسم العرض") }, singleLine = true)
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
                    Text(if (discoverable) "الظهور بالدليل: مفعّل" else "الظهور بالدليل: معطّل")
                }
                Text("إخفاء الحساب يلغي عناوين النشر الحالية. إعادة الظهور لا تنشر أي جهاز تلقائياً ولا تلغي الربط اليدوي.")
                val draft = AccountProfile(name.trim(), discoverable, current.revision,avatar)
                Button(enabled = !busy && draft != current && runCatching { AccountProfilePolicy.validate(draft) }.isSuccess,
                    onClick = {
                        busy = true
                        scope.launch {
                            try { show(api.updateProfile(token, draft,avatarChanged=avatar!=current.avatar)); message = "تم حفظ إعدادات الحساب." }
                            catch (cancelled: CancellationException) { throw cancelled }
                            catch (failure: PhoneServiceException) {
                                if (failure.httpStatus == 409) { profile = null; message = "تغيّرت الإعدادات على جهاز آخر. حدّثها أولاً." }
                                else message = "لم تؤكّد الخدمة حفظ الإعدادات."
                            }
                            catch (_: Exception) { message = "لم تؤكّد الخدمة حفظ الإعدادات." }
                            finally { busy = false }
                        }
                    }) { Text("حفظ التغييرات") }
                TextButton(enabled = !busy, onClick = { confirm = true }) { Text("إنهاء جلسات الأجهزة الأخرى") }
            }
            if (message.isNotBlank()) Text(message)
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text("إنهاء الجلسات الأخرى؟") },
        text = { Text("تبقى جلستك الحالية. تلغى الجلسات الأخرى وعناوين نشر جميع أجهزتك، لكن لا تُحذف المحادثات ولا تُلغى مفاتيح الربط اليدوي.") },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                confirm = false; busy = true
                scope.launch {
                    try { api.revokeOtherSessions(token); onLeasesCleared(); message = "أكدت الخدمة إنهاء الجلسات الأخرى وإلغاء النشر." }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { message = "لم تؤكّد الخدمة إنهاء الجلسات الأخرى." }
                    finally { busy = false }
                }
            }) { Text("إنهاء الجلسات") }
        }, dismissButton = { TextButton(onClick = { confirm = false }) { Text("رجوع") } })
}
