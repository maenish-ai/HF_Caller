package com.hfcaller

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class LocalStorageUsage(val count:Int,val bytes:Long,val mediaBytes:Long,val queuedBytes:Long)
private fun mib(value:Long)=String.format(java.util.Locale.ROOT,"%.2f MiB",value/1048576.0)

@Composable
internal fun StorageOverviewPanel(store:ChatStore,files:LargeFileRuntime,updates:Int,close:()->Unit){
    val context=LocalContext.current
    var usage by remember{mutableStateOf<Triple<LocalStorageUsage,Long,Long>?>(null)}
    var failed by remember{mutableStateOf(false)}
    var archives by remember{mutableStateOf(false)}
    var archiveBytes by remember{mutableStateOf(0L)}
    LaunchedEffect(updates,archives){
        try{
            usage=withContext(Dispatchers.IO){Triple(store.storageUsage(),files.send.storedPayloadBytes(),files.receive.storedPayloadBytes())}
            archiveBytes=withContext(Dispatchers.IO){files.receive.archivedPayloadBytes()}
            failed=false
        }catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){failed=true}
    }
    if(archives){LargeFileArchivePanel(files.receive,null){archives=false};return}
    TextButton(onClick=close){Text(context.getString(R.string.ui_back))}
    Text(context.getString(R.string.storage_title),style=MaterialTheme.typography.titleLarge)
    TextButton(onClick={archives=true}){Text(context.getString(R.string.storage_archive))}
    if(failed)Text(context.getString(R.string.storage_error))
    else usage?.let{(chat,sent,received)->
        Text(context.getString(R.string.storage_count,chat.count))
        Text(context.getString(R.string.storage_messages,mib(chat.bytes)))
        Text(context.getString(R.string.storage_media,mib(chat.mediaBytes)))
        Text(context.getString(R.string.storage_queue,mib(chat.queuedBytes)))
        Text(context.getString(R.string.storage_sent,mib(sent)))
        Text(context.getString(R.string.storage_received,mib(received)))
        Text(context.getString(R.string.storage_restored,mib(archiveBytes)))
    }?:Text(context.getString(R.string.storage_loading))
    Text(context.getString(R.string.storage_note))
}

@Composable
internal fun MediaGalleryPanel(peer:Peer,store:ChatStore,updates:Int,refresh:()->Unit,close:()->Unit){
    val scope=rememberCoroutineScope()
    val context=LocalContext.current
    var pages by remember{mutableStateOf(emptyList<MessageCursor>())}
    var rows by remember{mutableStateOf(emptyList<Message>())}
    var busy by remember{mutableStateOf(false)}
    var loading by remember{mutableStateOf(true)}
    var error by remember{mutableStateOf("")}
    var remove by remember{mutableStateOf<Message?>(null)}
    var exporting by remember{mutableStateOf<Message?>(null)}
    fun action(block:suspend()->Unit){
        if(busy)return
        busy=true
        scope.launch{
            try{block();error=""}
            catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){error=context.getString(R.string.media_action_error)}
            finally{busy=false}
        }
    }
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){uri->
        val reviewed=exporting;exporting=null
        if(uri!=null&&reviewed!=null)action{
            withContext(Dispatchers.IO){
                val current=store.currentMedia(reviewed)
                val bytes=if(current.kind==DirectConnection.FILE)AttachmentCodec.decode(current.bytes).bytes else current.bytes
                requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).use{it.write(bytes)}
            }
        }
    }
    LaunchedEffect(updates,pages){
        loading=true
        try{rows=withContext(Dispatchers.IO){store.mediaPage(peer.pin,pages.lastOrNull())};error=""}
        catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){rows=emptyList();error=context.getString(R.string.media_load_error)}
        finally{loading=false}
    }
    TextButton(enabled=!busy,onClick=close){Text(context.getString(R.string.ui_back))}
    Text(context.getString(R.string.media_title,peer.name),style=MaterialTheme.typography.titleLarge)
    if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
    Row{
        TextButton(enabled=!loading && !busy && rows.size==8,onClick={pages=pages+MessageCursor(rows.last())}){Text(context.getString(R.string.ui_older))}
        TextButton(enabled=!loading && !busy && pages.isNotEmpty(),onClick={pages=pages.dropLast(1)}){Text(context.getString(R.string.ui_newer))}
    }
    if(loading)Text(context.getString(R.string.ui_loading))
    else if(rows.isEmpty())Text(context.getString(R.string.media_empty))
    LazyColumn(Modifier.heightIn(max=480.dp)){
        items(if(loading)emptyList()else rows,key={"${it.outgoing}-${it.id}"}){message->
            Column{
                val attachment=remember(message){if(message.kind==DirectConnection.FILE)runCatching{AttachmentCodec.decode(message.bytes)}.getOrNull()else null}
                var preview by remember(message){mutableStateOf<android.graphics.Bitmap?>(null)}
                LaunchedEffect(message){
                    if(message.kind==DirectConnection.IMAGE)preview=withContext(Dispatchers.Default){safeBitmap(message.bytes)}
                }
                preview?.let{Image(it.asImageBitmap(),context.getString(R.string.media_image_description),Modifier.heightIn(max=140.dp))}
                Text((attachment?.name?:if(message.kind==DirectConnection.IMAGE)context.getString(R.string.media_image) else context.getString(R.string.media_invalid_file))+" · "+mib(message.bytes.size.toLong()))
                if(!message.delivered)Text(context.getString(R.string.media_pending))
                Row{
                    TextButton(enabled=!busy&&exporting==null,onClick={
                        exporting=message
                        try{export.launch(attachment?.name?:if(message.kind==DirectConnection.IMAGE)"image.jpg" else "attachment.bin")}
                        catch(_:Exception){exporting=null;error=context.getString(R.string.file_save_picker_error)}
                    }){Text(context.getString(R.string.media_save_copy))}
                    TextButton(enabled=!busy && message.delivered,onClick={remove=message}){Text(context.getString(R.string.media_delete_local))}
                }
            }
        }
    }
    remove?.let{message->
        AlertDialog(onDismissRequest={remove=null},title={Text(context.getString(R.string.media_delete_title))},
            text={Text(context.getString(R.string.media_delete_note))},
            confirmButton={TextButton(onClick={
                remove=null
                action{withContext(Dispatchers.IO){store.deleteDeliveredMedia(message)};pages=emptyList();refresh()}
            }){Text(context.getString(R.string.ui_delete))}},dismissButton={TextButton(onClick={remove=null}){Text(context.getString(R.string.ui_cancel))}})
    }
}
