package com.hfcaller

import android.provider.OpenableColumns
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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun LargeFilePanel(peer:Peer, runtime:LargeFileRuntime, connection:DirectConnection,
                            updates:Int, close:()->Unit) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var sent by remember { mutableStateOf(emptyList<FileSendProgress>()) }
    var received by remember { mutableStateOf(emptyList<FileReceiveProgress>()) }
    var busy by remember { mutableStateOf(false) }
    var version by remember { mutableStateOf(0) }
    var status by remember { mutableStateOf("") }
    var export by remember { mutableStateOf<LargeFileManifest?>(null) }
    var archive by remember { mutableStateOf<LargeFileManifest?>(null) }
    var picking by remember(peer.pin){mutableStateOf(false)}

    fun action(block:suspend ()->Unit) {
        if(busy)return
        busy=true
        scope.launch {
            try { block();version++;status="" }
            catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){status=context.getString(R.string.transfer_action_error)}
            finally {busy=false}
        }
    }

    val picker=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val requested=picking;picking=false
        if(requested && uri!=null) action {
            withContext(Dispatchers.IO) {
                val resolver=context.contentResolver
                val meta=resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE),
                    null,null,null)?.use { cursor ->
                    require(cursor.moveToFirst() && !cursor.isNull(1))
                    cursor.getString(0) to cursor.getLong(1)
                } ?: error("Unknown size")
                require(meta.second in 1..LargeFileCodec.MAX_FILE)
                requireNotNull(resolver.openInputStream(uri)).use {
                    runtime.send.stage(it,meta.second,meta.first,resolver.getType(uri),peer.pin)
                }
            }
        }
    }
    val exporter=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val m=export
        export=null
        if(uri!=null && m!=null) action {
            withContext(Dispatchers.IO) {
                runtime.receive.exportReviewed(m){
                    requireNotNull(context.contentResolver.openOutputStream(uri,"wt"))
                }
            }
        }
    }
    LaunchedEffect(updates,version) {
        try {
            val result=withContext(Dispatchers.IO){runtime.send.list(peer.pin) to runtime.receive.list(peer.pin)}
            sent=result.first;received=result.second
        } catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){status=context.getString(R.string.transfer_load_error)}
    }
    archive?.let{manifest->
        LargeFileArchivePanel(runtime.receive,manifest){archive=null;version++}
        return
    }
    Row {
        TextButton(enabled=!busy && !picking && export==null,onClick=close){Text(context.getString(R.string.ui_back))}
        TextButton(enabled=!busy && !picking && export==null,onClick={
            picking=true
            try{picker.launch("*/*")}catch(_:Exception){picking=false;status=context.getString(R.string.file_picker_error)}
        }){Text(context.getString(R.string.file_choose))}
    }
    Text(context.getString(R.string.transfer_title,peer.name),style=MaterialTheme.typography.titleLarge)
    Text(context.getString(R.string.transfer_note))
    if(status.isNotBlank())Text(status,color=MaterialTheme.colorScheme.error)
    LazyColumn(Modifier.heightIn(max=440.dp)) {
        item {Text(context.getString(R.string.transfer_sent),style=MaterialTheme.typography.titleMedium)}
        items(sent,key={"s:"+it.manifest.transferId}){item->
            val m=item.manifest
            val active=runtime.active(peer.pin,m.transferId)
            Column {
                Text(m.name+" · "+m.size+" B")
                Text(context.getString(R.string.transfer_acked_count,item.acknowledged.size,m.chunkHashes.size))
                Text(when(item.state){
                    FileSendState.STAGED->context.getString(R.string.transfer_wait_offer)
                    FileSendState.REMOTE_ACCEPTED->context.getString(R.string.transfer_resume_ready)
                    FileSendState.CHUNKS_ACKED->context.getString(R.string.transfer_verify_wait)
                    FileSendState.COMPLETE->context.getString(R.string.transfer_complete)
                    FileSendState.CANCELLED->if(item.remoteCancelConfirmed) context.getString(R.string.transfer_cancel_confirmed) else context.getString(R.string.transfer_cancel_unconfirmed)
                })
                if(item.state!=FileSendState.COMPLETE && item.state!=FileSendState.CANCELLED)Row {
                    if(active)TextButton(onClick={runtime.requestPause(peer.pin,m.transferId);version++}){Text(context.getString(R.string.transfer_pause))}
                    else TextButton(enabled=!busy,onClick={connection.sendLargeFile(peer.pin,m.transferId);version++}){Text(context.getString(R.string.transfer_offer_resume))}
                    TextButton(enabled=!busy && !active,onClick={
                        action{withContext(Dispatchers.IO){runtime.send.cancel(peer.pin,m.transferId)}}
                    }){Text(context.getString(R.string.transfer_cancel_local))}
                }
                if(item.state==FileSendState.CANCELLED && !item.remoteCancelConfirmed) {
                    TextButton(enabled=!busy && !active,onClick={connection.cancelRemoteLargeFile(peer.pin,m.transferId);version++}) {
                        Text(context.getString(R.string.transfer_cancel_retry))
                    }
                }
            }
        }
        item {Text(context.getString(R.string.transfer_received),style=MaterialTheme.typography.titleMedium)}
        items(received,key={"r:"+it.manifest.transferId}){item->
            val m=item.manifest
            Column {
                Text(m.name+" · "+m.size+" B")
                Text(context.getString(R.string.transfer_received_count,item.received.size,m.chunkHashes.size))
                Text(when(item.state){
                    FileReceiveState.OFFERED->context.getString(R.string.transfer_wait_accept)
                    FileReceiveState.ACCEPTED->context.getString(R.string.transfer_accepted)
                    FileReceiveState.COMPLETE->context.getString(R.string.transfer_verified)
                    FileReceiveState.CANCELLED->context.getString(R.string.transfer_cancelled)
                })
                Row {
                    if(item.state==FileReceiveState.OFFERED)Button(enabled=!busy,onClick={
                        action{withContext(Dispatchers.IO){runtime.receive.accept(m)}}
                    }){Text(context.getString(R.string.transfer_accept))}
                    if(item.state==FileReceiveState.COMPLETE)TextButton(enabled=!busy && !picking && export==null,onClick={
                        export=m
                        try{exporter.launch(m.name)}catch(_:Exception){export=null;status=context.getString(R.string.file_save_picker_error)}
                    }){Text(context.getString(R.string.file_save_action))}
                    if(item.state==FileReceiveState.COMPLETE)TextButton(enabled=!busy && !picking && export==null,onClick={archive=m}){
                        Text(context.getString(R.string.archive_copy))
                    }
                    if(item.state!=FileReceiveState.CANCELLED)TextButton(enabled=!busy,onClick={
                        action{withContext(Dispatchers.IO){runtime.receive.cancel(peer.pin,m.transferId)}}
                    }){Text(context.getString(R.string.transfer_delete))}
                }
            }
        }
    }
}
