package com.hfcaller

import android.app.Activity
import android.media.projection.MediaProjectionManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

@Composable
internal fun ScreenShareButton(connection:DirectConnection,peer:Peer,enabled:Boolean){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var review by remember(peer.pin){mutableStateOf(false)}
    var pending by remember{mutableStateOf<ScreenShareConsent.Request?>(null)}
    var preparing by remember{mutableStateOf(false)}
    var error by remember(peer.pin){mutableStateOf("")}
    val share by connection.screenShare.view.collectAsState()
    DisposableEffect(peer.pin){onDispose{pending?.let{connection.screenShare.cancelConsent(it.id)}}}
    val consent=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){result->
        val request=pending;pending=null
        if(request!=null){
            if(result.resultCode==Activity.RESULT_OK && result.data!=null && request.pin==peer.pin && enabled){
                try{ContextCompat.startForegroundService(context,ScreenShareService.intent(context,request,requireNotNull(result.data)))}
                catch(_:Exception){connection.screenShare.cancelConsent(request.id);error=context.getString(R.string.screen_start_error)}
            }else{connection.screenShare.cancelConsent(request.id);error=context.getString(R.string.screen_permission_denied)}
        }
    }
    TextButton(enabled=enabled && share==null && pending==null && !preparing,onClick={review=true}){Text(stringResource(R.string.screen_share))}
    if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
    if(review)AlertDialog(onDismissRequest={review=false},title={Text(stringResource(R.string.screen_review,peer.name))},
        text={Text(stringResource(R.string.screen_review_body))},
        confirmButton={Button(onClick={
            review=false;preparing=true;error=""
            scope.launch{
                try{
                    val request=withContext(Dispatchers.IO){connection.prepareScreenShare(peer.pin)}
                    if(request==null){error=context.getString(R.string.screen_unavailable);return@launch}
                    pending=request
                    val manager=requireNotNull(context.getSystemService(MediaProjectionManager::class.java))
                    consent.launch(manager.createScreenCaptureIntent())
                }catch(cancelled:kotlinx.coroutines.CancellationException){pending?.let{connection.screenShare.cancelConsent(it.id)};pending=null;throw cancelled}
                catch(_:Exception){pending?.let{connection.screenShare.cancelConsent(it.id)};pending=null;error=context.getString(R.string.screen_permission_error)}
                finally{preparing=false}
            }
        }){Text(stringResource(R.string.screen_request_permission))}},
        dismissButton={TextButton(onClick={review=false}){Text(stringResource(R.string.ui_cancel))}})
}

/** Return true when the accepted inbound share owns the visible viewer. */
@Composable
internal fun ScreenShareStatusPanel(connection:DirectConnection):Boolean{
    val state by connection.screenShare.view.collectAsState()
    val current=state?:return false
    val lease=current.lease
    val frame=current.frame
    if(!lease.outgoing && !current.accepted){
        AlertDialog(onDismissRequest={connection.screenShare.answer(lease,false)},
            title={Text(stringResource(R.string.screen_incoming_title))},
            text={Text(stringResource(R.string.screen_incoming_body,lease.name))},
            confirmButton={Button(onClick={connection.screenShare.answer(lease,true)}){Text(stringResource(R.string.screen_accept))}},
            dismissButton={TextButton(onClick={connection.screenShare.answer(lease,false)}){Text(stringResource(R.string.ui_decline))}})
    }else{
        Column{
            Text(if(lease.outgoing) {
                if(current.accepted)stringResource(R.string.screen_sharing_with,lease.name) else stringResource(R.string.screen_waiting_for,lease.name)
            }else stringResource(R.string.screen_viewing,lease.name),style=MaterialTheme.typography.titleMedium)
            TextButton(onClick={connection.screenShare.finish(lease)}){Text(stringResource(R.string.screen_stop))}
            if(!lease.outgoing && current.accepted){
                var image by remember(lease,frame){mutableStateOf<Bitmap?>(null)}
                LaunchedEffect(lease,frame){
                    val bytes=frame
                    image=if(bytes==null)null else withContext(Dispatchers.Default){
                        if(ScreenCaptureSource.boundedJpeg(bytes))BitmapFactory.decodeByteArray(bytes,0,bytes.size)else null
                    }
                }
                if(image==null)Text(stringResource(R.string.screen_waiting_frame))
                else Image(requireNotNull(image).asImageBitmap(),stringResource(R.string.screen_content_description),Modifier.fillMaxWidth().heightIn(max=480.dp))
            }
        }
    }
    return !lease.outgoing && current.accepted
}
