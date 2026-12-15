package com.hfcaller

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** Explicit manual group creation/invitation. No implicit enrollment or cloud distribution. */
@Composable
internal fun GroupPanel(identity: PeerIdentity, store: GroupStore, peers: List<Peer>, updates: Int,
                        connection: DirectConnection, share: (String)->Unit, close: ()->Unit) {
    val scope = rememberCoroutineScope()
    var localGroups by remember { mutableStateOf(emptyList<StoredGroup>()) }
    var selected by remember { mutableStateOf<String?>(null) }
    var history by remember { mutableStateOf(emptyList<GroupHistoryText>()) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var version by remember { mutableStateOf(0) }
    var create by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var members by remember { mutableStateOf(setOf<String>()) }
    var code by remember { mutableStateOf("") }
    var owner by remember { mutableStateOf<String?>(null) }
    var body by remember(selected) { mutableStateOf("") }
    val current = localGroups.firstOrNull { it.verified.roster.groupId == selected }
    val peerNames = peers.associate { it.pin to it.name }
    fun action(block: suspend ()->Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { block(); version++; status = "" }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { status = "تعذّر إتمام عملية المجموعة. تحقق من الربط والعضوية." }
            finally { busy = false }
        }
    }
    LaunchedEffect(updates,version,selected) {
        try {
            val result = withContext(Dispatchers.IO) {
                store.groups() to (selected?.let(store::history) ?: emptyList())
            }
            localGroups = result.first
            history = result.second
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { status = "تعذّر تحميل المجموعات." }
    }
    Row {
        TextButton(onClick = { if (selected != null) selected = null else close() }) { Text("رجوع") }
        Text("المجموعات الخاصة")
    }
    if (status.isNotBlank()) Text(status,color=MaterialTheme.colorScheme.error)
    if (current == null) {
        Row {
            TextButton(enabled=!busy,onClick={ title=""; members=emptySet(); create=true }) { Text("إنشاء") }
            TextButton(enabled=!busy,onClick={ code=""; owner=null; importing=true }) { Text("استيراد دعوة") }
        }
        Text("يتطلب إرسال الرسائل أن تكون جميع هواتف الأعضاء مرتبطة ببعضها. شارك الدعوة عبر وسيلة موثوقة.")
        LazyColumn(Modifier.heightIn(max=300.dp)) {
            items(localGroups,key={ it.verified.roster.groupId }) { group ->
                TextButton(onClick={ selected=group.verified.roster.groupId }) {
                    Text(group.verified.roster.title+" · "+when(group.state) {
                        GroupLocalState.PENDING -> "دعوة"
                        GroupLocalState.ACTIVE -> "عضو"
                        GroupLocalState.REMOVED -> "تمت الإزالة"
                        GroupLocalState.DECLINED -> "مرفوضة"
                    })
                }
            }
        }
    } else {
        val roster = current.verified.roster
        val ready = !current.conflicted && current.requiredRevision == roster.revision
        Text(roster.title,style=MaterialTheme.typography.titleLarge)
        Text("المالك: "+(if(roster.ownerPin==identity.pin) "أنت" else peerNames[roster.ownerPin] ?: "غير مرتبط"))
        Text("الأعضاء: "+roster.memberPins.joinToString("، ") {
            if(it==identity.pin) "أنت" else peerNames[it] ?: "غير مرتبط"
        })
        if (!ready) Text("العضوية معلّقة: يلزم تحديث موثوق أو مراجعة التعارض.")
        if (current.state == GroupLocalState.PENDING && ready) {
            Row {
                Button(enabled=!busy,onClick={ action { withContext(Dispatchers.IO) { store.accept(current.verified) } } }) { Text("قبول الدعوة") }
                TextButton(enabled=!busy,onClick={ action { withContext(Dispatchers.IO) { store.decline(current.verified) } } }) { Text("رفض") }
            }
        }
        if (current.state == GroupLocalState.ACTIVE && ready) {
            if (roster.ownerPin==identity.pin) TextButton(enabled=!busy,onClick={
                action {
                    val invitation=withContext(Dispatchers.IO) { GroupInvitationCode.encode(store.ownedInvitation(roster.groupId)) }
                    share(invitation)
                }
            }) { Text("مشاركة الدعوة الموقّعة") }
            LazyColumn(Modifier.heightIn(max=230.dp)) {
                items(history,key={ it.sender+":"+it.id }) { m ->
                    Column {
                        Text(if(m.sender==identity.pin) "أنت" else peerNames[m.sender] ?: "عضو",style=MaterialTheme.typography.labelSmall)
                        Text(m.body)
                    }
                }
            }
            OutlinedTextField(body,{body=it.take(4000)},label={Text("رسالة المجموعة")},maxLines=3,enabled=!busy)
            Row {
                Button(enabled=!busy && body.isNotBlank(),onClick={
                    val text=body
                    action {
                        withContext(Dispatchers.IO) { store.queueText(roster.groupId,text) }
                        body=""
                        connection.sendGroup(roster.groupId)
                    }
                }) { Text("إرسال") }
                TextButton(enabled=!busy,onClick={connection.sendGroup(roster.groupId)}) { Text("إعادة المحاولة") }
            }
        }
    }
    if (create) AlertDialog(onDismissRequest={if(!busy)create=false},title={Text("إنشاء مجموعة خاصة")},
        text={
            Column {
                OutlinedTextField(title,{title=it.take(80)},label={Text("اسم المجموعة")})
                LazyColumn(Modifier.heightIn(max=200.dp)) {
                    items(peers,key={it.pin}) { peer ->
                        Row {
                            Checkbox(checked=peer.pin in members,onCheckedChange={checked->
                                if(!busy) {
                                    if(!checked) members=members-peer.pin
                                    else if(members.size<GroupRosterCodec.MAX_MEMBERS-1) members=members+peer.pin
                                }
                            })
                            Text(peer.name)
                        }
                    }
                }
            }
        },confirmButton={
            Button(enabled=!busy && title.isNotBlank() && members.isNotEmpty(),onClick={
                val name=title.trim(); val pins=(members+identity.pin).sorted()
                action {
                    val id=withContext(Dispatchers.IO) {
                        val roster=GroupRoster(UUID.randomUUID().toString(),1,name,identity.pin,identity.registrationPublicKey(),pins)
                        store.createOwned(identity.signGroupRoster(roster))
                        roster.groupId
                    }
                    create=false; selected=id
                }
            }) { Text("إنشاء") }
        },dismissButton={TextButton(enabled=!busy,onClick={create=false}){Text("إلغاء")}})
    if (importing) AlertDialog(onDismissRequest={if(!busy)importing=false},title={Text("دعوة أو تحديث مجموعة")},
        text={
            Column {
                Text("اختر المالك المرتبط الذي أرسل الرمز عبر وسيلة موثوقة.")
                LazyColumn(Modifier.heightIn(max=160.dp)) {
                    items(peers,key={it.pin}) { peer ->
                        Row {
                            RadioButton(selected=owner==peer.pin,onClick={owner=peer.pin})
                            Text(peer.name)
                        }
                    }
                }
                OutlinedTextField(code,{code=it.take(GroupInvitationCode.MAX_CODE)},label={Text("رمز المجموعة")},maxLines=3)
            }
        },confirmButton={
            Button(enabled=!busy && owner!=null && code.isNotBlank(),onClick={
                val expected=owner ?: return@Button
                val text=code.trim()
                action {
                    val id=withContext(Dispatchers.IO) {
                        val envelope=GroupInvitationCode.decode(text)
                        val verified=GroupRosterCodec.verify(envelope,expected)
                        store.offer(envelope,expected)
                        verified.roster.groupId
                    }
                    importing=false; code=""; selected=id
                }
            }) { Text("مراجعة الدعوة") }
        },dismissButton={TextButton(enabled=!busy,onClick={importing=false}){Text("إلغاء")}})
}
