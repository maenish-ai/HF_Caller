package com.hfcaller

import android.Manifest
import android.content.ContentResolver
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface

@Composable
internal fun CallerHome(
    name: String,
    ownNumber: String,
    pin: String,
    connection: DirectConnection,
    store: ChatStore,
    identity: PeerIdentity,
    groups: GroupStore,
    files: LargeFileRuntime,
    share: (String) -> Unit,
    contacts: @Composable (List<Peer>, (Peer) -> Unit, (String) -> Unit) -> Unit
) {
    val scope = rememberCoroutineScope()
    val draftMutex = remember { Mutex() }
    val context = LocalContext.current
    val updates by connection.updates.collectAsState()
    val listenerAvailable by connection.available.collectAsState()
    val network by connection.networkObservation.collectAsState()
    val callActive by connection.callActive.collectAsState()
    val videoActive by connection.videoActive.collectAsState()
    val audioRoute by connection.audioRoute.collectAsState()
    val callQuality by connection.callQuality.collectAsState()
    val microphoneMuted by connection.microphoneMuted.collectAsState()
    val incoming by connection.incoming.collectAsState()
    val incomingGroup by connection.incomingGroup.collectAsState()
    val conference by connection.conference.collectAsState()
    val connectionStatus by connection.status.collectAsState()
    var peers by remember { mutableStateOf(emptyList<Peer>()) }
    var selectedNumber by rememberSaveable { mutableStateOf<String?>(null) }
    var pairingNumber by rememberSaveable { mutableStateOf<String?>(null) }
    var showingCode by rememberSaveable { mutableStateOf(false) }
    var showingGroups by rememberSaveable { mutableStateOf(false) }
    var showingConversations by rememberSaveable { mutableStateOf(false) }
    var showingCalls by rememberSaveable { mutableStateOf(false) }
    var showingStorage by rememberSaveable { mutableStateOf(false) }
    var galleryPin by rememberSaveable { mutableStateOf<String?>(null) }
    var filePanelPin by rememberSaveable { mutableStateOf<String?>(null) }
    var error by rememberSaveable { mutableStateOf("") }
    val selected = peers.firstOrNull { it.number == selectedNumber }
    var imagePeer by rememberSaveable { mutableStateOf<String?>(null) }
    val importImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val target = imagePeer
        imagePeer = null
        if (uri != null && target != null) scope.launch {
            try {
                val peer = withContext(Dispatchers.IO) {
                    val bytes = loadImage(context.contentResolver, uri)
                    store.queueForLinkedPin(target, DirectConnection.IMAGE, bytes)
                }
                connection.refresh()
                connection.send(peer)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "تعذّر قراءة الصورة أو حفظها للجهة المختارة."
            }
        }
    }
    var filePeer by rememberSaveable { mutableStateOf<String?>(null) }
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val target = filePeer
        filePeer = null
        if (uri != null && target != null) scope.launch {
            try {
                val peer = withContext(Dispatchers.IO) {
                    val envelope = loadAttachment(context.contentResolver, uri)
                    store.queueForLinkedPin(target, DirectConnection.FILE, envelope)
                }
                connection.refresh()
                connection.send(peer)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "تعذّر قراءة الملف. الحد الحالي 512 كيلوبايت."
            }
        }
    }
    val microphone = Manifest.permission.RECORD_AUDIO
    // Do not accept a later incoming request merely because a previous permission dialog returned.
    var pendingIncoming by remember { mutableStateOf<DirectConnection.IncomingCall?>(null) }
    var pendingOutgoingPin by rememberSaveable { mutableStateOf<String?>(null) }
    val acceptPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val request = pendingIncoming
        pendingIncoming = null
        if (request != null && connection.incoming.value === request) request.answer.complete(granted)
        if (!granted) error = "اسمح بالميكروفون لإجراء المكالمات."
    }
    val callPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val target = pendingOutgoingPin
        pendingOutgoingPin = null
        if (granted && target != null) scope.launch {
            val peer = withContext(Dispatchers.IO) { store.peers().firstOrNull { it.pin == target } }
            if (peer != null) connection.call(peer)
            else error = "لم تعد الجهة المختارة مرتبطة."
        } else if (!granted) error = "اسمح بالميكروفون لإجراء المكالمات."
    }

    // Camera permission is requested only by the explicit in-call capture control.
    val videoPermissions=arrayOf(microphone)
    fun videoGranted()=videoPermissions.all{context.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED}
    var pendingVideoPin by remember {mutableStateOf<String?>(null)}
    var pendingVideoRequest by remember {mutableStateOf<DirectConnection.IncomingCall?>(null)}
    val videoPermission=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){_ ->
        val target=pendingVideoPin;pendingVideoPin=null
        if(target!=null && videoGranted())scope.launch{
            val peer=withContext(Dispatchers.IO){store.peers().firstOrNull{it.pin==target}}
            if(peer!=null)connection.callVideo(peer)
        } else error="اسمح بالميكروفون لمكالمة الفيديو. يمكنك تشغيل الكاميرا لاحقاً."
    }
    val acceptVideoPermission=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){_ ->
        val request=pendingVideoRequest;pendingVideoRequest=null
        if(request!=null && connection.incoming.value===request)request.answer.complete(videoGranted())
    }

    var pendingGroupDial by remember {mutableStateOf<GroupCallOffer?>(null)}
    var pendingGroupAnswer by remember {mutableStateOf<DirectConnection.IncomingGroup?>(null)}
    fun groupGranted(video:Boolean)=if(video)videoGranted() else context.checkSelfPermission(microphone)==PackageManager.PERMISSION_GRANTED
    val groupPermission=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){
        val request=pendingGroupAnswer;val dial=pendingGroupDial
        pendingGroupAnswer=null;pendingGroupDial=null
        if(request!=null && connection.incomingGroup.value===request)request.answer.complete(groupGranted(request.offer.video))
        else if(dial!=null && groupGranted(dial.video))connection.callGroup(dial)
    }
    fun groupDial(roster:VerifiedGroupRoster,video:Boolean){
        val offer=runCatching{GroupCallProtocol.create(roster,identity.pin,video)}.getOrElse{
            error="لا تتوفر المكالمة لهذه المجموعة.";return
        }
        if(groupGranted(video))connection.callGroup(offer)
        else if(pendingGroupDial==null && pendingGroupAnswer==null){
            pendingGroupDial=offer
            try{groupPermission.launch(if(video)videoPermissions else arrayOf(microphone))}
            catch(_:Exception){pendingGroupDial=null;error="تعذّر طلب إذن المكالمة."}
        }
    }

    var bluetoothSession by remember {mutableStateOf<String?>(null)}
    val bluetoothPermission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->
        val requested=bluetoothSession;bluetoothSession=null
        if(granted && requested!=null && connection.callSession.value==requested)
            connection.chooseAudioRoute(AudioRouteChoice.BLUETOOTH)
    }
    fun dialPeer(peer:Peer,video:Boolean) {
        if(video) {
            if(videoGranted())connection.callVideo(peer)
            else if(pendingVideoPin==null){
                pendingVideoPin=peer.pin
                try{videoPermission.launch(videoPermissions)}
                catch(_:Exception){pendingVideoPin=null;error="تعذّر طلب إذن الفيديو."}
            }
        } else if(context.checkSelfPermission(microphone)==PackageManager.PERMISSION_GRANTED)connection.call(peer)
        else if(pendingOutgoingPin==null){
            pendingOutgoingPin=peer.pin
            try{callPermission.launch(microphone)}
            catch(_:Exception){pendingOutgoingPin=null;error="تعذّر طلب إذن الميكروفون."}
        }
    }

    LaunchedEffect(updates) {
        peers = withContext(Dispatchers.IO) { store.peers() }
    }
    LaunchedEffect(connection) {
        while (true) {
            connection.retryPending()
            delay(15_000)
        }
    }

    BackHandler(galleryPin!=null || showingStorage || filePanelPin != null || showingGroups || showingCalls || showingConversations || selected != null) {
        if(galleryPin!=null)galleryPin=null
        else if(showingStorage)showingStorage=false
        else if(filePanelPin!=null) filePanelPin=null
        else if(showingGroups) showingGroups=false
        else if(showingCalls) showingCalls=false
        else if(selected!=null) selectedNumber=null
        else showingConversations=false
    }
    if (listenerAvailable == false) Text(context.getString(R.string.network_listener_error))
    if(network==NetworkObservation.UNAVAILABLE)Text(context.getString(R.string.network_default_missing),style=MaterialTheme.typography.bodySmall)
    if (connectionStatus.isNotBlank()) Text(connectionStatus)
    if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
    if (callActive && incoming == null) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = connection::toggleMicrophoneMute) {
                Text(if (microphoneMuted) "إلغاء كتم الميكروفون" else "كتم الميكروفون")
            }
            TextButton(onClick = connection::endCall) { Text("إنهاء المكالمة") }
        }
        Row {
            TextButton(onClick={connection.chooseAudioRoute(AudioRouteChoice.DEFAULT)}){
                Text(if(audioRoute==AudioRouteChoice.DEFAULT)"✓ افتراضي" else "افتراضي")
            }
            TextButton(onClick={connection.chooseAudioRoute(AudioRouteChoice.SPEAKER)}){
                Text(if(audioRoute==AudioRouteChoice.SPEAKER)"✓ مكبر الصوت" else "مكبر الصوت")
            }
            if(android.os.Build.VERSION.SDK_INT>=31)TextButton(onClick={
                if(context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED)
                    connection.chooseAudioRoute(AudioRouteChoice.BLUETOOTH)
                else if(bluetoothSession==null){
                    bluetoothSession=connection.callSession.value
                    try{bluetoothPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)}
                    catch(_:Exception){bluetoothSession=null}
                }
            }){Text(if(audioRoute==AudioRouteChoice.BLUETOOTH)"✓ Bluetooth" else "Bluetooth")}
        }
        Text(when(callQuality){
            CallQuality.UNKNOWN->"جودة وصول الصوت: جارٍ القياس"
            CallQuality.STEADY->"وصول الصوت منتظم"
            CallQuality.DELAYED->"تأخر في وصول الصوت"
        },style=MaterialTheme.typography.labelSmall)
    }

    if(ScreenShareStatusPanel(connection))return

    incomingGroup?.let{request->
        AlertDialog(onDismissRequest={request.answer.complete(false)},
            title={Text(if(request.offer.video)"فيديو جماعي وارد" else "مكالمة جماعية واردة")},
            text={Text(request.peer.name+" · "+request.title)},
            confirmButton={Button(onClick={
                if(groupGranted(request.offer.video))request.answer.complete(true)
                else if(pendingGroupAnswer==null && pendingGroupDial==null){
                    pendingGroupAnswer=request
                    try{groupPermission.launch(if(request.offer.video)videoPermissions else arrayOf(microphone))}
                    catch(_:Exception){pendingGroupAnswer=null;request.answer.complete(false)}
                }
            }){Text("قبول")}},dismissButton={TextButton(onClick={request.answer.complete(false)}){Text("رفض")}})
    }
    val groupSession=conference
    if(groupSession!=null){
        GroupConferencePanel(groupSession,peers,connection::endCall)
        return
    }

    if(videoActive) {
        VideoCallPanel(connection)
        return
    }

    val filePanelPeer=peers.firstOrNull { it.pin==filePanelPin }
    if(galleryPin!=null){
        val peer=peers.firstOrNull{it.pin==galleryPin}
        if(peer==null)TextButton(onClick={galleryPin=null}){Text("رجوع")}
        else androidx.compose.runtime.key(peer.pin){MediaGalleryPanel(peer,store,updates,connection::refresh){galleryPin=null}}
    }else if(showingStorage){
        StorageOverviewPanel(store,files,updates){showingStorage=false}
    }else if(filePanelPin!=null) {
        if(filePanelPeer==null) {
            Text("الهاتف غير مرتبط.")
            TextButton(onClick={filePanelPin=null}) { Text("رجوع") }
        } else androidx.compose.runtime.key(filePanelPeer.pin) {
            LargeFilePanel(filePanelPeer,files,connection,updates) { filePanelPin=null }
        }
    } else if (showingGroups) {
        GroupPanel(identity,groups,peers,updates,connection,share,::groupDial) { showingGroups = false }
    } else if(showingCalls) {
        CallHistoryPanel(store,peers,updates,connection.supportsVideo,::dialPeer){showingCalls=false}
    } else if (selected == null && showingConversations) {
        ConversationListPanel(peers,store,updates,{ selectedNumber=it.number }) { showingConversations=false }
    } else if (selected == null) {
        Row{
            TextButton(onClick={showingConversations=true}) { Text("المحادثات") }
            TextButton(onClick={showingCalls=true}) { Text("سجل المكالمات") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { showingGroups = true }) { Text("المجموعات") }
            TextButton(onClick = { showingCode = true }) { Text("رمز هاتفي") }
            TextButton(onClick = { pairingNumber = "" }) { Text("ربط هاتف") }
        }
        TextButton(onClick={showingStorage=true}){Text("إدارة التخزين")}
        BackupActions(store,pin,connection::refresh)
        contacts(peers, { selectedNumber = it.number }, { pairingNumber = it })
    } else {
        Row{
            TextButton(onClick={filePanelPin=selected.pin}) { Text("الملفات الكبيرة") }
            TextButton(onClick={galleryPin=selected.pin}){Text("وسائط المحادثة")}
        }
        ChatScreen(
            peer = selected,
            updates = updates,
            store = store,
            peers = peers,
            refresh = connection::refresh,
            localPin=pin,
            sendSignals={connection.sendSignals(selected.pin)},
            requestExpiry=connection::requestSharedExpiry,
            typing=connection.typingUntil,
            sendTyping={connection.sendTyping(selected.pin)},
            mutate = { message,action,text ->
                withContext(Dispatchers.IO){store.queueMutation(message,pin,action,text)}
                connection.refresh()
                connection.sendMutations(message.peer)
            },
            forward = { message,target ->
                val peer=withContext(Dispatchers.IO){store.forwardLocal(message,target)}
                connection.refresh()
                connection.send(peer)
            },
            back = { selectedNumber = null },
            updateAddress = { pairingNumber = selected.number },
            addImage = {
                if (imagePeer == null) {
                    imagePeer = selected.pin
                    try { importImage.launch("image/*") }
                    catch (_: Exception) { imagePeer = null; error = "تعذّر فتح اختيار الصور." }
                }
            },
            addFile = {
                if (filePeer == null) {
                    filePeer = selected.pin
                    try { importFile.launch("*/*") }
                    catch (_: Exception) { filePeer = null; error = "تعذّر فتح اختيار الملفات." }
                }
            },
            voiceAllowed = !callActive && incoming == null && incomingGroup == null,
            sendVoice = { envelope ->
                val peer = withContext(Dispatchers.IO) {
                    store.queueForLinkedPin(selected.pin, DirectConnection.FILE, envelope)
                }
                connection.refresh()
                connection.send(peer)
            },
            call={dialPeer(selected,false)},
            callVideo={dialPeer(selected,true)},
            videoSupported=connection.supportsVideo,
            screenShareControl={writable->ScreenShareButton(connection,selected,writable)},
            loadDraft = {
                draftMutex.withLock { withContext(Dispatchers.IO) { store.draft(selected.pin) } }
            },
            saveDraft = { body ->
                scope.launch {
                    try {
                        draftMutex.withLock { withContext(Dispatchers.IO) { store.saveDraft(selected.pin, body) } }
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        error = "تعذّر حفظ المسودة."
                    }
                }
            },
            send = { body,reply ->
                try {
                    draftMutex.withLock { withContext(Dispatchers.IO) { store.queueDraft(selected, body,pin,reply) } }
                    connection.refresh()
                    connection.send(selected)
                    true
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    error = "تعذّر حفظ الرسالة."
                    false
                }
            },
            unlink = {
                scope.launch {
                    withContext(Dispatchers.IO) { store.unlink(selected.number) }
                    selectedNumber = null
                    connection.refresh()
                }
            }
        )
    }

    if (showingCode) {
        var host by rememberSaveable { mutableStateOf("") }
        LaunchedEffect(Unit) {
            if (host.isBlank()) host = withContext(Dispatchers.IO) {
                runCatching {
                    NetworkInterface.getNetworkInterfaces().toList().asSequence()
                        .filter { it.isUp && !it.isLoopback }
                        .flatMap { it.inetAddresses.toList().asSequence() }
                        .filterIsInstance<Inet4Address>().firstOrNull()?.hostAddress
                }.getOrNull().orEmpty()
            }
        }
        val validHost = runCatching { Peer.validatedHost(host) }.getOrNull()
        AlertDialog(
            onDismissRequest = { showingCode = false },
            title = { Text("مشاركة رمز الهاتف") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("بادل الرمز مع الشخص عبر وسيلة تثق بها. على شبكة مشتركة استخدم عنوان الشبكة المحلية. من خارجها يلزم عنوان يمكن الوصول إليه.")
                    OutlinedTextField(host, { host = it }, label = { Text("عنوان الهاتف") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(enabled = validHost != null, onClick = {
                    validHost?.let { share(Peer(name, ownNumber, it, pin).invitation()) }
                }) { Text("مشاركة") }
            },
            dismissButton = { TextButton(onClick = { showingCode = false }) { Text("إغلاق") } }
        )
    }

    pairingNumber?.let { expected ->
        var code by rememberSaveable { mutableStateOf("") }
        val candidate = remember(code, expected) {
            runCatching { Peer.parse(code) }.getOrNull()
                ?.takeIf { it.pin != pin && it.number != ownNumber && (expected.isEmpty() || it.number == expected) }
        }
        AlertDialog(
            onDismissRequest = { pairingNumber = null },
            title = { Text("ربط هاتف آخر") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("الصق الرمز الذي وصلك من الشخص مباشرة. عليه أن يضيف رمز هاتفك أيضًا.")
                    OutlinedTextField(code, { code = it.take(4096) }, label = { Text("رمز الربط") }, maxLines = 3)
                    if (candidate != null) Text("${candidate.name} · ${candidate.number}")
                    else if (code.isNotBlank()) Text("الرمز غير صالح أو لا يطابق جهة الاتصال.")
                }
            },
            confirmButton = {
                Button(enabled = candidate != null, onClick = {
                    val peer = candidate ?: return@Button
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { store.pair(peer) }
                            connection.refresh()
                            pairingNumber = null
                            selectedNumber = peer.number
                        } catch (_: Exception) {
                            error = "تعذّر حفظ الربط. لإعادة ربط رقم بهاتف جديد، ألغِ الربط السابق أولًا."
                            pairingNumber = null
                        }
                    }
                }) { Text("تأكيد الربط") }
            },
            dismissButton = { TextButton(onClick = { pairingNumber = null }) { Text("إلغاء") } }
        )
    }

    incoming?.let { request ->
        AlertDialog(
            onDismissRequest = { request.answer.complete(false) },
            title = { Text(if(request.video)"مكالمة فيديو واردة" else "مكالمة واردة") },
            text = { Text(request.peer.name) },
            confirmButton = {
                Button(onClick = {
                    if(request.video) {
                        if(videoGranted())request.answer.complete(true)
                        else if(pendingVideoRequest==null) {
                            pendingVideoRequest=request
                            try{acceptVideoPermission.launch(videoPermissions)}
                            catch(_:Exception){pendingVideoRequest=null;request.answer.complete(false)}
                        }
                    } else if (context.checkSelfPermission(microphone) == PackageManager.PERMISSION_GRANTED) request.answer.complete(true)
                    else if (pendingIncoming == null) {
                        pendingIncoming = request
                        try { acceptPermission.launch(microphone) }
                        catch (_: Exception) { pendingIncoming = null; request.answer.complete(false) }
                    }
                }) { Text("قبول") }
            },
            dismissButton = { TextButton(onClick = { request.answer.complete(false) }) { Text("رفض") } }
        )
    }
}

