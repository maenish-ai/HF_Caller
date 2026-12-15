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

@Composable
internal fun ConversationListPanel(peers:List<Peer>,store:ChatStore,updates:Int,select:(Peer)->Unit,close:()->Unit) {
    var entries by remember { mutableStateOf(emptyList<Pair<Peer,ChatPreferences>>()) }
    var archive by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(peers,updates) {
        try {
            entries=withContext(Dispatchers.IO){peers.map { it to store.preferences(it.pin) }}
            failed=false
        } catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){failed=true}
    }
    Row {
        TextButton(onClick=close){Text("رجوع")}
        TextButton(onClick={archive=!archive}){Text(if(archive)"المحادثات الرئيسية" else "الأرشيف")}
    }
    if(failed)Text("تعذّر تحميل المحادثات.")
    LazyColumn(Modifier.heightIn(max=420.dp)) {
        items(entries.filter { it.second.archived==archive }
            .sortedWith(compareByDescending<Pair<Peer,ChatPreferences>>{it.second.pinned}.thenBy{it.first.name}),
            key={it.first.pin}){(peer,prefs)->
            TextButton(onClick={select(peer)}){
                Text((if(prefs.pinned)"★ " else "")+peer.name+
                    (if(prefs.unread>0)" · ${prefs.unread} غير مقروءة" else "")+
                    (if(prefs.blocked)" · محظور" else ""))
            }
        }
    }
}

@Composable
internal fun ConversationControls(pin:String,prefs:ChatPreferences?,store:ChatStore,refresh:()->Unit) {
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
            TextButton(enabled=!busy,onClick={change{store.setPinned(pin,!prefs.pinned)}}){Text(if(prefs.pinned)"إلغاء التثبيت" else "تثبيت")}
            TextButton(enabled=!busy,onClick={change{store.setArchived(pin,!prefs.archived)}}){Text(if(prefs.archived)"استعادة" else "أرشفة")}
            TextButton(enabled=!busy && prefs.unread>0,onClick={change{store.markRead(pin)}}){Text("كمقروء (${prefs.unread})")}
        }
        TextButton(enabled=!busy,onClick={
            if(prefs.blocked)change{store.setBlocked(pin,false)} else confirmBlock=true
        }){Text(if(prefs.blocked)"إلغاء الحظر" else "حظر الهاتف")}
        if(prefs.blocked)Text("الاتصال بهذا الهاتف محظور. الرسائل السابقة محفوظة.")
    }
    if(confirmBlock)AlertDialog(onDismissRequest={confirmBlock=false},title={Text("حظر الهاتف؟")},
        text={Text("يتوقف الاتصال الجديد مع الهوية المرتبطة. لا يمحو الحظر المحادثات السابقة أو بيانات الطرف الآخر.")},
        confirmButton={TextButton(onClick={confirmBlock=false;change{store.setBlocked(pin,true)}}){Text("حظر")}},
        dismissButton={TextButton(onClick={confirmBlock=false}){Text("إلغاء")}})
    if(failed)Text("تعذّر حفظ الإعداد.",color=MaterialTheme.colorScheme.error)
}
