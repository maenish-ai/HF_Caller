package com.hfcaller

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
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
        TextButton(enabled=!busy,onClick=close){Text(stringResource(R.string.ui_back))}
        TextButton(enabled=!busy && rows.isNotEmpty(),onClick={confirm=true}){Text(stringResource(R.string.call_clear))}
    }
    Text(stringResource(R.string.group_call_history),style=MaterialTheme.typography.titleLarge)
    if(failed)Text(stringResource(R.string.group_call_error),color=MaterialTheme.colorScheme.error)
    if(loading)Text(stringResource(R.string.ui_loading))
    else if(rows.isEmpty())Text(stringResource(R.string.call_empty))
    LazyColumn(Modifier.heightIn(max=360.dp)){
        items(rows,key={it.sessionId+":"+it.initiator}){record->
            Column{
                Text(if(record.initiator==localPin)stringResource(R.string.ui_you) else names[record.initiator]?:record.initiator.take(12))
                Text(stringResource(if(record.outgoing)R.string.call_outgoing else R.string.call_incoming)+" · "+stringResource(if(record.kind==CallKind.VIDEO)R.string.call_video else R.string.call_audio)+" · "+
                    when(record.outcome){
                        CallOutcome.ANSWERED->stringResource(R.string.call_answered)
                        CallOutcome.MISSED->stringResource(R.string.call_missed)
                        CallOutcome.NOT_ACCEPTED->stringResource(R.string.call_rejected)
                        CallOutcome.FAILED->stringResource(R.string.call_failed)
                        CallOutcome.BUSY->stringResource(R.string.call_busy)
                    })
                Text(stringResource(R.string.call_datetime_duration,DateFormat.getDateTimeInstance().format(Date(record.startedAt)),record.durationMs/1000))
            }
        }
    }
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text(stringResource(R.string.group_call_clear_title))},
        text={Text(stringResource(R.string.group_call_clear_body))},
        confirmButton={TextButton(onClick={
            confirm=false;busy=true
            scope.launch{
                try{withContext(Dispatchers.IO){store.clearGroupCalls(id)};refresh++}
                catch(cancelled:CancellationException){throw cancelled}
                catch(_:Exception){failed=true}
                finally{busy=false}
            }
        }){Text(stringResource(R.string.ui_clear))}},dismissButton={TextButton(onClick={confirm=false}){Text(stringResource(R.string.ui_cancel))}})
}
