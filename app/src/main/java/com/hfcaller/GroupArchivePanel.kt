package com.hfcaller

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/** A separate password-authenticated local file; an archive never acts as a group invitation. */
@Composable
internal fun GroupArchivePanel(store:GroupStore,liveGroupId:String?,close:()->Unit){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var headers by remember{mutableStateOf(emptyList<GroupArchiveHeader>())}
    var selected by remember{mutableStateOf<GroupArchiveHeader?>(null)}
    var messages by remember(selected){mutableStateOf(emptyList<GroupArchiveMessage>())}
    var page by remember(selected){mutableStateOf(0)}
    var calls by remember(selected){mutableStateOf(emptyList<GroupArchiveCall>())}
    var showCalls by remember(selected){mutableStateOf(false)}
    var refresh by remember{mutableStateOf(0)}
    var busy by remember{mutableStateOf(false)}
    var loading by remember{mutableStateOf(false)}
    var dialog by remember{mutableStateOf(false)}
    var restoring by remember{mutableStateOf(false)}
    var deleting by remember{mutableStateOf(false)}
    var password by remember{mutableStateOf("")}
    var repeatPassword by remember{mutableStateOf("")}
    var status by remember{mutableStateOf("")}
    val guard=remember{BackupRequestGuard()}
    fun clearPassword(){password="";repeatPassword=""}
    DisposableEffect(guard){onDispose{guard.clear();clearPassword()}}
    fun cancelRequest(ticket:BackupRequestGuard.Ticket,message:String=""){
        if(guard.finish(ticket)){clearPassword();busy=false;dialog=false;status=message}
    }
    fun runFile(ticket:BackupRequestGuard.Ticket,stage:BackupStage,operation:suspend(CharArray)->Unit,onSuccess:()->Unit){
        if(guard.current(stage)!==ticket)return
        if(!BackupRequestGuard.validSecret(ticket.restoring,password,repeatPassword)){
            cancelRequest(ticket,context.getString(R.string.backup_secret_lost));return
        }
        if(!guard.advance(ticket,stage,BackupStage.RUNNING))return
        val secret=password.toCharArray();clearPassword();dialog=false;busy=true
        scope.launch(start=CoroutineStart.UNDISPATCHED){
            try{
                withContext(Dispatchers.IO){operation(secret)}
                if(guard.current(BackupStage.RUNNING)===ticket)onSuccess()
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){if(guard.current(BackupStage.RUNNING)===ticket)status=context.getString(R.string.archive_group_save_error)}
            finally{secret.fill('\u0000');if(guard.finish(ticket))busy=false}
        }
    }
    val chooseDrive=rememberBackupDriveLauncher(guard,{ticket,stage,token->
        val archive=selected
        runFile(ticket,stage,{secret->
            val drive=DriveBackup(token)
            val target=DriveBackupTarget.GROUP
            if(ticket.restoring)drive.restore(target){input->
                BackupCodec.readVersioned(input,secret){version,data->
                    require(version==5);store.restoreArchive(data)
                }
            }else BackupExport.staged(context.cacheDir,target.maximum,{out->
                BackupCodec.writeStaged(out,secret,5){data->
                    if(liveGroupId!=null)store.writeLiveArchive(data,liveGroupId)
                    else store.writeArchivedGroup(data,requireNotNull(archive))
                }
            }){length,input->drive.upload(target,length,input)}
        },{
            if(ticket.restoring){selected=null;refresh++;status=context.getString(R.string.archive_group_restored)}
            else status=context.getString(R.string.archive_group_saved)
        })
    },::cancelRequest)
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){uri->
        val ticket=guard.current(BackupStage.SAVE)?:return@rememberLauncherForActivityResult
        val archive=selected
        if(uri==null)cancelRequest(ticket)
        else runFile(ticket,BackupStage.SAVE,{secret->
            BackupExport.staged(context.cacheDir,BackupCodec.MAX_ENCRYPTED_BYTES.toLong(),{out->
                BackupCodec.writeStaged(out,secret,5){data->
                    if(liveGroupId!=null)store.writeLiveArchive(data,liveGroupId)
                    else store.writeArchivedGroup(data,requireNotNull(archive))
                }
            }){length,input->
                requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).use{output->
                    BackupExport.copyExact(input,output,length)
                }
            }
        },{status=context.getString(R.string.archive_group_saved)})
    }
    val open=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        val ticket=guard.current(BackupStage.LOAD)?:return@rememberLauncherForActivityResult
        if(uri==null)cancelRequest(ticket)
        else runFile(ticket,BackupStage.LOAD,{secret->
            requireNotNull(context.contentResolver.openInputStream(uri)).use{input->
                BackupCodec.readVersioned(input,secret){version,data->
                    require(version==5);store.restoreArchive(data)
                }
            }
        },{selected=null;refresh++;status=context.getString(R.string.archive_group_restored)})
    }
    LaunchedEffect(refresh,selected,page,showCalls){
        if(liveGroupId==null){
            loading=true
            try{
                val archive=selected
                if(archive==null)headers=withContext(Dispatchers.IO){store.archives()}
                else if(showCalls)calls=withContext(Dispatchers.IO){store.archivedCalls(archive)}
                else messages=withContext(Dispatchers.IO){store.archivedHistory(archive,page)}
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){headers=emptyList();messages=emptyList();calls=emptyList();status=context.getString(R.string.archive_error)}
            finally{loading=false}
        }
    }
    val archive=selected
    TextButton(enabled=!busy,onClick={if(archive!=null)selected=null else close()}){Text(context.getString(R.string.ui_back))}
    Text(context.getString(R.string.archive_group_title),style=MaterialTheme.typography.titleLarge)
    Text(context.getString(R.string.archive_group_note))
    if(status.isNotBlank())Text(status)
    if(liveGroupId!=null || archive!=null){
        TextButton(enabled=!busy,onClick={restoring=false;clearPassword();dialog=true}){Text(context.getString(R.string.archive_export))}
    }
    if(liveGroupId==null && archive==null){
        TextButton(enabled=!busy,onClick={restoring=true;clearPassword();dialog=true}){Text(context.getString(R.string.archive_group_import))}
        if(!loading && headers.isEmpty())Text(context.getString(R.string.archive_group_empty))
        LazyColumn(Modifier.heightIn(max=360.dp)){
            items(headers,key={it.source+":"+it.groupId}){h->
                TextButton(enabled=!busy,onClick={selected=h}){Text(h.title+" · "+h.source.take(12))}
            }
        }
    }
    if(archive!=null){
        Text(archive.title,style=MaterialTheme.typography.titleMedium)
        Text(context.getString(R.string.archive_group_source,archive.source.take(16)),style=MaterialTheme.typography.labelSmall)
        Row{
            FilterChip(selected=!showCalls,enabled=!busy&&!loading,onClick={showCalls=false},
                label={Text(context.getString(R.string.backup_messages))})
            FilterChip(selected=showCalls,enabled=!busy&&!loading,onClick={showCalls=true},
                label={Text(context.getString(R.string.group_call_history))})
        }
        if(loading)Text(context.getString(R.string.archive_loading))
        else if(showCalls){
            Text(context.getString(R.string.archive_calls_note),style=MaterialTheme.typography.labelSmall)
            if(calls.isEmpty())Text(context.getString(R.string.call_empty))
            LazyColumn(Modifier.heightIn(max=360.dp)){
                items(calls,key={it.sessionId+":"+it.initiator}){record->
                    Column{
                        Text(record.initiator.take(12))
                        val direction=if(record.outgoing)R.string.call_outgoing else R.string.call_incoming
                        val kind=if(record.kind=="VIDEO")R.string.call_video else R.string.call_audio
                        val outcome=when(record.outcome){
                            "ANSWERED"->R.string.call_answered
                            "MISSED"->R.string.call_missed
                            "NOT_ACCEPTED"->R.string.call_rejected
                            "BUSY"->R.string.call_busy
                            else->R.string.call_failed
                        }
                        Text(listOf(direction,kind,outcome).joinToString(" · "){context.getString(it)})
                        Text(context.getString(R.string.call_datetime_duration,
                            DateFormat.getDateTimeInstance().format(Date(record.startedAt)),record.durationMs/1000))
                    }
                }
            }
        }else{
            LazyColumn(Modifier.heightIn(max=360.dp)){
                items(messages,key={it.sender+":"+it.id}){m->
                    Column{
                        Text(m.sender.take(12)+" · "+DateFormat.getDateTimeInstance().format(Date(m.time)),style=MaterialTheme.typography.labelSmall)
                        Text(m.body)
                    }
                }
            }
            Row{
                TextButton(enabled=!busy&&page>0,onClick={page--}){Text(context.getString(R.string.ui_newer))}
                TextButton(enabled=!busy&&page<5&&messages.size==50,onClick={page++}){Text(context.getString(R.string.ui_older))}
            }
        }
        TextButton(enabled=!busy&&!loading,onClick={deleting=true}){Text(context.getString(R.string.archive_delete))}
    }
    if(deleting && archive!=null)AlertDialog(onDismissRequest={deleting=false},
        title={Text(context.getString(R.string.archive_group_delete_title))},text={Text(context.getString(R.string.archive_group_delete_note))},
        confirmButton={Button(enabled=!busy,onClick={
            deleting=false;busy=true
            scope.launch{
                try{withContext(Dispatchers.IO){store.deleteArchive(archive)};selected=null;refresh++;status=context.getString(R.string.archive_deleted)}
                catch(cancelled:CancellationException){throw cancelled}
                catch(_:Exception){status=context.getString(R.string.archive_delete_error)}
                finally{busy=false}
            }
        }){Text(context.getString(R.string.ui_delete))}},dismissButton={TextButton(onClick={deleting=false}){Text(context.getString(R.string.ui_cancel))}})
    if(dialog)AlertDialog(onDismissRequest={if(!busy){dialog=false;clearPassword()}},
        title={Text(if(restoring)context.getString(R.string.archive_group_restore_title) else context.getString(R.string.archive_group_export_title))},
        text={Column{
            Text(context.getString(R.string.archive_phrase_note))
            OutlinedTextField(password,{password=it.take(128)},enabled=!busy,label={Text(context.getString(R.string.backup_phrase))},
                singleLine=true,visualTransformation=PasswordVisualTransformation())
            if(!restoring)OutlinedTextField(repeatPassword,{repeatPassword=it.take(128)},enabled=!busy,
                label={Text(context.getString(R.string.archive_confirm_phrase))},singleLine=true,visualTransformation=PasswordVisualTransformation())
            Text(context.getString(R.string.archive_group_drive_note),style=MaterialTheme.typography.bodySmall)
            TextButton(enabled=!busy&&BackupRequestGuard.validSecret(restoring,password,repeatPassword),onClick={
                val ticket=guard.begin(restoring,3,BackupStage.ACCOUNT,password,repeatPassword)
                if(ticket!=null){busy=true;status="";chooseDrive(ticket)}
            }){Text("Google Drive")}
        }},confirmButton={Button(enabled=!busy&&BackupRequestGuard.validSecret(restoring,password,repeatPassword),onClick={
            val stage=if(restoring)BackupStage.LOAD else BackupStage.SAVE
            val ticket=guard.begin(restoring,3,stage,password,repeatPassword)
            if(ticket!=null){
                busy=true;status=""
                try{if(ticket.restoring)open.launch(arrayOf("*/*"))else save.launch("HF_Caller-group-${System.currentTimeMillis()}.hfga")}
                catch(_:Exception){cancelRequest(ticket,context.getString(R.string.file_picker_error))}
            }
        }){Text(if(restoring)context.getString(R.string.file_choose) else context.getString(R.string.file_save))}},
        dismissButton={TextButton(enabled=!busy,onClick={dialog=false;clearPassword()}){Text(context.getString(R.string.ui_cancel))}})
}
