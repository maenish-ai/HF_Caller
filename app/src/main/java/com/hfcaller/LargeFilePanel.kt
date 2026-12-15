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
            catch(_:Exception){status="تعذّرت العملية. تحقق من الربط وحجم الملف والمساحة."}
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
        catch(_:Exception){status="تعذّر تحميل الملفات."}
    }
    archive?.let{manifest->
        LargeFileArchivePanel(runtime.receive,manifest){archive=null;version++}
        return
    }
    Row {
        TextButton(enabled=!busy && !picking && export==null,onClick=close){Text("رجوع")}
        TextButton(enabled=!busy && !picking && export==null,onClick={
            picking=true
            try{picker.launch("*/*")}catch(_:Exception){picking=false;status="تعذّر فتح اختيار الملف."}
        }){Text("اختيار ملف")}
    }
    Text("ملفات كبيرة · ${peer.name}",style=MaterialTheme.typography.titleLarge)
    Text("حتى 32 MiB. اختر ملفاً ثم اضغط عرض/استئناف. يجب قبول الملف في شاشة المستلم أولاً.")
    if(status.isNotBlank())Text(status,color=MaterialTheme.colorScheme.error)
    LazyColumn(Modifier.heightIn(max=440.dp)) {
        item {Text("المرسلة",style=MaterialTheme.typography.titleMedium)}
        items(sent,key={"s:"+it.manifest.transferId}){item->
            val m=item.manifest
            val active=runtime.active(peer.pin,m.transferId)
            Column {
                Text(m.name+" · "+m.size+" B")
                Text("الأجزاء المؤكدة: ${item.acknowledged.size}/${m.chunkHashes.size}")
                Text(when(item.state){
                    FileSendState.STAGED->"بانتظار العرض أو القبول"
                    FileSendState.REMOTE_ACCEPTED->"جاهز للاستئناف"
                    FileSendState.CHUNKS_ACKED->"بانتظار التحقق النهائي"
                    FileSendState.COMPLETE->"مكتمل"
                    FileSendState.CANCELLED->if(item.remoteCancelConfirmed) "ملغى · أكّد المستلم" else "ملغى محلياً · الإلغاء البعيد غير مؤكد"
                })
                if(item.state!=FileSendState.COMPLETE && item.state!=FileSendState.CANCELLED)Row {
                    if(active)TextButton(onClick={runtime.requestPause(peer.pin,m.transferId);version++}){Text("إيقاف مؤقت")}
                    else TextButton(enabled=!busy,onClick={connection.sendLargeFile(peer.pin,m.transferId);version++}){Text("عرض/استئناف")}
                    TextButton(enabled=!busy && !active,onClick={
                        action{withContext(Dispatchers.IO){runtime.send.cancel(peer.pin,m.transferId)}}
                    }){Text("إلغاء محلي")}
                }
                if(item.state==FileSendState.CANCELLED && !item.remoteCancelConfirmed) {
                    TextButton(enabled=!busy && !active,onClick={connection.cancelRemoteLargeFile(peer.pin,m.transferId);version++}) {
                        Text("إبلاغ المستلم بالإلغاء / إعادة المحاولة")
                    }
                }
            }
        }
        item {Text("الواردة",style=MaterialTheme.typography.titleMedium)}
        items(received,key={"r:"+it.manifest.transferId}){item->
            val m=item.manifest
            Column {
                Text(m.name+" · "+m.size+" B")
                Text("الأجزاء المحفوظة: ${item.received.size}/${m.chunkHashes.size}")
                Text(when(item.state){
                    FileReceiveState.OFFERED->"بانتظار موافقتك"
                    FileReceiveState.ACCEPTED->"تم القبول"
                    FileReceiveState.COMPLETE->"مكتمل ومتحقق"
                    FileReceiveState.CANCELLED->"ملغى"
                })
                Row {
                    if(item.state==FileReceiveState.OFFERED)Button(enabled=!busy,onClick={
                        action{withContext(Dispatchers.IO){runtime.receive.accept(m)}}
                    }){Text("قبول")}
                    if(item.state==FileReceiveState.COMPLETE)TextButton(enabled=!busy && !picking && export==null,onClick={
                        export=m
                        try{exporter.launch(m.name)}catch(_:Exception){export=null;status="تعذّر فتح الحفظ."}
                    }){Text("حفظ الملف")}
                    if(item.state==FileReceiveState.COMPLETE)TextButton(enabled=!busy && !picking && export==null,onClick={archive=m}){
                        Text("نسخة مشفّرة")
                    }
                    if(item.state!=FileReceiveState.CANCELLED)TextButton(enabled=!busy,onClick={
                        action{withContext(Dispatchers.IO){runtime.receive.cancel(peer.pin,m.transferId)}}
                    }){Text("إلغاء/حذف")}
                }
            }
        }
    }
}
