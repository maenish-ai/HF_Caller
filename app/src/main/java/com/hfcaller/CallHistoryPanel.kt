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
        TextButton(onClick=close){Text(stringResource(R.string.ui_back))}
        TextButton(onClick={confirm=true},enabled=rows.isNotEmpty()){Text(stringResource(R.string.call_clear))}
    }
    Text(stringResource(R.string.call_history),style=MaterialTheme.typography.titleLarge)
    if(error)Text(stringResource(R.string.call_load_error),color=MaterialTheme.colorScheme.error)
    if(rows.isEmpty())Text(stringResource(R.string.call_empty))
    LazyColumn(Modifier.heightIn(max=420.dp)){
        items(rows,key={it.id}){record->
            val peer=peers.firstOrNull{it.pin==record.peerPin}
            Column{
                Text(peer?.name ?: stringResource(R.string.call_unlinked,record.peerPin.take(8)))
                Text(stringResource(if(record.outgoing)R.string.call_outgoing else R.string.call_incoming)+" · "+stringResource(if(record.kind==CallKind.VIDEO)R.string.call_video else R.string.call_audio)+" · "+
                    when(record.outcome){
                        CallOutcome.ANSWERED->stringResource(R.string.call_answered)
                        CallOutcome.MISSED->stringResource(R.string.call_missed)
                        CallOutcome.NOT_ACCEPTED->stringResource(R.string.call_rejected)
                        CallOutcome.FAILED->stringResource(R.string.call_failed)
                        CallOutcome.BUSY->stringResource(R.string.call_busy)
                    })
                Text(stringResource(R.string.call_datetime_duration,DateFormat.getDateTimeInstance().format(Date(record.startedAt)),record.durationMs/1000))
                if(peer!=null && (record.kind!=CallKind.VIDEO || videoSupported))TextButton(onClick={dial(peer,record.kind==CallKind.VIDEO)}){Text(stringResource(R.string.call_redial))}
            }
        }
    }
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text(stringResource(R.string.call_clear_title))},
        text={Text(stringResource(R.string.call_clear_body))},
        confirmButton={TextButton(onClick={
            confirm=false
            scope.launch{
                try{withContext(Dispatchers.IO){store.clearCallHistory()};refresh++}
                catch(cancelled:CancellationException){throw cancelled}
                catch(_:Exception){error=true}
            }
        }){Text(stringResource(R.string.ui_clear))}},dismissButton={TextButton(onClick={confirm=false}){Text(stringResource(R.string.ui_cancel))}})
}
