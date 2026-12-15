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
    DisposableEffect(guard){onDispose{guard.clear()}}
    fun clearPassword(){password="";repeatPassword=""}
    fun cancelRequest(ticket:BackupRequestGuard.Ticket,message:String=""){
        if(guard.finish(ticket)){clearPassword();busy=false;dialog=false;status=message}
    }
    fun runFile(ticket:BackupRequestGuard.Ticket,stage:BackupStage,operation:suspend(CharArray)->Unit,onSuccess:()->Unit){
        if(guard.current(stage)!==ticket)return
        if(!BackupRequestGuard.validSecret(ticket.restoring,password,repeatPassword)){
            cancelRequest(ticket,"أُلغيت العملية لأن عبارة الاسترداد لم تعد متاحة.");return
        }
        if(!guard.advance(ticket,stage,BackupStage.RUNNING))return
        val secret=password.toCharArray();clearPassword();dialog=false;busy=true
        scope.launch{
            try{
                withContext(Dispatchers.IO){operation(secret)}
                if(guard.current(BackupStage.RUNNING)===ticket)onSuccess()
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){if(guard.current(BackupStage.RUNNING)===ticket)status="تعذّرت العملية. تحقق من عبارة الاسترداد وصلاحية الملف والمساحة."}
            finally{secret.fill('\u0000');if(guard.finish(ticket))busy=false}
        }
    }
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
                    check(input.copyTo(output)==length)
                }
            }
        },{status="تم حفظ سجل المجموعة المشفّر."})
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
        },{selected=null;refresh++;status="تم استعادة السجل للقراءة فقط."})
    }
    LaunchedEffect(refresh,selected,page){
        if(liveGroupId==null){
            loading=true
            try{
                val archive=selected
                if(archive==null)headers=withContext(Dispatchers.IO){store.archives()}
                else messages=withContext(Dispatchers.IO){store.archivedHistory(archive,page)}
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){messages=emptyList();status="تعذّر تحميل الأرشيف."}
            finally{loading=false}
        }
    }
    val archive=selected
    TextButton(enabled=!busy,onClick={if(archive!=null)selected=null else close()}){Text("رجوع")}
    Text("أرشيف المجموعات",style=MaterialTheme.typography.titleLarge)
    Text("ملف مشفّر منفصل لسجل مجموعة واحدة. الاستعادة لا تعيد العضوية أو الدعوات أو طابور الإرسال.")
    if(status.isNotBlank())Text(status)
    if(liveGroupId!=null || archive!=null){
        TextButton(enabled=!busy,onClick={restoring=false;clearPassword();dialog=true}){Text("تصدير ملف مشفّر")}
    }
    if(liveGroupId==null && archive==null){
        TextButton(enabled=!busy,onClick={restoring=true;clearPassword();dialog=true}){Text("استيراد سجل مشفّر")}
        if(!loading && headers.isEmpty())Text("لا توجد سجلات مستعادة.")
        LazyColumn(Modifier.heightIn(max=360.dp)){
            items(headers,key={it.source+":"+it.groupId}){h->
                TextButton(enabled=!busy,onClick={selected=h}){Text(h.title+" · "+h.source.take(12))}
            }
        }
    }
    if(archive!=null){
        Text(archive.title,style=MaterialTheme.typography.titleMedium)
        Text("للقراءة فقط · المصدر "+archive.source.take(16),style=MaterialTheme.typography.labelSmall)
        if(loading)Text("جارٍ تحميل السجل…")
        LazyColumn(Modifier.heightIn(max=360.dp)){
            items(messages,key={it.sender+":"+it.id}){m->
                Column{
                    Text(m.sender.take(12)+" · "+DateFormat.getDateTimeInstance().format(Date(m.time)),style=MaterialTheme.typography.labelSmall)
                    Text(m.body)
                }
            }
        }
        Row{
            TextButton(enabled=!loading&&!busy&&page>0,onClick={page--}){Text("أحدث")}
            TextButton(enabled=!loading&&!busy&&page<5&&messages.size==50,onClick={page++}){Text("أقدم")}
            TextButton(enabled=!busy,onClick={deleting=true}){Text("حذف الأرشيف")}
        }
    }
    if(deleting && archive!=null)AlertDialog(onDismissRequest={deleting=false},
        title={Text("حذف السجل المستعاد؟")},text={Text("يحذف هذا الأرشيف المحلي فقط، وليس المجموعة الأصلية أو ملفات النسخ الموجودة.")},
        confirmButton={Button(enabled=!busy,onClick={
            deleting=false;busy=true
            scope.launch{
                try{withContext(Dispatchers.IO){store.deleteArchive(archive)};selected=null;refresh++;status="تم حذف الأرشيف."}
                catch(cancelled:CancellationException){throw cancelled}
                catch(_:Exception){status="تعذّر حذف الأرشيف."}
                finally{busy=false}
            }
        }){Text("حذف")}},dismissButton={TextButton(onClick={deleting=false}){Text("إلغاء")}})
    if(dialog)AlertDialog(onDismissRequest={if(!busy){dialog=false;clearPassword()}},
        title={Text(if(restoring)"استعادة سجل مجموعة" else "تصدير سجل مجموعة")},
        text={Column{
            Text("احفظ عبارة الاسترداد في مكان آمن. لا يمكن استعادتها من التطبيق. 12 حرفاً على الأقل.")
            OutlinedTextField(password,{password=it.take(128)},enabled=!busy,label={Text("عبارة الاسترداد")},
                singleLine=true,visualTransformation=PasswordVisualTransformation())
            if(!restoring)OutlinedTextField(repeatPassword,{repeatPassword=it.take(128)},enabled=!busy,
                label={Text("تأكيد العبارة")},singleLine=true,visualTransformation=PasswordVisualTransformation())
        }},confirmButton={Button(enabled=!busy&&BackupRequestGuard.validSecret(restoring,password,repeatPassword),onClick={
            val stage=if(restoring)BackupStage.LOAD else BackupStage.SAVE
            val ticket=guard.begin(restoring,3,stage,password,repeatPassword)
            if(ticket!=null){
                busy=true;status=""
                try{if(ticket.restoring)open.launch(arrayOf("*/*"))else save.launch("HF_Caller-group-${System.currentTimeMillis()}.hfga")}
                catch(_:Exception){cancelRequest(ticket,"تعذّر فتح اختيار الملف.")}
            }
        }){Text(if(restoring)"اختيار ملف" else "حفظ ملف")}},
        dismissButton={TextButton(enabled=!busy,onClick={dialog=false;clearPassword()}){Text("إلغاء")}})
}
