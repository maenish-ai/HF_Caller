package com.hfcaller

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.view.WindowManager
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.darkColorScheme
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SESSION_REFRESH_WINDOW_MS = 5 * 60 * 1000L
private const val SESSION_REFRESH_RETRY_MS = 60 * 1000L

class MainActivity : ComponentActivity() {
    private lateinit var sessionStore: PhoneSessionStore
    private val privacyPreferences by lazy { getSharedPreferences("hfcaller_privacy",MODE_PRIVATE) }
    private var backgroundReceiving by mutableStateOf(true)
    private var privateNotifications by mutableStateOf(false)
    private val privacyListener=android.content.SharedPreferences.OnSharedPreferenceChangeListener { prefs,key ->
        if(key=="receive_background")backgroundReceiving=prefs.getBoolean(key,true)
        if(key=="private_notifications")privateNotifications=prefs.getBoolean(key,false)
        if((key=="private_notifications" || key=="device_lock") && prefs.getBoolean(key,false))
            ConnectionForegroundService.clearPeerNotifications(this@MainActivity)
    }
    private var lockEnabled by mutableStateOf(false)
    private var unlocked by mutableStateOf(false)
    private var lockError by mutableStateOf("")
    private var credentialPurpose: CredentialPurpose? = null
    private enum class CredentialPurpose { UNLOCK, ENABLE, DISABLE }

