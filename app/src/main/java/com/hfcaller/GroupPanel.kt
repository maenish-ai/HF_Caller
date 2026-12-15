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

private data class GroupPanelSnapshot(val groups:List<StoredGroup>,val history:List<GroupHistoryText>,
                                      val muted:Boolean,val recovery:GroupRecoveryOffer?)

/** Explicit manual group creation/invitation. No implicit enrollment or cloud distribution. */
@Composable
internal fun GroupPanel(identity: PeerIdentity, store: GroupStore, peers: List<Peer>, updates: Int,
                        connection: DirectConnection, share: (String)->Unit, call:(VerifiedGroupRoster,Boolean)->Unit, close: ()->Unit) {
    val scope = rememberCoroutineScope()
    var localGroups by remember { mutableStateOf(emptyList<StoredGroup>()) }
    var selected by remember { mutableStateOf<String?>(null) }
    var history by remember(selected) { mutableStateOf(emptyList<GroupHistoryText>()) }
    var muted by remember(selected) { mutableStateOf(false) }
    var candidate by remember(selected){mutableStateOf<GroupRecoveryOffer?>(null)}
    var recoveryReview by remember(selected){mutableStateOf<GroupRecoveryOffer?>(null)}
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var version by remember { mutableStateOf(0) }
    var create by remember { mutableStateOf(false) }
    var archiveMode by remember { mutableStateOf(false) }
    var callsMode by remember(selected){mutableStateOf(false)}
    var editing by remember { mutableStateOf<VerifiedGroupRoster?>(null) }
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
            val id=selected
            val result = withContext(Dispatchers.IO) {
                GroupPanelSnapshot(store.groups(),id?.let(store::history)?:emptyList(),
                    id?.let(store::isMuted)?:false,id?.let(store::recoveryCandidate))
            }
            localGroups = result.groups
            history = result.history
            muted = result.muted
            candidate=result.recovery
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { status = "تعذّر تحميل المجموعات." }
    }
    if(callsMode && selected!=null){
        GroupCallHistoryPanel(store,requireNotNull(selected),peerNames,identity.pin,updates){callsMode=false}
        return
    }
    if(archiveMode){
        GroupArchivePanel(store,selected){archiveMode=false;version++}
        return
    }
    Row {
        TextButton(enabled=!busy,onClick = { if (selected != null) selected = null else close() }) { Text("رجوع") }
        Text("المجموعات الخاصة")
    }
    if (status.isNotBlank()) Text(status,color=MaterialTheme.colorScheme.error)
    if (current == null) {
        Row {
            TextButton(enabled=!busy,onClick={ title=""; members=emptySet(); editing=null; create=true }) { Text("إنشاء") }
            TextButton(enabled=!busy,onClick={ code=""; owner=null; importing=true }) { Text("استيراد دعوة") }
        }
        TextButton(enabled=!busy,onClick={archiveMode=true}){Text("أرشيف المجموعات المشفّر")}
        Text("يتطلب إرسال الرسائل ربط هواتف الأعضاء ببعضها. تُرسل الدعوات الموقّعة للأعضاء المختارين مباشرةً، ولا تُقبل تلقائياً.")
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
        TextButton(enabled=!busy,onClick={archiveMode=true}){Text("تصدير سجل المجموعة المشفّر")}
        TextButton(enabled=!busy,onClick={callsMode=true}){Text("سجل مكالمات المجموعة")}
        Text("المالك: "+(if(roster.ownerPin==identity.pin) "أنت" else peerNames[roster.ownerPin] ?: "غير مرتبط"))
        Text("الأعضاء: "+roster.memberPins.joinToString("، ") {
            if(it==identity.pin) "أنت" else peerNames[it] ?: "غير مرتبط"
        })
        if (!ready) {
            Text(if(current.conflicted)"تعارض في العضوية الموقّعة؛ الاستعادة غير متاحة." else
                "العضوية معلّقة بانتظار الإصدارات المفقودة.")
            val offer=candidate
            if(!current.conflicted && offer!=null) TextButton(enabled=!busy,onClick={recoveryReview=offer}){
                Text("مراجعة تحديث العضوية المستلم")
            }
        }
        if (current.state == GroupLocalState.PENDING && ready) {
            Row {
                Button(enabled=!busy,onClick={ action { withContext(Dispatchers.IO) { store.accept(current.verified) } } }) { Text("قبول الدعوة") }
                TextButton(enabled=!busy,onClick={ action { withContext(Dispatchers.IO) { store.decline(current.verified) } } }) { Text("رفض") }
            }
        }
        if (current.state == GroupLocalState.ACTIVE && ready) {
            TextButton(enabled=!busy,onClick={
                val next = !muted
                action {
                    withContext(Dispatchers.IO) { store.setMuted(roster.groupId, next) }
                    muted = next
                }
            }) { Text(if(muted) "إلغاء كتم الإشعارات" else "كتم إشعارات المجموعة") }
            if(roster.memberPins.size in 2..GroupCallProtocol.MAX_PARTICIPANTS){
                Row {
                    TextButton(onClick={call(current.verified,false)}){Text("اتصال جماعي")}
                    if(connection.supportsVideo)TextButton(onClick={call(current.verified,true)}){Text("فيديو جماعي")}
                }
            }
            if (roster.ownerPin==identity.pin) {
                TextButton(enabled=!busy,onClick={
                    title=roster.title
                    members=roster.memberPins.filter { it!=identity.pin }.toSet()
                    editing=current.verified; create=true
                }) { Text("تعديل الأعضاء") }
                TextButton(enabled=!busy,onClick={
                action {
                    val invitation=withContext(Dispatchers.IO) { GroupInvitationCode.encode(store.ownedInvitation(roster.groupId)) }
                    share(invitation)
                }
                }) { Text("مشاركة الدعوة الموقّعة") }
            }
            LazyColumn(Modifier.heightIn(max=230.dp)) {
                items(history,key={ it.sender+":"+it.id }) { m ->
                    Column {
                        Text(if(m.sender==identity.pin) "أنت" else peerNames[m.sender] ?: "عضو",style=MaterialTheme.typography.labelSmall)
                        Text(m.body)
                        if(m.sender==identity.pin) Text("تم التسليم ${m.delivered}/${m.recipients}",
                            style=MaterialTheme.typography.labelSmall)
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
                TextButton(enabled=!busy,onClick={connection.retryPending();connection.sendGroup(roster.groupId)}) { Text("إعادة المحاولة") }
            }
        }
    }
    recoveryReview?.let{review->
        val target=review.verified.roster
        AlertDialog(onDismissRequest={if(!busy)recoveryReview=null},
            title={Text("استعادة عضوية المجموعة؟")},
            text={
                Column{
                    Text("تم التحقق من توقيع المالك. الانتقال من الإصدار ${review.fromRevision} إلى ${target.revision} يتجاوز إصدارات لم تصل إلى هذا الهاتف.")
                    Text("اسم المجموعة: "+target.title)
                    Text("المالك: "+(peerNames[target.ownerPin]?:target.ownerPin.take(12))+" · "+target.ownerPin.take(12))
                    Text("الأعضاء في الإصدار المستلم: "+target.memberPins.joinToString("، "){
                        if(it==identity.pin)"أنت" else peerNames[it]?:it.take(12)
                    })
                    Text(if(identity.pin in target.memberPins)"سيُطلب قبول العضوية من جديد؛ لن تُرسل رسائل الإصدارات القديمة." else
                        "هذا الإصدار لا يتضمن هاتفك. ستُحفظ حالة الإزالة دون السماح بالاتصال.")
                    Text("إذا لم تكن متأكداً، اترك المجموعة معلّقة واطلب التحديثات الناقصة من المالك.")
                }
            },
            confirmButton={Button(enabled=!busy,onClick={
                action{
                    withContext(Dispatchers.IO){store.recoverGap(review)}
                    recoveryReview=null;connection.refresh();connection.retryPending()
                }
            }){Text("اعتماد التحديث المستلم")}},
            dismissButton={TextButton(enabled=!busy,onClick={recoveryReview=null}){Text("إبقاء التعليق")}})
    }
    if (create) AlertDialog(onDismissRequest={if(!busy)create=false},
        title={Text(if(editing==null) "إنشاء مجموعة خاصة" else "تعديل المجموعة")},
        text={
            Column {
                if(editing!=null) Text("تُرسل التحديثات الموقّعة مباشرةً للأعضاء الحاليين والمزالين عند الاتصال. لا تصل الإزالة فوراً للأجهزة غير المتصلة؛ احتفظ بخيار مشاركة الدعوة يدوياً.")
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
            Button(enabled=!busy && title.isNotBlank() && (members.isNotEmpty() || editing!=null),onClick={
                val name=title.trim(); val pins=(members+identity.pin).sorted()
                val reviewed=editing
                action {
                    val id=withContext(Dispatchers.IO) {
                        val roster=GroupRoster(reviewed?.roster?.groupId ?: UUID.randomUUID().toString(),
                            (reviewed?.roster?.revision ?: 0L)+1L,name,identity.pin,identity.registrationPublicKey(),pins)
                        val signed=identity.signGroupRoster(roster)
                        if(reviewed==null) store.createOwned(signed)
                        else store.changeOwned(reviewed,signed)
                        roster.groupId
                    }
                    create=false; editing=null; selected=id
                    connection.retryPending()
                }
            }) { Text(if(editing==null) "إنشاء" else "حفظ التعديل") }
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