@Composable
private fun ChatScreen(
    peer: Peer, updates: Int, store: ChatStore, peers: List<Peer>,
    refresh: () -> Unit, localPin:String,sendSignals:()->Unit,
    requestExpiry:suspend (Message,Int)->Boolean,
    typing:kotlinx.coroutines.flow.StateFlow<Map<String,Long>>,sendTyping:()->Unit,mutate: suspend (Message,Int,String)->Unit,
    forward: suspend (Message,String)->Unit, back: () -> Unit,
    updateAddress: () -> Unit, addImage: () -> Unit, addFile: () -> Unit,
    voiceAllowed: Boolean, sendVoice: suspend (ByteArray) -> Unit, call: () -> Unit,
    callVideo:()->Unit,videoSupported:Boolean,
    screenShareControl:@Composable (Boolean)->Unit,
    loadDraft: suspend () -> String, saveDraft: (String) -> Unit,
    send: suspend (String,Message?) -> Boolean, unlink: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var exportAttachment by remember(peer.pin) { mutableStateOf<AttachmentCodec.Attachment?>(null) }
    var exportError by remember(peer.pin) { mutableStateOf("") }
    var playingVoice by remember(peer.pin) { mutableStateOf<AttachmentCodec.Attachment?>(null) }
    LaunchedEffect(voiceAllowed) { if (!voiceAllowed) playingVoice = null }
    playingVoice?.let { attachment ->
        if (voiceAllowed) VoicePlaybackDialog(attachment) { playingVoice = null }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val attachment = exportAttachment
        exportAttachment = null
        if (uri != null && attachment != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(attachment.bytes) }
                }
                exportError = ""
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                exportError = "تعذّر حفظ الملف."
            }
        }
    }
    var localPreferences by remember(peer.pin) { mutableStateOf<ChatPreferences?>(null) }
    var selectedAction by remember(peer.pin) { mutableStateOf<Message?>(null) }
    var editingMessage by remember(peer.pin) { mutableStateOf<Message?>(null) }
    var editText by remember(peer.pin) { mutableStateOf("") }
    var deleteEverywhere by remember(peer.pin) { mutableStateOf<Message?>(null) }
    var expiryMessage by remember(peer.pin){mutableStateOf<Message?>(null)}
    var expiryBusy by remember(peer.pin){mutableStateOf(false)}
    var expiryStatus by remember(peer.pin){mutableStateOf("")}
    var forwardMessage by remember(peer.pin) { mutableStateOf<Message?>(null) }
    var actionError by remember(peer.pin) { mutableStateOf("") }
    LaunchedEffect(peer.pin,updates) {
        localPreferences=withContext(Dispatchers.IO) { store.preferences(peer.pin) }
    }
    val writable=localPreferences?.blocked==false
    var messages by remember(peer.pin) { mutableStateOf(emptyList<Message>()) }
    var replyTo by remember(peer.pin){mutableStateOf<Message?>(null)}
    var replyPreviews by remember(peer.pin){mutableStateOf(emptyMap<Pair<Boolean,String>,Message?>())}
    var receiptOptIn by remember(peer.pin){mutableStateOf(false)}
    var typingOptIn by remember(peer.pin){mutableStateOf(false)}
    var retention by remember(peer.pin){mutableStateOf(0)}
    var retentionDialog by remember(peer.pin){mutableStateOf(false)}
    val typingEntries by typing.collectAsState()
    val until=typingEntries[peer.pin]?:0L
    var typingVisible by remember(peer.pin){mutableStateOf(false)}
    LaunchedEffect(until){
        val remaining=(until-android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        typingVisible=remaining>0
        if(remaining>0){delay(remaining);typingVisible=false}
    }
    LaunchedEffect(peer.pin,updates){
        try{
            val data=withContext(Dispatchers.IO){store.typingEnabled(peer.pin) to store.retentionDays(peer.pin)}
            typingOptIn=data.first;retention=data.second
        }catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
        catch(_:Exception){actionError="تعذّر تحميل إعدادات الخصوصية."}
    }
    var pinned by remember(peer.pin){mutableStateOf<Message?>(null)}
    var signalRows by remember(peer.pin){mutableStateOf(emptyMap<Pair<Boolean,String>,List<Pair<String,MessageSignal>>>())}
    LaunchedEffect(peer.pin,updates,messages){
        try{
            val data=withContext(Dispatchers.IO){
                val rows=messages.associate{(it.outgoing to it.id) to store.signals(it,localPin)}
                Triple(store.readReceiptsEnabled(peer.pin),store.pinnedMessage(peer.pin),rows) to
                    messages.associate{(it.outgoing to it.id) to store.replyTarget(it,localPin)}
            }
            receiptOptIn=data.first.first;pinned=data.first.second;signalRows=data.first.third
            replyPreviews=data.second
        }catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
        catch(_:Exception){actionError="تعذّر تحميل بيانات الرسالة."}
    }
    fun changeSignal(action:()->Unit){
        scope.launch{
            try{withContext(Dispatchers.IO){action()};refresh();sendSignals()}
            catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
            catch(_:Exception){actionError="تعذّر حفظ الإجراء."}
        }
    }
    var draft by remember(peer.pin) { mutableStateOf("") }
    var draftLoaded by remember(peer.pin) { mutableStateOf(false) }
    var draftError by remember(peer.pin) { mutableStateOf(false) }
    var sending by remember(peer.pin) { mutableStateOf(false) }
    LaunchedEffect(peer.pin) {
        try {
            draft = loadDraft()
            draftLoaded = true
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            draftError = true
        }
    }
    var confirmUnlink by rememberSaveable { mutableStateOf(false) }
    var searchVisible by rememberSaveable(peer.pin) { mutableStateOf(false) }
    var searchTerm by rememberSaveable(peer.pin) { mutableStateOf("") }
    var pages by remember(peer.pin) { mutableStateOf(emptyList<MessageCursor>()) }
    var loading by remember(peer.pin) { mutableStateOf(true) }
    var historyError by remember(peer.pin) { mutableStateOf(false) }
    var autoExpiryRows by remember(peer.pin){mutableStateOf(emptyMap<String,AutoExpiryStatus>())}
    LaunchedEffect(peer.pin,updates,messages){
        autoExpiryRows=emptyMap()
        try {
            autoExpiryRows=withContext(Dispatchers.IO){
                messages.filter{it.outgoing && !it.historical}.mapNotNull{message->
                    store.autoExpiryStatus(peer.pin,message.id)?.let{message.id to it}
                }.toMap()
            }
        }catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
        catch(_:Exception){autoExpiryRows=emptyMap()}
    }
    val searching = searchVisible && searchTerm.isNotBlank()
    LaunchedEffect(peer.pin, updates, searching, searchTerm, pages) {
        loading = true
        historyError = false
        try {
            if (searching) delay(200)
            val anchor = pages.lastOrNull()
            messages = withContext(Dispatchers.IO) {
                when {
                    searching -> store.searchMessages(peer.pin, searchTerm)
                    anchor != null -> store.messagesBefore(peer.pin, anchor)
                    else -> store.messages(peer.pin)
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            messages = emptyList()
            historyError = true
        } finally {
            loading = false
        }
    }
    Row {
        TextButton(onClick = back) { Text("رجوع") }
        TextButton(enabled=writable,onClick = call) { Text("اتصال صوتي") }
        if(videoSupported)TextButton(enabled=writable,onClick=callVideo){Text("فيديو")}
        TextButton(onClick = updateAddress) { Text("تحديث الربط") }
    }
    Text(peer.name, style = MaterialTheme.typography.titleLarge)
    screenShareControl(writable)
    if(typingVisible && writable)Text("يكتب الآن…",style=MaterialTheme.typography.labelSmall)
    MessageMuteControl(peer.pin, store)
    ConversationControls(peer.pin,localPreferences,store,refresh)
    TextButton(onClick={changeSignal{store.setTyping(peer.pin,!typingOptIn)}}){
        Text(if(typingOptIn)"إيقاف إظهار الكتابة للطرف الآخر" else "إظهار الكتابة للطرف الآخر")
    }
    TextButton(onClick={retentionDialog=true}){Text(if(retention==0)"الحذف المحلي التلقائي: متوقف" else "الحذف المحلي بعد $retention يوم")}
    SharedExpiryConsentControl(peer.pin,store,updates,writable,refresh)
    AutoExpiryControl(peer.pin,store,updates,writable,refresh)
    if(expiryStatus.isNotEmpty())Text(expiryStatus)
    if(retentionDialog)AlertDialog(onDismissRequest={retentionDialog=false},title={Text("مدة الاحتفاظ المحلي")},
        text={Column{
            Text("يُطبّق على الرسائل الجديدة فقط، بعد الاستلام أو التسليم. إيقافه يلغي الحذف المجدول. لا يحذف نسخ الطرف الآخر أو النسخ الاحتياطية السابقة، ويعمل حين يكون التطبيق نشطاً.")
            listOf(0,1,7,30).forEach{days->
                TextButton(onClick={retentionDialog=false;changeSignal{store.setRetentionDays(peer.pin,days)}}){
                    Text(if(days==0)"إيقاف" else "$days يوم")
                }
            }
        }},confirmButton={TextButton(onClick={retentionDialog=false}){Text("إغلاق")}})
    TextButton(onClick={changeSignal{store.setReadReceipts(peer.pin,!receiptOptIn)}}){
        Text(if(receiptOptIn)"إيقاف إيصالات القراءة" else "تفعيل إيصالات القراءة")
    }
    if(receiptOptIn && writable)TextButton(onClick={
        val visible=messages.filter{!it.outgoing&&!it.historical}
        changeSignal{visible.forEach{store.queueSignal(it,localPin,MessageSignalCodec.READ)};store.markRead(peer.pin)}
    }){Text("إرسال إيصال قراءة للرسائل المعروضة")}
    pinned?.let{message->
        Row{
            Text("مثبّت: "+if(message.kind==DirectConnection.TEXT)message.bytes.toString(Charsets.UTF_8).take(100) else "وسائط")
            TextButton(onClick={changeSignal{store.unpinMessage(peer.pin)}}){Text("إلغاء التثبيت")}
        }
    }
    if(actionError.isNotBlank()) Text(actionError,color=MaterialTheme.colorScheme.error)
    TextButton(onClick = {
        searchVisible = !searchVisible
        searchTerm = ""
        pages = emptyList()
    }) { Text(if (searchVisible) "إغلاق البحث" else "بحث في المحادثة") }
    if (searchVisible) {
        OutlinedTextField(
            searchTerm, { searchTerm = it.take(200) },
            label = { Text("ابحث في نص الرسائل") },
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
    }
    if (loading) Text("جارٍ تحميل الرسائل…")
    else if (historyError) Text("تعذّر تحميل الرسائل.", color = MaterialTheme.colorScheme.error)
    else if (messages.isEmpty()) Text(if (searching) "لا توجد نتائج." else "لا توجد رسائل في هذه الصفحة.")
    else if (searching && messages.size == 50) Text("أحدث 50 نتيجة. استخدم كلمات أدق لعرض نتائج أخرى.")
    if (!searching) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
                enabled = !loading && messages.size == 30,
                onClick = { messages.firstOrNull()?.let { pages = pages + MessageCursor(it) } }
            ) { Text("رسائل أقدم") }
            TextButton(
                enabled = !loading && pages.isNotEmpty(),
                onClick = { pages = pages.dropLast(1) }
            ) { Text("رسائل أحدث") }
            if (pages.isNotEmpty()) TextButton(onClick = { pages = emptyList() }) { Text("الأخيرة") }
        }
    }
    LazyColumn(Modifier.heightIn(max = 340.dp), reverseLayout = true) {
        items(if (loading) emptyList() else messages.asReversed(), key = { "${it.outgoing}-${it.id}" }) { message ->
            Column {
                Text(if (message.outgoing) "أنت" else peer.name, style = MaterialTheme.typography.labelSmall)
                val replySignals=signalRows[message.outgoing to message.id].orEmpty()
                if(replySignals.any{it.second.kind==MessageSignalCodec.REPLY}){
                    val target=replyPreviews[message.outgoing to message.id]
                    Text("رد على: "+(target?.let{if(it.kind==DirectConnection.TEXT)it.bytes.toString(Charsets.UTF_8).take(100)else "وسائط"}
                        ?:"رسالة غير متوفرة"),style=MaterialTheme.typography.labelSmall)
                }
                if (message.kind == DirectConnection.TEXT) Text(String(message.bytes, Charsets.UTF_8))
                else if (message.kind == DirectConnection.FILE) {
                    val attachment = remember(message.id) { runCatching { AttachmentCodec.decode(message.bytes) }.getOrNull() }
                    if (attachment != null) {
                        Text("${attachment.name} · ${attachment.bytes.size} B")
                        if (VoiceNotePolicy.isVoiceNote(attachment)) {
                            TextButton(enabled = voiceAllowed && playingVoice == null,
                                onClick = { playingVoice = attachment }) { Text("تشغيل الرسالة الصوتية") }
                        }
                        TextButton(enabled = exportAttachment == null, onClick = {
                            exportAttachment = attachment
                            export.launch(attachment.name)
                        }) { Text("حفظ الملف") }
                    } else Text("الملف غير صالح.")
                } else {
                    val image = remember(message.id) { safeBitmap(message.bytes) }
                    if (image != null) Image(image.asImageBitmap(), "صورة", Modifier.heightIn(max = 180.dp))
                    else Text("تعذّر عرض الصورة.")
                }
                if(message.historical)Text("سجل مستعاد من هاتف آخر",style=MaterialTheme.typography.labelSmall)
                else if (message.outgoing) Text(if (message.delivered) "تم التسليم" else "بانتظار التسليم", style = MaterialTheme.typography.labelSmall)
                autoExpiryRows[message.id]?.takeIf{message.outgoing && !message.historical}?.let{AutoExpiryLabel(it)}
                val signals=signalRows[message.outgoing to message.id].orEmpty()
                val reactions=signals.filter{it.second.kind==MessageSignalCodec.REACTION && it.second.value.isNotEmpty()}
                if(reactions.isNotEmpty())Text(reactions.joinToString(" "){it.second.value})
                if(message.outgoing && signals.any{it.first==peer.pin && it.second.kind==MessageSignalCodec.READ})
                    Text("تمت القراءة",style=MaterialTheme.typography.labelSmall)
                if(message.edited)Text(if(message.mutationPending)"تعديل بانتظار التسليم" else "معدّلة",
                    style=MaterialTheme.typography.labelSmall)
                TextButton(onClick={selectedAction=message}) { Text("خيارات") }
            }
        }
    }
    if (voiceAllowed && writable && playingVoice == null) {
        androidx.compose.runtime.key(peer.pin) {
            VoiceNotePanel(sendVoice)
        }
    }
    if (exportError.isNotBlank()) Text(exportError, color = MaterialTheme.colorScheme.error)
    if (draftError) Text("تعذّر تحميل المسودة. افتح المحادثة مجددًا.", color = MaterialTheme.colorScheme.error)
    replyTo?.let{target->
        Row{
            Text("رد على: "+(if(target.kind==DirectConnection.TEXT)target.bytes.toString(Charsets.UTF_8).take(80)else "وسائط"))
            TextButton(onClick={replyTo=null}){Text("إلغاء")}
        }
    }
    OutlinedTextField(
        draft, {
            val next = it.take(4000)
            draft = next
            saveDraft(next)
            if(typingOptIn && next.isNotBlank())sendTyping()
        }, modifier = Modifier.fillMaxWidth(),
        enabled = draftLoaded && !sending && writable,
        label = { Text("اكتب رسالة") }, maxLines = 3
    )
    Row {
        Button(enabled = draftLoaded && draft.isNotBlank() && !sending && writable, onClick = {
            val body = draft
            sending = true
            scope.launch {
                try {
                    if (send(body,replyTo)){draft="";replyTo=null}
                } finally {
                    sending = false
                }
            }
        }) { Text("إرسال") }
        TextButton(enabled=writable,onClick = addImage) { Text("إرسال صورة") }
        TextButton(enabled=writable,onClick = addFile) { Text("ملف") }
        TextButton(onClick = { confirmUnlink = true }) { Text("إلغاء الربط") }
    }
    selectedAction?.let { message ->
        AlertDialog(onDismissRequest={selectedAction=null},title={Text("خيارات الرسالة")},text={
            Column {
                TextButton(onClick={selectedAction=null;changeSignal{store.pinMessage(message)}}){Text("تثبيت الرسالة محلياً")}
                if(writable && !message.historical){
                    Row{
                        MessageSignalCodec.reactions.drop(1).take(3).forEach{emoji->
                            TextButton(onClick={selectedAction=null;changeSignal{
                                store.queueSignal(message,localPin,MessageSignalCodec.REACTION,emoji)
                            }}){Text(emoji)}
                        }
                    }
                    TextButton(onClick={selectedAction=null;changeSignal{
                        store.queueSignal(message,localPin,MessageSignalCodec.REACTION,"")
                    }}){Text("إزالة تفاعلي")}
                }
                if(writable && !message.historical)TextButton(onClick={replyTo=message;selectedAction=null}){Text("رد على الرسالة")}
                if(message.outgoing && message.delivered && !message.historical && !message.mutationPending && writable) {
                    if(message.kind==DirectConnection.TEXT)TextButton(onClick={
                        editingMessage=message;editText=message.bytes.toString(Charsets.UTF_8);selectedAction=null
                    }){Text("تعديل الرسالة")}
                    TextButton(onClick={deleteEverywhere=message;selectedAction=null}){Text("طلب الحذف لدى الطرفين")}
                    TextButton(enabled=!expiryBusy,onClick={expiryMessage=message;selectedAction=null}){
                        Text(context.getString(R.string.shared_expiry_request))
                    }
                }
                TextButton(onClick={forwardMessage=message;selectedAction=null}) {Text("إعادة توجيه")}
                TextButton(onClick={
                    selectedAction=null
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO){store.deleteLocal(message)}
                            pages=emptyList();refresh()
                        } catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
                        catch(_:Exception){actionError="تعذّر حذف الرسالة محلياً."}
                    }
                }) {Text("حذف لديّ فقط")}
                Text("الحذف المحلي لا يمحو نسخة الطرف الآخر أو النسخ الاحتياطية القديمة.")
            }
        },confirmButton={TextButton(onClick={selectedAction=null}){Text("إغلاق")}})
    }
    expiryMessage?.let{message->
        androidx.compose.runtime.key(message.id){
            SharedExpiryRequestDialog(onDismiss={expiryMessage=null},onRequest={days->
                expiryMessage=null
                if(!expiryBusy && writable){
                    expiryBusy=true;expiryStatus=context.getString(R.string.shared_expiry_sending)
                    scope.launch{
                        try{
                            expiryStatus=context.getString(if(requestExpiry(message,days))
                                R.string.shared_expiry_accepted else R.string.shared_expiry_declined)
                        }catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
                        catch(_:Exception){expiryStatus=context.getString(R.string.shared_expiry_uncertain)}
                        finally{expiryBusy=false}
                    }
                }
            })
        }
    }
    editingMessage?.let { message ->
        AlertDialog(onDismissRequest={editingMessage=null},title={Text("تعديل الرسالة")},text={
            OutlinedTextField(editText,{editText=it.take(4000)},label={Text("النص الجديد")},maxLines=4)
        },confirmButton={TextButton(enabled=editText.isNotBlank(),onClick={
            val text=editText;editingMessage=null
            scope.launch {
                try{mutate(message,MessageMutation.EDIT,text)}
                catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
                catch(_:Exception){actionError="تعذّر تعديل الرسالة."}
            }
        }){Text("حفظ")}},dismissButton={TextButton(onClick={editingMessage=null}){Text("إلغاء")}})
    }
    deleteEverywhere?.let { message ->
        AlertDialog(onDismissRequest={deleteEverywhere=null},title={Text("طلب الحذف لدى الطرفين؟")},
            text={Text("يُحذف النص أو الملف محلياً ويُرسل طلب موثّق للهاتف الآخر. قد يبقى الطلب معلّقاً؛ لا يمكن محو الصور المحفوظة أو النسخ الاحتياطية السابقة عن بُعد.")},
            confirmButton={TextButton(onClick={
                deleteEverywhere=null
                scope.launch {
                    try{mutate(message,MessageMutation.DELETE,"");pages=emptyList()}
                    catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
                    catch(_:Exception){actionError="تعذّر حفظ طلب الحذف."}
                }
            }){Text("حذف وإرسال الطلب")}},dismissButton={TextButton(onClick={deleteEverywhere=null}){Text("إلغاء")}})
    }
    forwardMessage?.let { message ->
        AlertDialog(onDismissRequest={forwardMessage=null},title={Text("اختر مستلم إعادة التوجيه")},text={
            LazyColumn(Modifier.heightIn(max=280.dp)) {
                items(peers,key={it.pin}) { target ->
                    TextButton(onClick={
                        forwardMessage=null
                        scope.launch {
                            try { forward(message,target.pin) }
                            catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
                            catch(_:Exception){actionError="تعذّر إعادة التوجيه للجهة المختارة."}
                        }
                    }){Text(target.name)}
                }
            }
        },confirmButton={TextButton(onClick={forwardMessage=null}){Text("إلغاء")}})
    }
    if (confirmUnlink) AlertDialog(
        onDismissRequest = { confirmUnlink = false },
        title = { Text("إلغاء ربط الهاتف؟") },
        text = { Text("يلزم تبادل رموز الربط مجددًا قبل الاتصال.") },
        confirmButton = { TextButton(onClick = unlink) { Text("إلغاء الربط") } },
        dismissButton = { TextButton(onClick = { confirmUnlink = false }) { Text("رجوع") } }
    )
}

