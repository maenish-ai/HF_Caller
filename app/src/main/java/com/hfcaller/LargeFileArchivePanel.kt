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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Restored files are read-only history, never live offers or transfer queues. */
@Composable
internal fun LargeFileArchivePanel(store:LargeFileReceiveStore,live:LargeFileManifest?,close:()->Unit){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val guard=remember{BackupRequestGuard()}
    DisposableEffect(guard){onDispose{guard.clear()}}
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
    fun cancel(ticket:BackupRequestGuard.Ticket){
        if(guard.finish(ticket)){clearSecret();busy=false;dialog=false}
    }
    fun runFile(ticket:BackupRequestGuard.Ticket,stage:BackupStage,block:suspend(CharArray)->Unit){
        if(guard.current(stage)!==ticket)return
        if(!BackupRequestGuard.validSecret(ticket.restoring,password,repeatPassword)){cancel(ticket);return}
        if(!guard.advance(ticket,stage,BackupStage.RUNNING))return
        val secret=password.toCharArray();clearSecret();dialog=false
        scope.launch{
            try{
                withContext(Dispatchers.IO){block(secret)}
                if(guard.current(BackupStage.RUNNING)===ticket){refresh++;status="تمت العملية بنجاح."}
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){if(guard.current(BackupStage.RUNNING)===ticket)status="تعذّرت العملية. تحقق من العبارة وسلامة الملف والمساحة."}
            finally{secret.fill('\u0000');if(guard.finish(ticket))busy=false}
        }
    }
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){uri->
        val ticket=guard.current(BackupStage.SAVE)?:return@rememberLauncherForActivityResult
        val file=live?:selected
        if(uri==null || file==null)cancel(ticket)
        else runFile(ticket,BackupStage.SAVE){secret->
            BackupExport.staged(context.cacheDir,LargeFileArchiveCodec.MAX_ARCHIVE,{out->
                if(live!=null)store.writeLiveArchive(file,secret,out)else store.writeArchivedFile(file,secret,out)
            }){length,input->requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).use{out->check(input.copyTo(out)==length)}}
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
                status="تم حفظ الملف غير المشفّر في المكان المختار."
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){status="تعذّر حفظ الملف."}
            finally{busy=false}
        }else if(file!=null)busy=false
    }
    LaunchedEffect(refresh){
        if(live==null)try{rows=withContext(Dispatchers.IO){store.archives()}}
        catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){status="تعذّر تحميل الأرشيف."}
    }
    TextButton(enabled=!busy,onClick=close){Text("رجوع")}
    Text("أرشيف الملفات الكبيرة",style=MaterialTheme.typography.titleLarge)
    Text("ملف مشفّر منفصل حتى 32 MiB؛ لا تُعاد صلاحيات الربط أو النقل. الملفات المستعادة محفوظة محلياً للقراءة فقط.")
    if(status.isNotBlank())Text(status)
    if(live!=null){
        Text(live.name)
        TextButton(enabled=!busy,onClick={restoring=false;clearSecret();dialog=true}){Text("تصدير نسخة مشفّرة")}
    }else{
        TextButton(enabled=!busy,onClick={restoring=true;clearSecret();dialog=true}){Text("استيراد ملف مشفّر")}
        LazyColumn(Modifier.heightIn(max=380.dp)){
            items(rows,key={it.senderPin+":"+it.recipientPin+":"+it.transferId}){file->
                Column{
                    Text(file.name+" · "+file.size+" B")
                    Text("المصدر "+file.senderPin.take(12),style=MaterialTheme.typography.labelSmall)
                    Row{
                        TextButton(enabled=!busy,onClick={selected=file;restoring=false;clearSecret();dialog=true}){Text("نسخة مشفّرة")}
                        TextButton(enabled=!busy,onClick={
                            plain=file;busy=true
                            try{export.launch(file.name)}catch(_:Exception){plain=null;busy=false;status="تعذّر فتح الحفظ."}
                        }){Text("حفظ الملف")}
                        TextButton(enabled=!busy,onClick={remove=file}){Text("حذف")}
                    }
                }
            }
        }
    }
    remove?.let{file->AlertDialog(onDismissRequest={remove=null},title={Text("حذف الملف المستعاد؟")},
        text={Text("يحذف الأرشيف المحلي فقط، ولا يحذف الملف الأصلي أو نسخه المصدّرة.")},
        confirmButton={Button(onClick={
            remove=null;busy=true
            scope.launch{
                try{withContext(Dispatchers.IO){store.deleteArchive(file)};refresh++;status="تم حذف الملف المستعاد."}
                catch(cancelled:CancellationException){throw cancelled}
                catch(_:Exception){status="تعذّر الحذف."}
                finally{busy=false}
            }
        }){Text("حذف")}},dismissButton={TextButton(onClick={remove=null}){Text("إلغاء")}})}
    if(dialog)AlertDialog(onDismissRequest={if(!busy){dialog=false;clearSecret()}},
        title={Text(if(restoring)"استيراد ملف مشفّر" else "تصدير ملف مشفّر")},
        text={Column{
            Text("احفظ عبارة الاسترداد في مكان آمن. 12 حرفاً على الأقل.")
            OutlinedTextField(password,{password=it.take(128)},enabled=!busy,label={Text("عبارة الاسترداد")},singleLine=true,visualTransformation=PasswordVisualTransformation())
            if(!restoring)OutlinedTextField(repeatPassword,{repeatPassword=it.take(128)},enabled=!busy,label={Text("تأكيد العبارة")},singleLine=true,visualTransformation=PasswordVisualTransformation())
        }},
        confirmButton={Button(enabled=!busy&&BackupRequestGuard.validSecret(restoring,password,repeatPassword),onClick={
            val stage=if(restoring)BackupStage.LOAD else BackupStage.SAVE
            val ticket=guard.begin(restoring,3,stage,password,repeatPassword)
            if(ticket!=null){
                busy=true
                try{if(restoring)load.launch(arrayOf("*/*"))else save.launch("HF_Caller-file-${System.currentTimeMillis()}.hfla")}
                catch(_:Exception){cancel(ticket);status="تعذّر فتح اختيار الملف."}
            }
        }){Text("اختيار ملف")}},
        dismissButton={TextButton(enabled=!busy,onClick={dialog=false;clearSecret()}){Text("إلغاء")}})
}
