package com.hfcaller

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
internal fun ConversationListPanel(peers:List<Peer>,store:ChatStore,updates:Int,select:(Peer)->Unit,close:()->Unit) {
    val context=LocalContext.current
    var entries by remember { mutableStateOf(emptyList<Pair<Peer,ChatPreferences>>()) }
    var archive by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(peers,updates) {
        try {
            entries=withContext(Dispatchers.IO){peers.map { it to store.preferences(it.pin) }}
            failed=false
        } catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){entries=emptyList();failed=true}
    }
    Row {
        TextButton(onClick=close){Text(context.getString(R.string.ui_back))}
        TextButton(onClick={archive=!archive}){Text(if(archive)context.getString(R.string.conversations_main) else context.getString(R.string.conversations_archive))}
    }
    if(failed)Text(context.getString(R.string.conversations_load_error))
    LazyColumn(Modifier.heightIn(max=420.dp)) {
        items(entries.filter { it.second.archived==archive }
            .sortedWith(compareByDescending<Pair<Peer,ChatPreferences>>{it.second.pinned}.thenBy{it.first.name}),
            key={it.first.pin}){(peer,prefs)->
            TextButton(onClick={select(peer)}){
                Text((if(prefs.pinned)"★ " else "")+peer.name+
                    (if(prefs.unread>0)context.getString(R.string.conversation_unread_suffix,prefs.unread) else "")+
                    (if(prefs.blocked)context.getString(R.string.conversation_blocked_suffix) else ""))
            }
        }
    }
}

@Composable
internal fun ConversationControls(pin:String,prefs:ChatPreferences?,store:ChatStore,refresh:()->Unit) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var busy by remember(pin){mutableStateOf(false)}
    var failed by remember(pin){mutableStateOf(false)}
    var confirmBlock by remember(pin){mutableStateOf(false)}
    fun change(block:()->Unit){
        if(busy)return
        busy=true
        scope.launch {
            try { withContext(Dispatchers.IO){block()};refresh();failed=false }
            catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){failed=true}
            finally{busy=false}
        }
    }
    if(prefs!=null){
        Row {
            TextButton(enabled=!busy,onClick={change{store.setPinned(pin,!prefs.pinned)}}){Text(if(prefs.pinned)context.getString(R.string.conversation_unpin) else context.getString(R.string.conversation_pin))}
            TextButton(enabled=!busy,onClick={change{store.setArchived(pin,!prefs.archived)}}){Text(if(prefs.archived)context.getString(R.string.restore_action) else context.getString(R.string.conversation_archive))}
            TextButton(enabled=!busy && prefs.unread>0,onClick={change{store.markRead(pin)}}){Text(context.getString(R.string.conversation_read,prefs.unread))}
        }
        TextButton(enabled=!busy,onClick={
            if(prefs.blocked)change{store.setBlocked(pin,false)} else confirmBlock=true
        }){Text(if(prefs.blocked)context.getString(R.string.conversation_unblock) else context.getString(R.string.conversation_block_phone))}
        if(prefs.blocked)Text(context.getString(R.string.conversation_blocked_note))
    }
    if(confirmBlock)AlertDialog(onDismissRequest={confirmBlock=false},title={Text(context.getString(R.string.conversation_block_title))},
        text={Text(context.getString(R.string.conversation_block_note))},
        confirmButton={TextButton(onClick={confirmBlock=false;change{store.setBlocked(pin,true)}}){Text(context.getString(R.string.conversation_block))}},
        dismissButton={TextButton(onClick={confirmBlock=false}){Text(context.getString(R.string.ui_cancel))}})
    if(failed)Text(context.getString(R.string.conversation_save_error),color=MaterialTheme.colorScheme.error)
}
