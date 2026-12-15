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

/** Restored files are read-only history, never live offers or transfer queues. */
@Composable
internal fun LargeFileArchivePanel(store:LargeFileReceiveStore,live:LargeFileManifest?,close:()->Unit){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val guard=remember{BackupRequestGuard()}
    var rows by remember{mutableStateOf(emptyList<LargeFileManifest>())}
    var selected by remember{mutableStateOf<LargeFileManifest?>(null)}
    var plain by remember{mutableStateOf<LargeFileManifest?>(null)}
    var remove by remember{mutableStateOf<LargeFileManifest?>(null)}
    var refresh by remember{mutableStateOf(0)}
    var busy by remember{mutableStateOf(false)}
    var dialog by remember{mutableStateOf(false)}
    var restoring by remember{mutableStateOf(false)}
    var password by remember{mutableStateOf("")}
    var repeatPassword by remember{mutableStateOf("")}
    var status by remember{mutableStateOf("")}
    fun clearSecret(){password="";repeatPassword=""}
    DisposableEffect(guard){onDispose{guard.clear();clearSecret()}}
    fun cancel(ticket:BackupRequestGuard.Ticket){
        if(guard.finish(ticket)){clearSecret();busy=false;dialog=false}
    }
    fun runFile(ticket:BackupRequestGuard.Ticket,stage:BackupStage,block:suspend(CharArray)->Unit){
        if(guard.current(stage)!==ticket)return
        if(!BackupRequestGuard.validSecret(ticket.restoring,password,repeatPassword)){cancel(ticket);return}
        if(!guard.advance(ticket,stage,BackupStage.RUNNING))return
        val secret=password.toCharArray();clearSecret();dialog=false
        scope.launch(start=CoroutineStart.UNDISPATCHED){
            try{
                withContext(Dispatchers.IO){block(secret)}
                if(guard.current(BackupStage.RUNNING)===ticket){refresh++;status=context.getString(R.string.archive_success)}
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){if(guard.current(BackupStage.RUNNING)===ticket)status=context.getString(R.string.archive_file_error)}
            finally{secret.fill('\u0000');if(guard.finish(ticket))busy=false}
        }
    }
    val chooseDrive=rememberBackupDriveLauncher(guard,{ticket,stage,token->
        val file=live?:selected
        runFile(ticket,stage){secret->
            val drive=DriveBackup(token)
            val target=DriveBackupTarget.FILE
            if(ticket.restoring)drive.restore(target){input->store.restoreArchive(input,secret)}
            else BackupExport.staged(context.cacheDir,target.maximum,{out->
                val reviewed=requireNotNull(file)
                if(live!=null)store.writeLiveArchive(reviewed,secret,out)
                else store.writeArchivedFile(reviewed,secret,out)
            }){length,input->drive.upload(target,length,input)}
        }
    },{ticket,message->
        if(guard.current(BackupStage.ACCOUNT)===ticket ||
            guard.current(BackupStage.AUTHORIZE)===ticket || guard.current(BackupStage.RESOLUTION)===ticket){
            cancel(ticket);status=message
        }
    })
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){uri->
        val ticket=guard.current(BackupStage.SAVE)?:return@rememberLauncherForActivityResult
        val file=live?:selected
        if(uri==null || file==null)cancel(ticket)
        else runFile(ticket,BackupStage.SAVE){secret->
            BackupExport.staged(context.cacheDir,LargeFileArchiveCodec.MAX_ARCHIVE,{out->
                if(live!=null)store.writeLiveArchive(file,secret,out)else store.writeArchivedFile(file,secret,out)
            }){length,input->requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).use{out->BackupExport.copyExact(input,out,length)}}
        }
    }
    val load=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        val ticket=guard.current(BackupStage.LOAD)?:return@rememberLauncherForActivityResult
        if(uri==null)cancel(ticket)
        else runFile(ticket,BackupStage.LOAD){secret->
            requireNotNull(context.contentResolver.openInputStream(uri)).use{store.restoreArchive(it,secret)}
        }
    }
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){uri->
        val file=plain;plain=null
        if(file!=null && uri!=null)scope.launch{
            try{
                withContext(Dispatchers.IO){store.exportArchivedFile(file){requireNotNull(context.contentResolver.openOutputStream(uri,"wt"))}}
                status=context.getString(R.string.archive_plain_saved)
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){status=context.getString(R.string.file_save_error)}
            finally{busy=false}
        }else if(file!=null)busy=false
    }
    LaunchedEffect(refresh){
        if(live==null)try{rows=withContext(Dispatchers.IO){store.archives()}}
        catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){rows=emptyList();status=context.getString(R.string.archive_error)}
    }
    TextButton(enabled=!busy,onClick=close){Text(context.getString(R.string.ui_back))}
    Text(context.getString(R.string.archive_files_title),style=MaterialTheme.typography.titleLarge)
    Text(context.getString(R.string.archive_files_note))
    if(status.isNotBlank())Text(status)
    if(live!=null){
        Text(live.name)
        TextButton(enabled=!busy,onClick={restoring=false;clearSecret();dialog=true}){Text(context.getString(R.string.archive_encrypted_export))}
    }else{
        TextButton(enabled=!busy,onClick={restoring=true;clearSecret();dialog=true}){Text(context.getString(R.string.archive_import))}
        LazyColumn(Modifier.heightIn(max=380.dp)){
            items(rows,key={it.senderPin+":"+it.recipientPin+":"+it.transferId}){file->
                Column{
                    Text(file.name+" · "+file.size+" B")
                    Text(context.getString(R.string.archive_file_source,file.senderPin.take(12)),style=MaterialTheme.typography.labelSmall)
                    Row{
                        TextButton(enabled=!busy,onClick={selected=file;restoring=false;clearSecret();dialog=true}){Text(context.getString(R.string.archive_copy))}
                        TextButton(enabled=!busy,onClick={
                            plain=file;busy=true
                            try{export.launch(file.name)}catch(_:Exception){plain=null;busy=false;status=context.getString(R.string.file_save_picker_error)}
                        }){Text(context.getString(R.string.file_save_action))}
                        TextButton(enabled=!busy,onClick={remove=file}){Text(context.getString(R.string.ui_delete))}
                    }
                }
            }
        }
    }
    remove?.let{file->AlertDialog(onDismissRequest={remove=null},title={Text(context.getString(R.string.archive_file_delete_title))},
        text={Text(context.getString(R.string.archive_file_delete_note))},
        confirmButton={Button(onClick={
            remove=null;busy=true
            scope.launch{
                try{withContext(Dispatchers.IO){store.deleteArchive(file)};refresh++;status=context.getString(R.string.archive_file_deleted)}
                catch(cancelled:CancellationException){throw cancelled}
                catch(_:Exception){status=context.getString(R.string.ui_delete_error)}
                finally{busy=false}
            }
        }){Text(context.getString(R.string.ui_delete))}},dismissButton={TextButton(onClick={remove=null}){Text(context.getString(R.string.ui_cancel))}})}
    if(dialog)AlertDialog(onDismissRequest={if(!busy){dialog=false;clearSecret()}},
        title={Text(if(restoring)context.getString(R.string.archive_import) else context.getString(R.string.archive_export))},
        text={Column{
            Text(context.getString(R.string.archive_phrase_short))
            OutlinedTextField(password,{password=it.take(128)},enabled=!busy,label={Text(context.getString(R.string.backup_phrase))},singleLine=true,visualTransformation=PasswordVisualTransformation())
            if(!restoring)OutlinedTextField(repeatPassword,{repeatPassword=it.take(128)},enabled=!busy,label={Text(context.getString(R.string.archive_confirm_phrase))},singleLine=true,visualTransformation=PasswordVisualTransformation())
            Text(context.getString(R.string.archive_file_drive_note),style=MaterialTheme.typography.bodySmall)
            TextButton(enabled=!busy&&BackupRequestGuard.validSecret(restoring,password,repeatPassword),onClick={
                val ticket=guard.begin(restoring,3,BackupStage.ACCOUNT,password,repeatPassword)
                if(ticket!=null){busy=true;status="";chooseDrive(ticket)}
            }){Text("Google Drive")}
        }},
        confirmButton={Button(enabled=!busy&&BackupRequestGuard.validSecret(restoring,password,repeatPassword),onClick={
            val stage=if(restoring)BackupStage.LOAD else BackupStage.SAVE
            val ticket=guard.begin(restoring,3,stage,password,repeatPassword)
            if(ticket!=null){
                busy=true
                try{if(restoring)load.launch(arrayOf("*/*"))else save.launch("HF_Caller-file-${System.currentTimeMillis()}.hfla")}
                catch(_:Exception){cancel(ticket);status=context.getString(R.string.file_picker_error)}
            }
        }){Text(context.getString(R.string.file_choose))}},
        dismissButton={TextButton(enabled=!busy,onClick={dialog=false;clearSecret()}){Text(context.getString(R.string.ui_cancel))}})
}