private fun loadImage(resolver: ContentResolver, uri: Uri): ByteArray {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    requireNotNull(resolver.openInputStream(uri)).use { BitmapFactory.decodeStream(it, null, options) }
    require(options.outWidth > 0 && options.outHeight > 0)
    options.inSampleSize = 1
    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 1600) options.inSampleSize *= 2
    options.inJustDecodeBounds = false
    val bitmap = requireNotNull(resolver.openInputStream(uri)).use {
        requireNotNull(BitmapFactory.decodeStream(it, null, options))
    }
    try {
        for (quality in listOf(88, 70, 50, 30, 15)) {
            val output = ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output))
            if (output.size() <= MAX_IMAGE) return output.toByteArray()
        }
        error("Image exceeds limit")
    } finally {
        bitmap.recycle()
    }
}

internal fun safeBitmap(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth !in 1..1600 || bounds.outHeight !in 1..1600) return null
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}

private fun loadAttachment(resolver: ContentResolver, uri: Uri): ByteArray {
    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }
    val bytes = requireNotNull(resolver.openInputStream(uri)).use(AttachmentCodec::readBounded)
    return AttachmentCodec.encode(name, resolver.getType(uri), bytes)
}

/** Local message notification preference only; calls and message delivery are unaffected. */
@Composable
private fun MessageMuteControl(pin: String, store: ChatStore) {
    val scope = rememberCoroutineScope()
    var muted by remember(pin) { mutableStateOf<Boolean?>(null) }
    var busy by remember(pin) { mutableStateOf(false) }
    var failure by remember(pin) { mutableStateOf(false) }
    LaunchedEffect(pin) {
        try {
            muted = withContext(Dispatchers.IO) { store.isMessageMuted(pin) }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failure = true
        }
    }
    TextButton(enabled = muted != null && !busy, onClick = {
        val next = !(muted ?: return@TextButton)
        busy = true
        failure = false
        scope.launch {
            try {
                withContext(Dispatchers.IO) { store.setMessageMuted(pin, next) }
                muted = next
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failure = true
            } finally {
                busy = false
            }
        }
    }) {
        Text(if (muted == true) "إلغاء كتم إشعارات الرسائل" else "كتم إشعارات الرسائل")
    }
    if (failure) Text("تعذّر قراءة أو حفظ إعداد الإشعارات.", color = MaterialTheme.colorScheme.error)
}
