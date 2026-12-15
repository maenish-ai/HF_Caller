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
internal fun CallHistoryPanel(store:ChatStore,peers:List<Peer>,updates:Int,videoSupported:Boolean,
                              dial:(Peer,Boolean)->Unit,close:()->Unit) {
    val scope=rememberCoroutineScope()
    var rows by remember{mutableStateOf(emptyList<CallRecord>())}
    var refresh by remember{mutableStateOf(0)}
    var confirm by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf(false)}
    LaunchedEffect(updates,refresh){
        try{rows=withContext(Dispatchers.IO){store.callHistory()};error=false}
        catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){error=true}
    }
    Row{
        TextButton(onClick=close){Text("رجوع")}
        TextButton(onClick={confirm=true},enabled=rows.isNotEmpty()){Text("مسح السجل")}
    }
    Text("سجل المكالمات",style=MaterialTheme.typography.titleLarge)
    if(error)Text("تعذّر تحميل السجل.",color=MaterialTheme.colorScheme.error)
    if(rows.isEmpty())Text("لا توجد مكالمات مسجّلة.")
    LazyColumn(Modifier.heightIn(max=420.dp)){
        items(rows,key={it.id}){record->
            val peer=peers.firstOrNull{it.pin==record.peerPin}
            Column{
                Text(peer?.name ?: "هاتف غير مرتبط · "+record.peerPin.take(8))
                Text((if(record.outgoing)"صادرة" else "واردة")+" · "+(if(record.kind==CallKind.VIDEO)"فيديو" else "صوتية")+" · "+
                    when(record.outcome){
                        CallOutcome.ANSWERED->"تم الرد"
                        CallOutcome.MISSED->"فائتة"
                        CallOutcome.NOT_ACCEPTED->"لم تُقبل"
                        CallOutcome.FAILED->"تعذّرت"
                        CallOutcome.BUSY->"مشغول"
                    })
                Text(DateFormat.getDateTimeInstance().format(Date(record.startedAt))+" · "+record.durationMs/1000+" ث")
                if(peer!=null && (record.kind!=CallKind.VIDEO || videoSupported))TextButton(onClick={dial(peer,record.kind==CallKind.VIDEO)}){Text("إعادة الاتصال")}
            }
        }
    }
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("مسح سجل المكالمات؟")},
        text={Text("يُحذف السجل من هذا الهاتف فقط.")},
        confirmButton={TextButton(onClick={
            confirm=false
            scope.launch{
                try{withContext(Dispatchers.IO){store.clearCallHistory()};refresh++}
                catch(cancelled:CancellationException){throw cancelled}
                catch(_:Exception){error=true}
            }
        }){Text("مسح")}},dismissButton={TextButton(onClick={confirm=false}){Text("إلغاء")}})
}
