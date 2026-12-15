package com.hfcaller

import android.accounts.Account
import android.accounts.AccountManager
import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun BackupActions(store: ChatStore, localPin:String,refresh: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var visible by remember { mutableStateOf(false) }
    var restoring by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var repeatPassword by remember { mutableStateOf("") }
    var mode by remember { mutableIntStateOf(3) }
    var status by remember { mutableStateOf("") }

    val guard=remember{BackupRequestGuard()}
    fun clearSecret(){password="";repeatPassword=""}
    DisposableEffect(guard){onDispose{guard.clear();clearSecret()}}
    fun cancelRequest(ticket:BackupRequestGuard.Ticket,message:String=""){
        if(guard.finish(ticket)){clearSecret();busy=false;visible=false;status=message}
    }

    fun runBackup(ticket:BackupRequestGuard.Ticket,stage:BackupStage,operation:suspend(CharArray)->Unit) {
        if(guard.current(stage)!==ticket)return
        if(!BackupRequestGuard.validSecret(ticket.restoring,password,repeatPassword)){
            cancelRequest(ticket,context.getString(R.string.backup_secret_lost));return
        }
        if(!guard.advance(ticket,stage,BackupStage.RUNNING))return
        val secret=password.toCharArray()
        clearSecret();visible=false;busy=true;status=""
        scope.launch(start=CoroutineStart.UNDISPATCHED) {
            try {
                withContext(Dispatchers.IO){operation(secret)}
                if(guard.current(BackupStage.RUNNING)===ticket){
                    if(ticket.restoring)refresh()
                    status=if(ticket.restoring)context.getString(R.string.backup_restored) else context.getString(R.string.backup_saved)
                }
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){
                if(guard.current(BackupStage.RUNNING)===ticket)
                    status=if(ticket.restoring)context.getString(R.string.backup_restore_error)
                        else context.getString(R.string.backup_save_error)
            }finally{
                secret.fill('\u0000')
                if(guard.finish(ticket))busy=false
            }
        }
    }

    fun drive(ticket:BackupRequestGuard.Ticket,stage:BackupStage,token:String?) {
        if(guard.current(stage)!==ticket)return
        if(token.isNullOrBlank()){
            cancelRequest(ticket,context.getString(R.string.backup_drive_auth_error));return
        }
        runBackup(ticket,stage){secret->
            val driveBackup=DriveBackup(token)
            if(ticket.restoring)driveBackup.restore(ticket.category){ChatBackupEnvelope.restore(it,secret){version,data->
                when(version){5->store.restoreBackupV5(data,localPin);4->store.restoreBackupV4(data,localPin);3->store.restoreBackupV3(data,localPin);else->store.restoreBackup(data)}
            }}
            else BackupExport.staged(context.cacheDir,ChatBackupEnvelope.MAX_ENCRYPTED_BYTES.toLong(),{output->
                ChatBackupEnvelope.write(output,secret){store.writeBackupV5(it,ticket.category,localPin)}
            }){length,input->driveBackup.upload(ticket.category,length,input)}
        }
    }

    val authorization=Identity.getAuthorizationClient(context)
    val authorize=rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()){result->
        val ticket=guard.current(BackupStage.RESOLUTION)?:return@rememberLauncherForActivityResult
        if(result.resultCode==Activity.RESULT_OK){
            val token=runCatching{authorization.getAuthorizationResultFromIntent(result.data).accessToken}.getOrNull()
            drive(ticket,BackupStage.RESOLUTION,token)
        }else cancelRequest(ticket,context.getString(R.string.backup_drive_cancel))
    }
    val chooseAccount=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){result->
        val ticket=guard.current(BackupStage.ACCOUNT)?:return@rememberLauncherForActivityResult
        val name=result.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
        if(result.resultCode!=Activity.RESULT_OK || name.isNullOrBlank())cancelRequest(ticket)
        else if(guard.advance(ticket,BackupStage.ACCOUNT,BackupStage.AUTHORIZE)){
            try{
                val request=AuthorizationRequest.builder().setAccount(Account(name,"com.google"))
                    .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.appdata"))).build()
                authorization.authorize(request).addOnSuccessListener{result->
                    if(guard.current(BackupStage.AUTHORIZE)===ticket){
                        val pending=result.pendingIntent
                        if(result.hasResolution()){
                            if(pending==null)cancelRequest(ticket,context.getString(R.string.backup_drive_auth_error))
                            else if(guard.advance(ticket,BackupStage.AUTHORIZE,BackupStage.RESOLUTION)){
                                try{authorize.launch(IntentSenderRequest.Builder(pending.intentSender).build())}
                                catch(_:Exception){cancelRequest(ticket,context.getString(R.string.backup_drive_resolution))}
                            }
                        }else drive(ticket,BackupStage.AUTHORIZE,result.accessToken)
                    }
                }.addOnFailureListener{
                    if(guard.current(BackupStage.AUTHORIZE)===ticket)
                        cancelRequest(ticket,context.getString(R.string.backup_drive_fallback))
                }
            }catch(_:Exception){cancelRequest(ticket,context.getString(R.string.backup_drive_error))}
        }
    }
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){uri->
        val ticket=guard.current(BackupStage.SAVE)?:return@rememberLauncherForActivityResult
        if(uri==null)cancelRequest(ticket)
        else runBackup(ticket,BackupStage.SAVE){secret->
            BackupExport.staged(context.cacheDir,ChatBackupEnvelope.MAX_ENCRYPTED_BYTES.toLong(),{output->
                ChatBackupEnvelope.write(output,secret){store.writeBackupV5(it,ticket.category,localPin)}
            }){length,input->
                requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).use{output->
                    BackupExport.copyExact(input,output,length)
                }
            }
        }
    }
    val load=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        val ticket=guard.current(BackupStage.LOAD)?:return@rememberLauncherForActivityResult
        if(uri==null)cancelRequest(ticket)
        else runBackup(ticket,BackupStage.LOAD){secret->
            requireNotNull(context.contentResolver.openInputStream(uri)).use{
                ChatBackupEnvelope.restore(it,secret){version,data->
                    when(version){5->store.restoreBackupV5(data,localPin);4->store.restoreBackupV4(data,localPin);3->store.restoreBackupV3(data,localPin);else->store.restoreBackup(data)}
                }
            }
        }
    }

    Row {
        TextButton(enabled = !busy, onClick = { restoring = false; visible = true }) { Text(context.getString(R.string.backup_action)) }
        TextButton(enabled = !busy, onClick = { restoring = true; visible = true }) { Text(context.getString(R.string.restore_action)) }
    }
    if (busy) Text(context.getString(R.string.backup_busy))
    if (status.isNotBlank()) Text(status)
    if (visible) {
        val ready = BackupRequestGuard.validSecret(restoring,password,repeatPassword)
        AlertDialog(
            onDismissRequest = { if (!busy) { visible = false; password = ""; repeatPassword = "" } },
            title = { Text(if (restoring) context.getString(R.string.backup_restore_title) else context.getString(R.string.backup_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (restoring) context.getString(R.string.backup_restore_note)
                        else context.getString(R.string.backup_scope_note)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(1 to context.getString(R.string.backup_messages), 2 to context.getString(R.string.backup_images), 3 to context.getString(R.string.backup_full)).forEach { (value, title) ->
                            FilterChip(selected = mode == value, enabled=!busy,onClick = { mode = value }, label = { Text(title) })
                        }
                    }
                    OutlinedTextField(
                        password, { password = it.take(128) },enabled=!busy,
                        label = { Text(context.getString(R.string.backup_phrase)) }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation()
                    )
                    if (!restoring) OutlinedTextField(
                        repeatPassword, { repeatPassword = it.take(128) },enabled=!busy,
                        label = { Text(context.getString(R.string.backup_repeat)) }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation()
                    )
                    Text(context.getString(R.string.backup_limits),
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Button(enabled = ready && !busy, onClick = {
                    val ticket=guard.begin(restoring,mode,BackupStage.ACCOUNT,password,repeatPassword)
                    if(ticket!=null){
                        busy=true
                        try{
                            chooseAccount.launch(AccountManager.newChooseAccountIntent(null,null,arrayOf("com.google"),null,null,null,null))
                        }catch(_:Exception){cancelRequest(ticket,context.getString(R.string.backup_picker_error))}
                    }
                }) { Text("Google Drive") }
            },
            dismissButton = {
                TextButton(enabled = ready && !busy, onClick = {
                    val stage=if(restoring)BackupStage.LOAD else BackupStage.SAVE
                    val ticket=guard.begin(restoring,mode,stage,password,repeatPassword)
                    if(ticket!=null){
                        busy=true
                        try{
                            if(ticket.restoring)load.launch(arrayOf("*/*"))
                            else save.launch("HF_Caller-${System.currentTimeMillis()}.hfc")
                        }catch(_:Exception){cancelRequest(ticket,context.getString(R.string.file_picker_error))}
                    }
                }) { Text(context.getString(R.string.backup_file)) }
            }
        )
    }
}
