package com.hfcaller

import android.accounts.Account
import android.accounts.AccountManager
import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope

/** Reusable explicit account selection, appData-only authorization and ticket-checked result.
 * The caller owns passwords, transactional restore, error reporting and disposal of its guard. */
@Composable
internal fun rememberBackupDriveLauncher(
    guard:BackupRequestGuard,
    onAuthorized:(BackupRequestGuard.Ticket,BackupStage,String)->Unit,
    onError:(BackupRequestGuard.Ticket,String)->Unit
):(BackupRequestGuard.Ticket)->Unit {
    val context=LocalContext.current
    val authorized by rememberUpdatedState(onAuthorized)
    val failed by rememberUpdatedState(onError)
    val authorization=remember(context){Identity.getAuthorizationClient(context)}
    fun accept(ticket:BackupRequestGuard.Ticket,stage:BackupStage,token:String?){
        if(guard.current(stage)!==ticket)return
        if(token.isNullOrBlank())failed(ticket,context.getString(R.string.backup_drive_auth_error))
        else authorized(ticket,stage,token)
    }
    val resolution=rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()){result->
        val ticket=guard.current(BackupStage.RESOLUTION)?:return@rememberLauncherForActivityResult
        if(result.resultCode==Activity.RESULT_OK){
            val token=runCatching{authorization.getAuthorizationResultFromIntent(result.data).accessToken}.getOrNull()
            accept(ticket,BackupStage.RESOLUTION,token)
        }else failed(ticket,context.getString(R.string.backup_drive_cancel))
    }
    val account=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){result->
        val ticket=guard.current(BackupStage.ACCOUNT)?:return@rememberLauncherForActivityResult
        val name=result.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
        if(result.resultCode!=Activity.RESULT_OK || name.isNullOrBlank()){
            failed(ticket,context.getString(R.string.backup_drive_cancel))
        }else if(guard.advance(ticket,BackupStage.ACCOUNT,BackupStage.AUTHORIZE)){
            try{
                val request=AuthorizationRequest.builder().setAccount(Account(name,"com.google"))
                    .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.appdata"))).build()
                authorization.authorize(request).addOnSuccessListener{result->
                    if(guard.current(BackupStage.AUTHORIZE)===ticket){
                        if(result.hasResolution()){
                            val pending=result.pendingIntent
                            if(pending==null)failed(ticket,context.getString(R.string.backup_drive_auth_error))
                            else if(guard.advance(ticket,BackupStage.AUTHORIZE,BackupStage.RESOLUTION)){
                                try{resolution.launch(IntentSenderRequest.Builder(pending.intentSender).build())}
                                catch(_:Exception){failed(ticket,context.getString(R.string.backup_drive_resolution))}
                            }
                        }else accept(ticket,BackupStage.AUTHORIZE,result.accessToken)
                    }
                }.addOnFailureListener{
                    if(guard.current(BackupStage.AUTHORIZE)===ticket)
                        failed(ticket,context.getString(R.string.backup_drive_fallback))
                }
            }catch(_:Exception){failed(ticket,context.getString(R.string.backup_drive_error))}
        }
    }
    return {ticket->
        if(guard.current(BackupStage.ACCOUNT)===ticket){
            try{account.launch(AccountManager.newChooseAccountIntent(null,null,arrayOf("com.google"),null,null,null,null))}
            catch(_:Exception){failed(ticket,context.getString(R.string.backup_picker_error))}
        }
    }
}
