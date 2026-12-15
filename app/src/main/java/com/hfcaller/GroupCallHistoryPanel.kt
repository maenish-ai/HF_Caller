package com.hfcaller

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
internal fun GroupCallHistoryPanel(store:GroupStore,id:String,names:Map<String,String>,localPin:String,updates:Int,close:()->Unit){
    val scope=rememberCoroutineScope()
    var rows by remember(id){mutableStateOf(emptyList<GroupCallRecord>())}
    var refresh by remember(id){mutableStateOf(0)}
    var failed by remember(id){mutableStateOf(false)}
    var loading by remember(id){mutableStateOf(true)}
    var busy by remember(id){mutableStateOf(false)}
    var confirm by remember(id){mutableStateOf(false)}
    LaunchedEffect(id,updates,refresh){
        loading=true
        try{rows=withContext(Dispatchers.IO){store.groupCallHistory(id)};failed=false}
        catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){failed=true}
        finally{loading=false}
    }
    Row{
        TextButton(enabled=!busy,onClick=close){Text("رجوع")}
        TextButton(enabled=!busy && rows.isNotEmpty(),onClick={confirm=true}){Text("مسح السجل")}
    }
    Text("سجل مكالمات المجموعة",style=MaterialTheme.typography.titleLarge)
    if(failed)Text("تعذّر تحميل أو مسح السجل.",color=MaterialTheme.colorScheme.error)
    if(loading)Text("جارٍ التحميل…")
    else if(rows.isEmpty())Text("لا توجد مكالمات مسجّلة.")
    LazyColumn(Modifier.heightIn(max=360.dp)){
        items(rows,key={it.sessionId+":"+it.initiator}){record->
            Column{
                Text(if(record.initiator==localPin)"أنت" else names[record.initiator]?:record.initiator.take(12))
                Text((if(record.outgoing)"صادرة" else "واردة")+" · "+(if(record.kind==CallKind.VIDEO)"فيديو" else "صوتية")+" · "+
                    when(record.outcome){
                        CallOutcome.ANSWERED->"تم الرد"
                        CallOutcome.MISSED->"فائتة"
                        CallOutcome.NOT_ACCEPTED->"لم تُقبل"
                        CallOutcome.FAILED->"تعذّرت"
                        CallOutcome.BUSY->"مشغول"
                    })
                Text(DateFormat.getDateTimeInstance().format(Date(record.startedAt))+" · "+record.durationMs/1000+" ث")
            }
        }
    }
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("مسح سجل مكالمات المجموعة؟")},
        text={Text("يُحذف سجل هذه المجموعة من هذا الهاتف فقط، ولا تُحذف الرسائل أو العضوية.")},
        confirmButton={TextButton(onClick={
            confirm=false;busy=true
            scope.launch{
                try{withContext(Dispatchers.IO){store.clearGroupCalls(id)};refresh++}
                catch(cancelled:CancellationException){throw cancelled}
                catch(_:Exception){failed=true}
                finally{busy=false}
            }
        }){Text("مسح")}},dismissButton={TextButton(onClick={confirm=false}){Text("إلغاء")}})
}
