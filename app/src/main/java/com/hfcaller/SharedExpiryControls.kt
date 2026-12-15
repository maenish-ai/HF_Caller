package com.hfcaller

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SharedExpiryConsentControl(pin:String,store:ChatStore,updates:Int,writable:Boolean,refresh:()->Unit) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var enabled by remember(pin){mutableStateOf<Boolean?>(null)}
    var busy by remember(pin){mutableStateOf(false)}
    var confirm by remember(pin){mutableStateOf(false)}
    var error by remember(pin){mutableStateOf(false)}
    LaunchedEffect(pin,updates){
        try {
            enabled=withContext(Dispatchers.IO){store.sharedExpiryEnabled(pin)}
            error=false
        }catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){enabled=null;error=true}
    }
    fun save(value:Boolean){
        if(busy)return
        busy=true
        scope.launch {
            try {
                withContext(Dispatchers.IO){store.setSharedExpiry(pin,value)}
                enabled=value;error=false;refresh()
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){enabled=null;error=true}
            finally{busy=false}
        }
    }
    TextButton(enabled=!busy && enabled!=null && (writable || enabled==true),onClick={
        if(enabled==true)save(false)else confirm=true
    }){Text(stringResource(if(enabled==true) R.string.shared_expiry_disable else R.string.shared_expiry_enable))}
    if(error)Text(stringResource(R.string.shared_expiry_settings_error))
    if(confirm)AlertDialog(
        onDismissRequest={confirm=false},
        title={Text(stringResource(R.string.shared_expiry_enable))},
        text={Text(stringResource(R.string.shared_expiry_consent_note))},
        confirmButton={TextButton(enabled=writable && !busy,onClick={confirm=false;save(true)}){
            Text(stringResource(R.string.shared_expiry_allow))}},
        dismissButton={TextButton(onClick={confirm=false}){Text(stringResource(R.string.ui_back))}})
}

@Composable
internal fun SharedExpiryRequestDialog(onDismiss:()->Unit,onRequest:(Int)->Unit) {
    var days by remember{mutableStateOf(7)}
    AlertDialog(
        onDismissRequest=onDismiss,
        title={Text(stringResource(R.string.shared_expiry_request))},
        text={Column{
            Text(stringResource(R.string.shared_expiry_request_note))
            SharedExpiryPolicy.durations.forEach{duration->
                FilterChip(selected=days==duration,onClick={days=duration},
                    label={Text(stringResource(R.string.shared_expiry_days,duration))})
            }
        }},
        confirmButton={TextButton(onClick={onRequest(days)}){Text(stringResource(R.string.shared_expiry_send))}},
        dismissButton={TextButton(onClick=onDismiss){Text(stringResource(R.string.ui_back))}})
}
