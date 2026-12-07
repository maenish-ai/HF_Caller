package com.hfcaller

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private lateinit var identity: PeerIdentity
    private lateinit var store: ChatStore
    private lateinit var connection: DirectConnection

    override fun onStart() {
        super.onStart()
        connection.foreground = true
    }

    override fun onStop() {
        connection.foreground = false
        connection.endCall()
        super.onStop()
    }

    override fun onDestroy() {
        connection.close()
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        identity = PeerIdentity()
        store = ChatStore(applicationContext)
        connection = DirectConnection(identity, store).also { it.start() }
        val preferences = getSharedPreferences("profile", MODE_PRIVATE)
        setContent {
            var ownNumber by rememberSaveable {
                mutableStateOf(preferences.getString("number", null))
            }
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Color(0xFF06675C),
                    background = Color(0xFFF7FAFA)
                )
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Scaffold { insets ->
                        Column(
                            modifier = Modifier.fillMaxSize().padding(insets).padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Text("HF_Caller", style = MaterialTheme.typography.headlineMedium)
                            val number = ownNumber
                            if (number == null) {
                                ProfileForm { name, canonical ->
                                    preferences.edit()
                                        .putString("name", name)
                                        .putString("number", canonical)
                                        .apply()
                                    ownNumber = canonical
                                }
                            } else {
                                CallerHome(
                                    name = preferences.getString("name", "HF_Caller").orEmpty(),
                                    ownNumber = number,
                                    pin = identity.pin,
                                    connection = connection,
                                    store = store,
                                    share = ::shareText
                                ) { linked, select, pair ->
                                    ContactsScreen(number, linked, select, pair)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun ContactsScreen(
        ownNumber: String,
        linked: List<Peer>,
        select: (Peer) -> Unit,
        pair: (String) -> Unit
    ) {
        val permission = Manifest.permission.READ_CONTACTS
        var granted by remember { mutableStateOf(checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) }
        var contacts by remember { mutableStateOf(emptyList<PhoneContact>()) }
        var query by rememberSaveable { mutableStateOf("") }
        val requestPermission = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted = it }

        LaunchedEffect(granted, ownNumber) {
            contacts = if (granted) {
                withContext(Dispatchers.IO) {
                    try {
                        PhoneContacts.read(contentResolver, ownNumber)
                    } catch (_: SecurityException) {
                        emptyList()
                    }
                }
            } else {
                emptyList()
            }
        }

        Text("جهات الاتصال", style = MaterialTheme.typography.titleLarge)
        if (!granted) {
            Button(onClick = { requestPermission.launch(permission) }) {
                Text("عرض جهات اتصال الهاتف")
            }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("ابحث بالاسم أو أدخل الرقم الدولي") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        val results = (contacts + linked.map { PhoneContact(it.name, it.number) })
            .distinctBy(PhoneContact::number)
            .filter { it.name.contains(query.trim(), ignoreCase = true) || it.number.contains(query.trim()) }
        val manualNumber = PhoneContacts.canonicalNumber(query)
        val displayed = if (manualNumber != null && manualNumber != ownNumber && results.none { it.number == manualNumber }) {
            results + PhoneContact(manualNumber, manualNumber)
        } else results
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(displayed, key = PhoneContact::number) { contact ->
                val peer = linked.firstOrNull { it.number == contact.number }
                ContactRow(contact, peer, ::shareInvite, { pair(contact.number) }, select)
            }
        }
    }

    private fun shareInvite() {
        shareText("حمّل HF_Caller لأندرويد من https://github.com/maenish-ai/HF_Caller/releases")
    }

    private fun shareText(value: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, value)
        }
        startActivity(Intent.createChooser(intent, "مشاركة عبر HF_Caller"))
    }
}

@Composable
private fun ProfileForm(save: (String, String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var phone by rememberSaveable { mutableStateOf("") }
    val canonical = PhoneContacts.canonicalNumber(phone)
    Text("ملفك على هذا الهاتف", style = MaterialTheme.typography.titleLarge)
    OutlinedTextField(
        value = name,
        onValueChange = { name = it },
        label = { Text("الاسم") },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true
    )
    OutlinedTextField(
        value = phone,
        onValueChange = { phone = it },
        label = { Text("رقم الهاتف مع رمز الدولة") },
        modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
        singleLine = true
    )
    Text("يُحفظ الرقم على جهازك. ملكية الرقم غير موثّقة.")
    Button(
        enabled = name.isNotBlank() && name.trim().length <= 100 && canonical != null,
        onClick = { canonical?.let { save(name.trim(), it) } }
    ) {
        Text("متابعة")
    }
}

@Composable
private fun ContactRow(
    contact: PhoneContact,
    peer: Peer?,
    invite: () -> Unit,
    pair: () -> Unit,
    select: (Peer) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(Modifier.weight(1f)) {
            Text(contact.name)
            if (contact.name != contact.number) Text(contact.number)
        }
        if (peer == null) {
            TextButton(onClick = pair) { Text("ربط") }
            TextButton(onClick = invite) { Text("دعوة") }
        } else {
            TextButton(onClick = { select(peer) }) { Text("فتح المحادثة") }
        }
    }
}