    private val credentialLauncher=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){result->
        val purpose=credentialPurpose
        credentialPurpose=null
        if(result.resultCode==Activity.RESULT_OK && purpose!=null) {
            when(purpose) {
                CredentialPurpose.UNLOCK -> { unlocked=true;lockError="" }
                CredentialPurpose.ENABLE -> {
                    if(privacyPreferences.edit().putBoolean("device_lock",true).commit()) {
                        lockEnabled=true;unlocked=true;lockError=""
                        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    } else lockError="تعذّر حفظ إعداد القفل."
                }
                CredentialPurpose.DISABLE -> {
                    if(privacyPreferences.edit().putBoolean("device_lock",false).commit()) {
                        lockEnabled=false;unlocked=true;lockError=""
                        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    } else lockError="تعذّر حفظ إعداد القفل."
                }
            }
        } else if(lockEnabled) {
            unlocked=false
            lockError="لم يكتمل التحقق من هوية الجهاز."
        }
    }

    @Suppress("DEPRECATION")
    private fun authenticateDevice(purpose:CredentialPurpose) {
        if(credentialPurpose!=null)return
        val manager=getSystemService(KeyguardManager::class.java)
        if(manager?.isDeviceSecure!=true) {
            lockError="اضبط رمز PIN أو كلمة مرور أو نمط قفل الجهاز من إعدادات النظام أولاً."
            return
        }
        val intent=manager.createConfirmDeviceCredentialIntent("HF_Caller","تحقق من هوية الجهاز لحماية محادثاتك.")
        if(intent==null) {lockError="تعذّر فتح التحقق من هوية الجهاز.";return}
        credentialPurpose=purpose
        try{credentialLauncher.launch(intent)}
        catch(_:Exception){credentialPurpose=null;lockError="تعذّر بدء التحقق."}
    }

    private val runtime: HfCallerApplication
        get() = application as HfCallerApplication

    override fun onStart() {
        super.onStart()
        isForeground = true
        runtime.connection.foreground = true
        runtime.connection.setVideoForeground(!lockEnabled || unlocked)
        ensureBackgroundService()
    }

    private fun ensureBackgroundService() {
        val number = getSharedPreferences("profile", MODE_PRIVATE).getString("number", null) ?: return
        val verified = sessionStore.load()?.takeIf { it.phoneNumber == number }
        val localDebug = BuildConfig.DEBUG && PhoneServiceClient.configured() == null
        runtime.connection.setAccountEnabled(verified != null || localDebug, if(localDebug)null else verified?.expiresAtMillis)
        if (runtime.connection.isAccountTrafficAllowed() && backgroundReceiving && !ConnectionForegroundService.isRunning) {
            runCatching {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, ConnectionForegroundService::class.java)
                )
            }
        }
    }

    override fun onStop() {
        runtime.connection.setVideoForeground(false)
        if(lockEnabled){runtime.connection.screenShare.stopActive();unlocked=false}
        isForeground = false
        if (!backgroundReceiving || !ConnectionForegroundService.isRunning) runtime.connection.foreground = false
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sessionStore = PhoneSessionStore(applicationContext)
        backgroundReceiving=privacyPreferences.getBoolean("receive_background",true)
        privateNotifications=privacyPreferences.getBoolean("private_notifications",false)
        privacyPreferences.registerOnSharedPreferenceChangeListener(privacyListener)
        lockEnabled=privacyPreferences.getBoolean("device_lock",false)
        unlocked=!lockEnabled
        if(lockEnabled)window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val preferences = getSharedPreferences("profile", MODE_PRIVATE)

        setContent {
            val serviceClient = remember { PhoneServiceClient.configured() }
            val notificationPermission = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { }
            var notificationPrompted by rememberSaveable { mutableStateOf(false) }
            var ownNumber by rememberSaveable {
                mutableStateOf(preferences.getString("number", null))
            }
            var ownName by rememberSaveable {
                mutableStateOf(preferences.getString("name", "").orEmpty())
            }
            var session by remember { mutableStateOf(sessionStore.load()) }
            var logoutBusy by remember { mutableStateOf(false) }
            var logoutConfirm by remember { mutableStateOf(false) }
            var logoutStatus by remember { mutableStateOf("") }
            var managedExpired by remember(session?.accessToken,session?.expiresAtMillis) {
                mutableStateOf(session?.expiresAtMillis?.let{it<=System.currentTimeMillis()}==true)
            }
            val accountScope=rememberCoroutineScope()
            LaunchedEffect(lockEnabled,unlocked) {
                runtime.connection.setVideoForeground(isForeground && (!lockEnabled || unlocked))
            }

            LaunchedEffect(ownNumber, session?.accessToken,session?.expiresAtMillis,logoutBusy,backgroundReceiving) {
                val localDebug=BuildConfig.DEBUG && serviceClient==null
                val verified=session?.takeIf{it.phoneNumber==ownNumber}
                val enabled=!logoutBusy && ownNumber!=null && (localDebug || verified!=null)
                runtime.connection.setAccountEnabled(enabled,if(localDebug)null else verified?.expiresAtMillis)
                val backgroundReceivingEnabled=backgroundReceiving && runtime.connection.isAccountTrafficAllowed()
                val serviceIntent = Intent(this@MainActivity, ConnectionForegroundService::class.java)
                when (BackgroundServicePolicy.action(backgroundReceivingEnabled, ConnectionForegroundService.isRunning)) {
                    BackgroundServiceAction.START -> {
                        if (
                            Build.VERSION.SDK_INT >= 33 &&
                            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                            !notificationPrompted
                        ) {
                            notificationPrompted = true
                            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                        runCatching {
                            ContextCompat.startForegroundService(this@MainActivity, serviceIntent)
                        }
                    }
                    BackgroundServiceAction.KEEP -> Unit
                    BackgroundServiceAction.STOP -> stopService(serviceIntent)
                }
            }

            LaunchedEffect(session?.accessToken,session?.expiresAtMillis,serviceClient,logoutBusy) {
                if(session==null || serviceClient==null || logoutBusy)return@LaunchedEffect
                while(true) {
                    managedExpired=!runtime.connection.isAccountTrafficAllowed()
                    delay(5_000)
                }
            }

            LaunchedEffect(session?.refreshToken, session?.expiresAtMillis, serviceClient, ownNumber,logoutBusy) {
                if(logoutBusy)return@LaunchedEffect
                val client = serviceClient ?: return@LaunchedEffect
                while (true) {
                    val current = sessionStore.load()
                    if (current == null) {
                        session = null
                        break
                    }
                    if (current.phoneNumber != ownNumber) break

                    val waitMillis = SessionRefreshPolicy.waitMillis(
                        current.expiresAtMillis, System.currentTimeMillis(), SESSION_REFRESH_WINDOW_MS
                    )
                    if (waitMillis > 0) delay(waitMillis)

                    val latest = sessionStore.load()
                    if (latest == null) {
                        session = null
                        break
                    }
                    if (latest.phoneNumber != current.phoneNumber) break
                    if (latest.refreshToken != current.refreshToken ||
                        latest.expiresAtMillis != current.expiresAtMillis
                    ) {
                        session = latest
                        break
                    }

                    try {
                        val refreshed = client.refreshSession(latest.refreshToken, latest.phoneNumber)
                        if (refreshed.phoneNumber != latest.phoneNumber) {
                            if(sessionStore.clearIfCurrent(latest))runtime.connection.setAccountEnabled(false)
                            session=sessionStore.load()
                            break
                        }
                        if(logoutBusy)break
                        session=if(sessionStore.saveIfCurrent(latest,refreshed))refreshed else sessionStore.load()
                        break
                    } catch (failure: PhoneServiceException) {
                        if (SessionRefreshPolicy.shouldRevokeSession(failure.httpStatus)) {
                            if(runCatching{sessionStore.clearIfCurrent(latest)}.getOrDefault(false))
                                runtime.connection.setAccountEnabled(false)
                            session=sessionStore.load()
                            break
                        }
                        delay(SESSION_REFRESH_RETRY_MS)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Keep the encrypted session on temporary network or storage failures.
                        delay(SESSION_REFRESH_RETRY_MS)
                    }
                }
            }

            MaterialTheme(
                colorScheme = if(isSystemInDarkTheme()) darkColorScheme(primary=Color(0xFF77D8C7))
                    else lightColorScheme(primary=Color(0xFF06675C),background=Color(0xFFF7FAFA))
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides (if(LocalConfiguration.current.locales[0].language=="en")LayoutDirection.Ltr else LayoutDirection.Rtl)) {
                    Scaffold { insets ->
                        Column(
                            modifier = Modifier.fillMaxSize().padding(insets).padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Text("HF_Caller", style = MaterialTheme.typography.headlineMedium)
                            if(lockError.isNotBlank())Text(lockError,color=MaterialTheme.colorScheme.error)
                            if(lockEnabled && !unlocked) {
                                Text("المحادثات مقفلة.")
                                Button(onClick={authenticateDevice(CredentialPurpose.UNLOCK)}){Text("فتح بقفل الجهاز")}
                                TextButton(onClick={startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))}){Text("إعدادات أمان الجهاز")}
                                return@Column
                            }
                            if(logoutStatus.isNotBlank())Text(logoutStatus)
                            if(managedExpired && !logoutBusy)Text(getString(R.string.account_expired),color=MaterialTheme.colorScheme.error)
                            if(logoutBusy) {
                                Text("جارٍ إنهاء الجلسة…")
                                return@Column
                            }
                            val number = ownNumber
                            val currentSession = session
                            val needsRegistration = number == null ||
                                (currentSession == null && (!BuildConfig.DEBUG || serviceClient != null)) ||
                                (currentSession != null && currentSession.phoneNumber != number)
                            if (needsRegistration) {
                                ProfileForm(
                                    api = serviceClient,
                                    initialName = ownName,
                                    initialPhone = number,
                                    allowLocalDebug = BuildConfig.DEBUG,
                                    saveVerified = { verifiedName, verifiedSession ->
                                        require(number==null || verifiedSession.phoneNumber==number)
                                        preferences.edit()
                                            .putString("name", verifiedName)
                                            .putString("number", verifiedSession.phoneNumber)
                                            .apply()
                                        sessionStore.save(verifiedSession)
                                        ownName = verifiedName
                                        ownNumber = verifiedSession.phoneNumber
                                        session = verifiedSession
                                    },
                                    saveLocalDebug = { localName, canonical ->
                                        require(number==null || canonical==number)
                                        preferences.edit()
                                            .putString("name", localName)
                                            .putString("number", canonical)
                                            .apply()
                                        sessionStore.clear()
                                        ownName = localName
                                        ownNumber = canonical
                                        session = null
                                    }
                                )
                            } else {
                                val activeNumber = requireNotNull(number)
                                Row {
                                    TextButton(onClick={authenticateDevice(if(lockEnabled)CredentialPurpose.DISABLE else CredentialPurpose.ENABLE)}) {
                                        Text(if(lockEnabled)"إلغاء قفل التطبيق" else "قفل التطبيق")
                                    }
                                    if(lockEnabled)TextButton(onClick={unlocked=false}){Text("قفل الآن")}
                                    if(currentSession!=null)TextButton(onClick={logoutConfirm=true}){Text("خروج")}
                                }
                                Row {
                                    TextButton(onClick={privacyPreferences.edit().putBoolean("receive_background",!backgroundReceiving).apply()}) {
                                        Text(getString(if(backgroundReceiving)R.string.background_disable else R.string.background_enable))
                                    }
                                    TextButton(onClick={privacyPreferences.edit().putBoolean("private_notifications",!privateNotifications).apply()}) {
                                        Text(getString(if(privateNotifications)R.string.privacy_names_on else R.string.privacy_names_off))
                                    }
                                }
                                if(logoutConfirm && currentSession!=null) androidx.compose.material3.AlertDialog(
                                    onDismissRequest={logoutConfirm=false},title={Text("إنهاء الجلسة؟")},
                                    text={Text("سيُلغى نشر هذا الهاتف إن أمكن، وتُنهى الجلسة محلياً. تبقى المحادثات على الهاتف لحسابك نفسه. إذا تعذّر الاتصال قد تبقى جلسة الخدمة حتى تنتهي.")},
                                    confirmButton={TextButton(onClick={
                                        logoutConfirm=false;logoutBusy=true
                                        runtime.connection.setAccountEnabled(false)
                                        ConnectionForegroundService.clearPeerNotifications(this@MainActivity)
                                        stopService(Intent(this@MainActivity,ConnectionForegroundService::class.java))
                                        // Persist local logout before waiting for any network operation.
                                        val localCleared=runCatching{sessionStore.clear();true}.getOrDefault(false)
                                        session=null
                                        accountScope.launch {
                                            var revoked=false;var unpublished=false
                                            try {
                                                if(serviceClient!=null) {
                                                    try {
                                                        serviceClient.unpublishDevice(currentSession.accessToken,runtime.identity.pin)
                                                        unpublished=true
                                                        getSharedPreferences("hfcaller_device_publication_v1",MODE_PRIVATE).edit()
                                                            .remove("host_${runtime.identity.pin}").remove("expires_${runtime.identity.pin}").apply()
                                                    } catch(cancelled:CancellationException){throw cancelled}
                                                    catch(_:Exception){}
                                                    try {
                                                        serviceClient.logout(currentSession.accessToken)
                                                        revoked=true
                                                    } catch(cancelled:CancellationException){throw cancelled}
                                                    catch(_:Exception){}
                                                }
                                            } finally {
                                                logoutBusy=false
                                                logoutStatus=when{
                                                    !localCleared->"لم يتأكد حذف الجلسة من التخزين. أعد تسجيل الخروج بعد فتح التطبيق إن ظهرت الجلسة مجدداً."
                                                    revoked && unpublished->"تم إنهاء الجلسة وإلغاء نشر الهاتف."
                                                    else->"تم الخروج محلياً؛ لم يُؤكّد إنهاء كل بيانات الجلسة والنشر على الخدمة."
                                                }
                                            }
                                        }
                                    }){Text("خروج")}},dismissButton={TextButton(onClick={logoutConfirm=false}){Text("إلغاء")}})
                                CallerHome(
                                    name = ownName.ifBlank { "HF_Caller" },
                                    ownNumber = activeNumber,
                                    pin = runtime.identity.pin,
                                    connection = runtime.connection,
                                    store = runtime.store,
                                    identity = runtime.identity,
                                    groups = runtime.groups,
                                    files = runtime.files,
                                    share = ::shareText
                                ) { linked, select, pair ->
                                    ContactsScreen(
                                        ownNumber = activeNumber,
                                        ownName = ownName.ifBlank { "HF_Caller" },
                                        linked = linked,
                                        select = select,
                                        pair = pair,
                                        sessionToken = currentSession?.accessToken,
                                        api = serviceClient,
                                        onProfileName = { updated ->
                                            preferences.edit().putString("name", updated).apply()
                                            ownName = updated
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        privacyPreferences.unregisterOnSharedPreferenceChangeListener(privacyListener)
        super.onDestroy()
    }

    @Composable
    private fun ContactsScreen(
        ownNumber: String,
        ownName: String,
        linked: List<Peer>,
        select: (Peer) -> Unit,
        pair: (String) -> Unit,
        sessionToken: String?,
        api: PhoneServiceClient?,
        onProfileName: (String) -> Unit
    ) {
        var publicationEpoch by remember(sessionToken) { mutableStateOf(0) }
        var accountDiscoverable by remember(sessionToken) { mutableStateOf<Boolean?>(null) }
        val permission = Manifest.permission.READ_CONTACTS
        var granted by remember {
            mutableStateOf(checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED)
        }
        var contacts by remember { mutableStateOf(emptyList<PhoneContact>()) }
        var query by rememberSaveable { mutableStateOf("") }
        var lookupStatuses by remember { mutableStateOf(emptyMap<String, String>()) }
        var busyLookups by remember { mutableStateOf(emptySet<String>()) }
        val lastLookups = remember { mutableStateMapOf<String, Long>() }
        val scope = rememberCoroutineScope()
        var pendingCall by remember { mutableStateOf<Peer?>(null) }

        val requestPermission = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted = it }
        val callPermission = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            val peer = pendingCall
            pendingCall = null
            if (granted && peer != null) runtime.connection.call(peer)
        }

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

        fun callPeer(peer: Peer) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                runtime.connection.call(peer)
            } else {
                pendingCall = peer
                callPermission.launch(Manifest.permission.RECORD_AUDIO)
            }
        }

        fun discover(contact: PhoneContact) {
            val token = sessionToken
            val service = api
            if (token.isNullOrBlank() || service == null) {
                lookupStatuses = lookupStatuses + (contact.number to "وثّق رقمك عبر SMS أولاً.")
                return
            }
            val now = System.currentTimeMillis()
            val previous = lastLookups[contact.number] ?: 0L
            if (now - previous < 15_000) {
                lookupStatuses = lookupStatuses + (contact.number to "انتظر قليلًا قبل إعادة البحث.")
                return
            }
            lastLookups[contact.number] = now
            busyLookups = busyLookups + contact.number
            lookupStatuses = lookupStatuses + (contact.number to "جارٍ التحقق من الحساب…")
            scope.launch {
                try {
                    val found = withContext(Dispatchers.IO) {
                        service.lookupPeers(token, listOf(contact.number)).firstOrNull()
                    }
                    if (found == null) {
                        lookupStatuses = lookupStatuses + (contact.number to "لا يوجد حساب مسجّل بهذا الرقم.")
                    } else {
                        withContext(Dispatchers.IO) { runtime.store.pair(found) }
                        runtime.connection.refresh()
                        lookupStatuses = lookupStatuses + (contact.number to "تم العثور على الحساب.")
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    lookupStatuses = lookupStatuses + (
                        contact.number to (failure.message ?: "تعذّر البحث عن الحساب.")
                    )
                } finally {
                    busyLookups = busyLookups - contact.number
                }
            }
        }

        LaunchedEffect(granted, ownNumber) {
            if (granted) lookupStatuses = emptyMap()
        }

        Text("جهات الاتصال", style = MaterialTheme.typography.titleLarge)
        if (sessionToken == null) {
            Text("اكتشاف الحسابات يحتاج إلى توثيق رقمك برسالة SMS.")
        } else {
            Text("يُرسل إلى خدمة الحسابات الرقم الذي تختار البحث عنه فقط، وليس دفتر جهات الاتصال كاملًا.")
        }
        if(api!=null && sessionToken!=null) {
            androidx.compose.runtime.key(sessionToken) {
                AccountPrivacyPanel(api, sessionToken, onProfileName, { accountDiscoverable = it }, {
                    getSharedPreferences("hfcaller_device_publication_v1", MODE_PRIVATE).edit()
                        .remove("host_${runtime.identity.pin}").remove("expires_${runtime.identity.pin}").apply()
                    publicationEpoch++
                })
            }
            AccountDevicePanel(api,sessionToken,runtime.identity.pin)
        }
        androidx.compose.runtime.key(sessionToken, publicationEpoch) {
            DevicePublicationPanel(
                displayName = ownName,
                identity = runtime.identity,
                sessionToken = sessionToken,
                api = api,
                accountDiscoverable = accountDiscoverable
            )
        }
        if (api != null && sessionToken != null) {
            MembershipAdminPanel(api, sessionToken, ::shareText)
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            Text("اسمح بإشعارات HF_Caller لاستقبال تنبيه المكالمات عندما يكون التطبيق بالخلفية.")
            TextButton(onClick = {
                startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                )
            }) {
                Text("فتح إعدادات الإشعارات")
            }
        }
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
                ContactRow(
                    contact = contact,
                    peer = peer,
                    invite = ::shareInvite,
                    pair = { pair(contact.number) },
                    select = select,
                    call = { if (peer != null) callPeer(peer) },
                    discover = { discover(contact) },
                    lookupEnabled = sessionToken != null && api != null &&
                        contact.number !in busyLookups && peer == null,
                    lookupBusy = contact.number in busyLookups,
                    lookupStatus = lookupStatuses[contact.number].orEmpty()
                )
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

    companion object {
        @Volatile
        var isForeground: Boolean = false
            private set
    }
}

@Composable
private fun ProfileForm(
    api: PhoneServiceClient?,
    initialName: String,
    initialPhone: String?,
    allowLocalDebug: Boolean,
    saveVerified: (String, PhoneSession) -> Unit,
    saveLocalDebug: (String, String) -> Unit
) {
    var name by rememberSaveable { mutableStateOf(initialName) }
    var phone by rememberSaveable { mutableStateOf(initialPhone.orEmpty()) }
    var code by remember { mutableStateOf("") }
    var invitation by remember { mutableStateOf("") }
    var challenge by remember { mutableStateOf<SmsChallenge?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var statusIsError by remember { mutableStateOf(false) }
    var nowMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    val scope = rememberCoroutineScope()
    val canonical = PhoneContacts.canonicalNumber(phone)
    val canResend = challenge?.let { SmsChallengePolicy.canResend(it, nowMillis) } ?: true

    Text("إنشاء حساب HF_Caller", style = MaterialTheme.typography.titleLarge)
    OutlinedTextField(
        value = name,
        onValueChange = { name = it.take(100) },
        label = { Text("الاسم") },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true
    )
    OutlinedTextField(
        value = phone,
        onValueChange = {
            phone = it.take(24)
            challenge = null
            code = ""
        },
        label = { Text("رقم الهاتف الدولي مع رمز الدولة، مثال +9627…") },
        enabled=initialPhone==null && !busy,
        modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
        singleLine = true
    )
    Text("سنستخدم الرقم لإرسال رمز SMS وإنشاء الحساب. لا تُرسل المحادثات أو الصور أو الصوت إلى خدمة التسجيل.")

    if (api == null) {
        Text("خدمة SMS غير مهيأة. يلزم إعداد عنوان HTTPS للخدمة ومزوّد التحقق قبل التسجيل الموثّق.")
        if (allowLocalDebug) {
            Button(
                enabled = name.isNotBlank() && canonical != null && !busy,
                onClick = { canonical?.let { saveLocalDebug(name.trim(), it) } }
            ) {
                Text("متابعة محليًا (اختبار غير موثّق)")
            }
        }
    } else {
        OutlinedTextField(
            value = invitation,
            onValueChange = { invitation = it.take(43) },
            label = { Text("رمز الدعوة (للتسجيل لأول مرة)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
            enabled = !busy
        )
        Text("الأعضاء الحاليون يتركون الدعوة فارغة. يحتاج العضو الجديد إلى موافقة المدير بعد التحقق.")
        Button(
            enabled = name.isNotBlank() && canonical != null && !busy && canResend &&
                InvitationPolicy.isValid(invitation.takeIf { it.isNotBlank() }),
            onClick = {
                val number = canonical ?: return@Button
                busy = true
                status = ""
                statusIsError = false
                code = ""
                scope.launch {
                    try {
                        challenge = api.startSmsVerification(number)
                        nowMillis = System.currentTimeMillis()
                        status = "أُرسل رمز التحقق. أدخله قبل انتهاء صلاحيته."
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        status = failure.message ?: "تعذّر إرسال رمز SMS."
                        statusIsError = true
                    } finally {
                        busy = false
                    }
                }
            }
        ) {
            Text(
                when {
                    busy -> "يرجى الانتظار…"
                    challenge != null -> "إعادة إرسال الرمز"
                    else -> "إرسال رمز SMS"
                }
            )
        }
        challenge?.let { current ->
            LaunchedEffect(current.id) {
                while (true) {
                    nowMillis = System.currentTimeMillis()
                    delay(1000)
                }
            }
            val secondsRemaining = ((current.expiresAtMillis - nowMillis).coerceAtLeast(0) + 999) / 1000
            val resendSeconds = ((current.resendAfterMillis - nowMillis).coerceAtLeast(0) + 999) / 1000
            val challengeValid = SmsChallengePolicy.canVerify(current, nowMillis)
            OutlinedTextField(
                value = code,
                onValueChange = { code = it.filter { c -> c in '0'..'9' }.take(6) },
                label = { Text("رمز التحقق") },
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                singleLine = true
            )
            Text(
                if (secondsRemaining > 0) "تنتهي صلاحية الرمز بعد $secondsRemaining ثانية."
                else "انتهت صلاحية الرمز. أعد إرساله للمتابعة."
            )
            if (resendSeconds > 0) Text("يمكن إعادة الإرسال بعد $resendSeconds ثانية.")
            Button(
                enabled = !busy && challengeValid &&
                    code.matches(Regex("[0-9]{6}")) && canonical == current.phoneNumber &&
                    InvitationPolicy.isValid(invitation.takeIf { it.isNotBlank() }),
                onClick = {
                    busy = true
                    status = ""
                    statusIsError = false
                    scope.launch {
                        try {
                            when (val verified = api.verifySms(current, code, name.trim(),
                                invitation.takeIf { it.isNotBlank() })) {
                                is VerificationResult.Active -> {
                                    invitation = ""
                                    code = ""
                                    saveVerified(name.trim(), verified.session)
                                }
                                is VerificationResult.Pending -> {
                                    invitation = ""
                                    code = ""
                                    challenge = null
                                    status = "تم التحقق من رقمك وإرسال طلب العضوية. بعد موافقة المدير، اطلب رمز تحقق جديدًا دون دعوة."
                                }
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            status = failure.message ?: "رمز التحقق غير صالح أو انتهت صلاحيته."
                            statusIsError = true
                        } finally {
                            busy = false
                        }
                    }
                }
            ) {
                Text(if (busy) "جارٍ التحقق…" else "تأكيد الرمز وإنشاء الحساب")
            }
        }
    }
    if (status.isNotBlank()) {
        Text(
            status,
            color = if (statusIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun ContactRow(
    contact: PhoneContact,
    peer: Peer?,
    invite: () -> Unit,
    pair: () -> Unit,
    select: (Peer) -> Unit,
    call: () -> Unit,
    discover: () -> Unit,
    lookupEnabled: Boolean,
    lookupBusy: Boolean,
    lookupStatus: String
) {
    Column(modifier = Modifier.fillMaxWidth()) {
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
                Column(horizontalAlignment = Alignment.End) {
                    Row {
                        TextButton(onClick = discover, enabled = lookupEnabled) {
                            Text(if (lookupBusy) "بحث…" else "اكتشاف")
                        }
                        TextButton(onClick = pair) { Text("ربط يدوي") }
                    }
                    TextButton(onClick = invite) { Text("دعوة") }
                }
            } else {
                Row {
                    TextButton(onClick = { select(peer) }) { Text("رسالة") }
                    TextButton(onClick = call) { Text("اتصال") }
                }
            }
        }
        if (lookupStatus.isNotBlank()) {
            Text(lookupStatus, style = MaterialTheme.typography.bodySmall)
        }
    }
}
