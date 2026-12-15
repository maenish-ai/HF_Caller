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
        Text(context.getString(R.string.publish_title), style = MaterialTheme.typography.titleMedium)
        Text(
            context.getString(R.string.publish_note)
        )
        if (accountDiscoverable == false) Text(context.getString(R.string.publish_hidden))
        if (!authenticated) {
            Text(context.getString(R.string.publish_auth))
        }
        OutlinedTextField(
            value = host,
            onValueChange = { host = it.take(253) },
            label = { Text(context.getString(R.string.publish_host)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        Text(
            context.getString(R.string.publish_network_note),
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
                        status = context.getString(R.string.publish_success)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        status = context.getString(R.string.publish_error)
                    } finally {
                        busy = false
                    }
                }
            }
        ) {
            Text(
                when {
                    busy -> context.getString(R.string.publish_busy)
                    isPublished -> context.getString(R.string.publish_update)
                    else -> context.getString(R.string.publish_action)
                }
            )
        }
        if (isPublished) {
            Text(
                context.getString(R.string.publish_receipt,publishedHost,java.text.DateFormat.getDateTimeInstance().format(java.util.Date(expiresAtMillis)))
            )
        } else if (expiresAtMillis > 0L) {
            Text(context.getString(R.string.publish_expired))
        } else {
            Text(context.getString(R.string.publish_none))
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
                        status = context.getString(R.string.unpublish_success)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        status = context.getString(R.string.unpublish_error)
                    } finally {
                        busy = false
                    }
                }
            }
        ) {
            Text(context.getString(R.string.unpublish_action))
        }
        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
    }
}
