package com.hfcaller

import android.accounts.Account
import android.accounts.AccountManager
import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun BackupActions(store: ChatStore, localPin:String,refresh: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var visible by remember { mutableStateOf(false) }
    var restoring by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var repeatPassword by remember { mutableStateOf("") }
    var mode by remember { mutableIntStateOf(3) }
    var status by remember { mutableStateOf("") }

    fun runBackup(operation: suspend (CharArray) -> Unit) {
        val secret = password.toCharArray()
        password = ""
        repeatPassword = ""
        visible = false
        busy = true
        status = ""
        scope.launch {
            try {
                withContext(Dispatchers.IO) { operation(secret) }
                if (restoring) refresh()
                status = if (restoring) "تمت استعادة النسخة." else "تم حفظ النسخة المشفّرة."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                status = if (restoring) "تعذّرت الاستعادة. تحقّق من الحساب ونوع النسخة وعبارة الاسترداد."
                else "تعذّر حفظ النسخة. جرّب ملفًا محليًا أو اختر نوع بيانات أصغر."
            } finally {
                secret.fill('\u0000')
                busy = false
            }
        }
    }

    fun drive(token: String?) {
        if (token.isNullOrBlank()) {
            status = "تعذّر تفويض Google Drive."
            busy = false
            return
        }
        val restore = restoring
        val category = mode
        runBackup { secret ->
            val driveBackup = DriveBackup(token)
            if (restore) driveBackup.restore(category) { BackupCodec.readVersioned(it,secret){version,data->
                when(version){5->store.restoreBackupV5(data,localPin);4->store.restoreBackupV4(data,localPin);3->store.restoreBackupV3(data,localPin);else->store.restoreBackup(data)}
            } }
            else {
                BackupExport.staged(context.cacheDir,BackupCodec.MAX_ENCRYPTED_BYTES.toLong(),{output->
                    BackupCodec.writeStaged(output,secret,5){store.writeBackupV5(it,category,localPin)}
                }){length,input->driveBackup.upload(category,length,input)}
            }
        }
    }

    val authorization = Identity.getAuthorizationClient(context)
    val authorize = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        if (it.resultCode == Activity.RESULT_OK) {
            val token = runCatching { authorization.getAuthorizationResultFromIntent(it.data).accessToken }.getOrNull()
            drive(token)
        } else {
            busy = false
            status = "لم يتم ربط حساب Google Drive."
        }
    }
    val chooseAccount = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val name = result.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
        if (result.resultCode != Activity.RESULT_OK || name.isNullOrBlank()) {
            busy = false
        } else {
            val request = AuthorizationRequest.builder()
                .setAccount(Account(name, "com.google"))
                .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.appdata")))
                .build()
            authorization.authorize(request)
                .addOnSuccessListener {
                    val pending = it.pendingIntent
                    if (it.hasResolution() && pending != null) {
                        authorize.launch(IntentSenderRequest.Builder(pending.intentSender).build())
                    } else drive(it.accessToken)
                }
                .addOnFailureListener {
                    busy = false
                    status = "تعذّر ربط Drive. يمكنك اختيار ملف من الهاتف."
                }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri == null) busy = false
        else {
            val category = mode
            runBackup { secret ->
                BackupExport.staged(context.cacheDir,BackupCodec.MAX_ENCRYPTED_BYTES.toLong(),{output->
                    BackupCodec.writeStaged(output,secret,5){store.writeBackupV5(it,category,localPin)}
                }){length,input->
                    // No provider stream is opened until serialization and encryption finish.
                    requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).use{output->
                        check(input.copyTo(output)==length)
                    }
                }
            }
        }
    }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) busy = false
        else runBackup { secret ->
            requireNotNull(context.contentResolver.openInputStream(uri)).use {
                BackupCodec.readVersioned(it,secret){version,data->
                when(version){5->store.restoreBackupV5(data,localPin);4->store.restoreBackupV4(data,localPin);3->store.restoreBackupV3(data,localPin);else->store.restoreBackup(data)}
            }
            }
        }
    }

    Row {
        TextButton(enabled = !busy, onClick = { restoring = false; visible = true }) { Text("نسخ احتياطي") }
        TextButton(enabled = !busy, onClick = { restoring = true; visible = true }) { Text("استعادة") }
    }
    if (busy) Text("جارٍ تجهيز النسخة أو انتظار التفويض…")
    if (status.isNotBlank()) Text(status)
    if (visible) {
        val ready = password.length >= 12 && (restoring || repeatPassword == password)
        AlertDialog(
            onDismissRequest = { if (!busy) { visible = false; password = ""; repeatPassword = "" } },
            title = { Text(if (restoring) "استعادة نسخة مشفّرة" else "نسخة احتياطية مشفّرة") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (restoring) "في Drive اختر الحساب ونوع النسخة نفسها. النسختان v4 وv5 لا تعيدان الربط تلقائياً. في v5 تُستعاد الرسائل المعلّقة كسجل ولا تُعاد جدولة أوامر الإرسال القديمة؛ النسخ الأقدم تحتفظ بسلوكها السابق."
                        else "نسخة v5 تحفظ المحادثات الفردية وتعديلات النص والحذف ومواعيد الحذف المحلي القائمة. النسخة الكاملة تشمل المسودات والتنظيم والكتم والحظر والتثبيت وسجل المكالمات والردود والتفاعلات والإيصالات المحفوظة غير المعلّقة. على هوية أخرى تُستعاد المحادثات كسجل وسجل المكالمات والمواعيد القائمة فقط. لا تشمل المجموعات أو مخزن الملفات الكبيرة ولا تُفعّل إعدادات الإرسال أو الحذف للمحادثات المستقبلية."
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(1 to "رسائل", 2 to "صور", 3 to "كل المحادثات الفردية").forEach { (value, title) ->
                            FilterChip(selected = mode == value, onClick = { mode = value }, label = { Text(title) })
                        }
                    }
                    OutlinedTextField(
                        password, { password = it.take(128) },
                        label = { Text("عبارة الاسترداد") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation()
                    )
                    if (!restoring) OutlinedTextField(
                        repeatPassword, { repeatPassword = it.take(128) },
                        label = { Text("أعد إدخال العبارة") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation()
                    )
                    Text("12 حرفًا على الأقل. حدّ النسخة الواحدة 24 ميغابايت.",
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Button(enabled = ready && !busy, onClick = {
                    busy = true
                    try {
                        chooseAccount.launch(
                            AccountManager.newChooseAccountIntent(null, null, arrayOf("com.google"), null, null, null, null)
                        )
                    } catch (_: android.content.ActivityNotFoundException) {
                        busy = false
                        status = "لا يوجد منتقي حسابات Google على هذا الهاتف."
                    }
                }) { Text("Google Drive") }
            },
            dismissButton = {
                TextButton(enabled = ready && !busy, onClick = {
                    busy = true
                    if (restoring) load.launch(arrayOf("*/*"))
                    else save.launch("HF_Caller-${System.currentTimeMillis()}.hfc")
                }) { Text("ملف") }
            }
        )
    }
}
