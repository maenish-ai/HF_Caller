package com.hfcaller

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private data class GroupPanelSnapshot(val groups:List<StoredGroup>,val history:List<GroupHistoryText>,
                                      val muted:Boolean,val recovery:GroupRecoveryOffer?,val expiryDays:Int)

/** Explicit manual group creation/invitation. No implicit enrollment or cloud distribution. */
@Composable
internal fun GroupPanel(identity: PeerIdentity, store: GroupStore, peers: List<Peer>, updates: Int,
                        connection: DirectConnection, share: (String)->Unit, call:(VerifiedGroupRoster,Boolean)->Unit, close: ()->Unit) {
    val context=LocalContext.current
    val scope = rememberCoroutineScope()
    var localGroups by remember { mutableStateOf(emptyList<StoredGroup>()) }
    var selected by remember { mutableStateOf<String?>(null) }
    var history by remember(selected) { mutableStateOf(emptyList<GroupHistoryText>()) }
    var muted by remember(selected) { mutableStateOf(false) }
    var expiryDays by remember(selected) { mutableStateOf(0) }
    var retentionDialog by remember(selected) { mutableStateOf(false) }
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
            catch (_: Exception) { status = context.getString(R.string.group_action_error) }
            finally { busy = false }
        }
    }
    LaunchedEffect(updates,version,selected) {
        try {
            val id=selected
            val result = withContext(Dispatchers.IO) {
                GroupPanelSnapshot(store.groups(),id?.let(store::history)?:emptyList(),
                    id?.let(store::isMuted)?:false,id?.let(store::recoveryCandidate),id?.let(store::expiryDays)?:0)
            }
            localGroups = result.groups
            history = result.history
            muted = result.muted
            expiryDays=result.expiryDays
            candidate=result.recovery
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { status = context.getString(R.string.groups_load_error) }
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
        TextButton(enabled=!busy,onClick = { if (selected != null) selected = null else close() }) { Text(context.getString(R.string.ui_back)) }
        Text(context.getString(R.string.groups_private))
    }
    if (status.isNotBlank()) Text(status,color=MaterialTheme.colorScheme.error)
    if (current == null) {
        Row {
            TextButton(enabled=!busy,onClick={ title=""; members=emptySet(); editing=null; create=true }) { Text(context.getString(R.string.group_create)) }
            TextButton(enabled=!busy,onClick={ code=""; owner=null; importing=true }) { Text(context.getString(R.string.group_invite_import)) }
        }
        TextButton(enabled=!busy,onClick={archiveMode=true}){Text(context.getString(R.string.group_archive_open))}
        Text(context.getString(R.string.group_pairing_note))
        LazyColumn(Modifier.heightIn(max=300.dp)) {
            items(localGroups,key={ it.verified.roster.groupId }) { group ->
                TextButton(onClick={ selected=group.verified.roster.groupId }) {
                    Text(group.verified.roster.title+" · "+when(group.state) {
                        GroupLocalState.PENDING -> context.getString(R.string.group_invitation)
                        GroupLocalState.ACTIVE -> context.getString(R.string.group_member)
                        GroupLocalState.REMOVED -> context.getString(R.string.group_removed)
                        GroupLocalState.DECLINED -> context.getString(R.string.group_declined)
                    })
                }
            }
        }
    } else {
        val roster = current.verified.roster
        val ready = !current.conflicted && current.requiredRevision == roster.revision
        Text(roster.title,style=MaterialTheme.typography.titleLarge)
        TextButton(enabled=!busy,onClick={archiveMode=true}){Text(context.getString(R.string.group_export))}
        TextButton(enabled=!busy,onClick={callsMode=true}){Text(context.getString(R.string.group_call_history))}
        Text(context.getString(R.string.group_owner_prefix)+" "+(if(roster.ownerPin==identity.pin) context.getString(R.string.ui_you) else peerNames[roster.ownerPin] ?: context.getString(R.string.group_unlinked)))
        Text(context.getString(R.string.group_members_prefix)+" "+roster.memberPins.joinToString(context.getString(R.string.group_member_separator)) {
            if(it==identity.pin) context.getString(R.string.ui_you) else peerNames[it] ?: context.getString(R.string.group_unlinked)
        })
        if (!ready) {
            Text(if(current.conflicted)context.getString(R.string.group_conflict) else
                context.getString(R.string.group_gap))
            val offer=candidate
            if(!current.conflicted && offer!=null) TextButton(enabled=!busy,onClick={recoveryReview=offer}){
                Text(context.getString(R.string.group_review))
            }
        }
        if (current.state == GroupLocalState.PENDING && ready) {
            Row {
                Button(enabled=!busy,onClick={ action { withContext(Dispatchers.IO) { store.accept(current.verified) } } }) { Text(context.getString(R.string.group_accept)) }
                TextButton(enabled=!busy,onClick={ action { withContext(Dispatchers.IO) { store.decline(current.verified) } } }) { Text(context.getString(R.string.ui_decline)) }
            }
        }
        if (current.state == GroupLocalState.ACTIVE && ready) {
            TextButton(enabled=!busy,onClick={
                val next = !muted
                action {
                    withContext(Dispatchers.IO) { store.setMuted(roster.groupId, next) }
                    muted = next
                }
            }) { Text(if(muted) context.getString(R.string.group_unmute) else context.getString(R.string.group_mute)) }
            TextButton(enabled=!busy,onClick={retentionDialog=true}) {
                val duration=if(expiryDays==0)context.getString(R.string.group_retention_off)
                    else context.getString(R.string.group_retention_days,expiryDays)
                Text(context.getString(R.string.group_retention_label,duration))
            }
            if(retentionDialog)AlertDialog(onDismissRequest={if(!busy)retentionDialog=false},
                title={Text(context.getString(R.string.group_retention_title))},
                text={Column{
                    Text(context.getString(R.string.group_retention_note))
                    listOf(0,1,7,30).forEach{days->
                        TextButton(enabled=!busy,onClick={
                            retentionDialog=false
                            action{withContext(Dispatchers.IO){store.setExpiryDays(roster.groupId,days)}}
                        }){
                            Text(if(days==0)context.getString(R.string.group_retention_off)
                                else context.getString(R.string.group_retention_days,days))
                        }
                    }
                }},
                confirmButton={TextButton(enabled=!busy,onClick={retentionDialog=false}){Text(context.getString(R.string.ui_back))}})
            if(roster.memberPins.size in 2..GroupCallProtocol.MAX_PARTICIPANTS){
                Row {
                    TextButton(onClick={call(current.verified,false)}){Text(context.getString(R.string.group_audio_call))}
                    if(connection.supportsVideo)TextButton(onClick={call(current.verified,true)}){Text(context.getString(R.string.group_video_call))}
                }
            }
            if (roster.ownerPin==identity.pin) {
                TextButton(enabled=!busy,onClick={
                    title=roster.title
                    members=roster.memberPins.filter { it!=identity.pin }.toSet()
                    editing=current.verified; create=true
                }) { Text(context.getString(R.string.group_edit_members)) }
                TextButton(enabled=!busy,onClick={
                action {
                    val invitation=withContext(Dispatchers.IO) { GroupInvitationCode.encode(store.ownedInvitation(roster.groupId)) }
                    share(invitation)
                }
                }) { Text(context.getString(R.string.group_share_signed)) }
            }
            LazyColumn(Modifier.heightIn(max=230.dp)) {
                items(history,key={ it.sender+":"+it.id }) { m ->
                    Column {
                        Text(if(m.sender==identity.pin) context.getString(R.string.ui_you) else peerNames[m.sender] ?: context.getString(R.string.group_member),style=MaterialTheme.typography.labelSmall)
                        Text(m.body)
                        if(m.sender==identity.pin) Text(context.getString(R.string.group_delivered,m.delivered,m.recipients),
                            style=MaterialTheme.typography.labelSmall)
                        if(m.expiryDays>0)Text(context.getString(
                            if(m.expiryPending)R.string.group_retention_waiting else R.string.group_retention_scheduled,
                            m.expiryDays),style=MaterialTheme.typography.labelSmall)
                    }
                }
            }
            OutlinedTextField(body,{body=it.take(4000)},label={Text(context.getString(R.string.group_message))},maxLines=3,enabled=!busy)
            Row {
                Button(enabled=!busy && body.isNotBlank(),onClick={
                    val text=body
                    action {
                        withContext(Dispatchers.IO) { store.queueText(roster.groupId,text) }
                        body=""
                        connection.sendGroup(roster.groupId)
                    }
                }) { Text(context.getString(R.string.ui_send)) }
                TextButton(enabled=!busy,onClick={connection.retryPending();connection.sendGroup(roster.groupId)}) { Text(context.getString(R.string.ui_retry)) }
            }
        }
    }
    recoveryReview?.let{review->
        val target=review.verified.roster
        AlertDialog(onDismissRequest={if(!busy)recoveryReview=null},
            title={Text(context.getString(R.string.group_recovery_title))},
            text={
                Column{
                    Text(context.getString(R.string.group_revision_review,review.fromRevision,target.revision))
                    Text(context.getString(R.string.group_name_value,target.title))
                    Text(context.getString(R.string.group_owner_prefix)+" "+(peerNames[target.ownerPin]?:target.ownerPin.take(12))+" · "+target.ownerPin.take(12))
                    Text(context.getString(R.string.group_received_members_prefix)+" "+target.memberPins.joinToString(context.getString(R.string.group_member_separator)){
                        if(it==identity.pin)context.getString(R.string.ui_you) else peerNames[it]?:it.take(12)
                    })
                    Text(if(identity.pin in target.memberPins)context.getString(R.string.group_recovery_rejoin) else
                        context.getString(R.string.group_recovery_removed))
                    Text(context.getString(R.string.group_recovery_note))
                }
            },
            confirmButton={Button(enabled=!busy,onClick={
                action{
                    withContext(Dispatchers.IO){store.recoverGap(review)}
                    recoveryReview=null;connection.refresh();connection.retryPending()
                }
            }){Text(context.getString(R.string.group_recovery_apply))}},
            dismissButton={TextButton(enabled=!busy,onClick={recoveryReview=null}){Text(context.getString(R.string.group_recovery_keep))}})
    }
    if (create) AlertDialog(onDismissRequest={if(!busy)create=false},
        title={Text(if(editing==null) context.getString(R.string.group_create_title) else context.getString(R.string.group_edit_title))},
        text={
            Column {
                if(editing!=null) Text(context.getString(R.string.group_edit_note))
                OutlinedTextField(title,{title=it.take(80)},label={Text(context.getString(R.string.group_name))})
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
            }) { Text(if(editing==null) context.getString(R.string.group_create) else context.getString(R.string.group_edit_save)) }
        },dismissButton={TextButton(enabled=!busy,onClick={create=false}){Text(context.getString(R.string.ui_cancel))}})
    if (importing) AlertDialog(onDismissRequest={if(!busy)importing=false},title={Text(context.getString(R.string.group_invite_title))},
        text={
            Column {
                Text(context.getString(R.string.group_invite_owner))
                LazyColumn(Modifier.heightIn(max=160.dp)) {
                    items(peers,key={it.pin}) { peer ->
                        Row {
                            RadioButton(selected=owner==peer.pin,onClick={owner=peer.pin})
                            Text(peer.name)
                        }
                    }
                }
                OutlinedTextField(code,{code=it.take(GroupInvitationCode.MAX_CODE)},label={Text(context.getString(R.string.group_code))},maxLines=3)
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
            }) { Text(context.getString(R.string.group_invite_review)) }
        },dismissButton={TextButton(enabled=!busy,onClick={importing=false}){Text(context.getString(R.string.ui_cancel))}})
}
