package com.hfcaller

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun DevicePublicationPanel(
    displayName: String,
    identity: PeerIdentity,
    sessionToken: String?,
    api: PhoneServiceClient?,
    accountDiscoverable: Boolean? = null
) {
    val deviceId = identity.pin
    val context = LocalContext.current
    val preferences = remember(deviceId) {
        context.getSharedPreferences("hfcaller_device_publication_v1", 0)
    }
    var host by rememberSaveable(deviceId) {
        mutableStateOf(preferences.getString("host_$deviceId", "").orEmpty())
    }
    var publishedHost by remember(deviceId) {
        mutableStateOf(preferences.getString("host_$deviceId", "").orEmpty())
    }
    var expiresAtMillis by remember(deviceId) {
        mutableStateOf(preferences.getLong("expires_$deviceId", 0L))
    }
    var nowMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val validHost = runCatching { DevicePublicationPolicy.validateHost(host) }.getOrNull()
    val authenticated = api != null && !sessionToken.isNullOrBlank()
    val isPublished = expiresAtMillis > nowMillis

    LaunchedEffect(expiresAtMillis) {
        while (expiresAtMillis > nowMillis) {
            nowMillis = System.currentTimeMillis()
            delay(1_000)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("نشر هذا الهاتف في دليل الحسابات", style = MaterialTheme.typography.titleMedium)
        Text(
            "النشر اختياري. عند النشر سيظهر عنوان الاتصال للأشخاص الذين يعثرون على حسابك عبر رقمك. لا تنشر عنوانًا إلا إذا كنت متأكدًا من إمكانية الوصول إليه؛ التطبيق لا يخمّن عنوانًا عامًا ولا يفتح منافذ الشبكة."
        )
        if (accountDiscoverable == false) Text("الظهور في دليل الحسابات معطّل؛ فعّله أولاً إذا أردت نشر الجهاز.")
        if (!authenticated) {
            Text("يلزم إعداد خدمة HTTPS وتوثيق رقم الهاتف قبل نشر الجهاز.")
        }
        OutlinedTextField(
            value = host,
            onValueChange = { host = it.take(253) },
            label = { Text("عنوان IP أو اسم نطاق، دون منفذ") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        Text(
            "عنوان مثل 192.168.x.x يعمل عادةً على شبكة Wi‑Fi نفسها فقط. للوصول من شبكة أخرى تحتاج عنوانًا عامًا أو إعداد شبكة مناسبًا. تأكد من إمكانية الوصول قبل النشر.",
            style = MaterialTheme.typography.bodySmall
        )
        Button(
            enabled = authenticated && accountDiscoverable != false && validHost != null && !busy,
            onClick = {
                val client = api ?: return@Button
                val token = sessionToken ?: return@Button
                val endpoint = validHost ?: return@Button
                busy = true
                status = ""
                scope.launch {
                    try {
                        val receipt = withContext(Dispatchers.IO) {
                            client.registerDevice(token, identity)
                            client.publishDevice(token, deviceId, displayName, endpoint)
                        }
                        preferences.edit()
                            .putString("host_$deviceId", receipt.host)
                            .putLong("expires_$deviceId", receipt.expiresAtMillis)
                            .apply()
                        publishedHost = receipt.host
                        expiresAtMillis = receipt.expiresAtMillis
                        status = "تم نشر الجهاز. صلاحية النشر محدودة ويجب تجديده بعد انتهائها."
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        status = failure.message ?: "تعذّر نشر الجهاز."
                    } finally {
                        busy = false
                    }
                }
            }
        ) {
            Text(
                when {
                    busy -> "جارٍ النشر…"
                    isPublished -> "تحديث عنوان الجهاز"
                    else -> "نشر الجهاز"
                }
            )
        }
        if (isPublished) {
            Text(
                "آخر نشر مؤكّد محلياً: " + publishedHost + " حتى " +
                    java.text.DateFormat.getDateTimeInstance().format(java.util.Date(expiresAtMillis)) + "."
            )
        } else if (expiresAtMillis > 0L) {
            Text("انتهت صلاحية النشر السابق. يمكنك نشر الجهاز مجددًا.")
        } else {
            Text("لا يوجد نشر مؤكّد محفوظ محلياً لهذا الهاتف.")
        }
        TextButton(
            enabled = authenticated && !busy,
            onClick = {
                val client = api ?: return@TextButton
                val token = sessionToken ?: return@TextButton
                busy = true
                status = ""
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { client.unpublishDevice(token, deviceId) }
                        preferences.edit()
                            .remove("host_$deviceId")
                            .remove("expires_$deviceId")
                            .apply()
                        publishedHost = ""
                        expiresAtMillis = 0L
                        status = "تم إلغاء نشر هذا الهاتف."
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        status = failure.message ?: "تعذّر إلغاء نشر الجهاز."
                    } finally {
                        busy = false
                    }
                }
            }
        ) {
            Text("إلغاء نشر هذا الهاتف")
        }
        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
    }
}
