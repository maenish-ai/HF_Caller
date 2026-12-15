package com.hfcaller

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AutoExpiryControl(pin:String,store:ChatStore,updates:Int,writable:Boolean,refresh:()->Unit) {
    val scope=rememberCoroutineScope()
    var mode by remember(pin){mutableStateOf<Int?>(null)}
    var choice by remember(pin){mutableStateOf<Int?>(null)}
    var busy by remember(pin){mutableStateOf(false)}
    var error by remember(pin){mutableStateOf(false)}
    LaunchedEffect(pin,updates){
        try {
            mode=withContext(Dispatchers.IO){store.autoExpiryDays(pin)}
            error=false
        }catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){mode=null;error=true}
    }
    TextButton(enabled=!busy && mode!=null && (writable || (mode?:0)>0),onClick={choice=mode}){
        Text(if((mode?:0)>0)stringResource(R.string.auto_expiry_active,mode?:0)
            else stringResource(R.string.auto_expiry_title))
    }
    if(error)Text(stringResource(R.string.shared_expiry_settings_error))
    choice?.let{days->
        AlertDialog(onDismissRequest={choice=null},
            title={Text(stringResource(R.string.auto_expiry_title))},
            text={Column{
                Text(stringResource(R.string.auto_expiry_note))
                (listOf(0)+SharedExpiryPolicy.durations).forEach{duration->
                    FilterChip(selected=days==duration,enabled=duration==0 || writable,
                        onClick={choice=duration},label={
                            Text(if(duration==0)stringResource(R.string.auto_expiry_off)
                            else stringResource(R.string.shared_expiry_days,duration))
                        })
                }
            }},
            confirmButton={TextButton(enabled=!busy && (days==0 || writable),onClick={
                choice=null;busy=true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO){store.setAutoExpiryDays(pin,days)}
                        mode=days;error=false;refresh()
                    }catch(cancelled:CancellationException){throw cancelled}
                    catch(_:Exception){mode=null;error=true}
                    finally{busy=false}
                }
            }){Text(stringResource(R.string.auto_expiry_save))}},
            dismissButton={TextButton(onClick={choice=null}){Text(stringResource(R.string.ui_back))}})
    }
}

@Composable
internal fun AutoExpiryLabel(status:AutoExpiryStatus){
    val label=when(status.state){
        AutoExpiryState.WAITING->R.string.auto_expiry_waiting
        AutoExpiryState.CONFIRMED->R.string.auto_expiry_confirmed
        AutoExpiryState.DECLINED->R.string.auto_expiry_declined
        AutoExpiryState.CANCELLED->R.string.auto_expiry_cancelled
        AutoExpiryState.ATTEMPTING,AutoExpiryState.UNCONFIRMED->R.string.auto_expiry_unconfirmed
    }
    Text(stringResource(label,status.days),style=MaterialTheme.typography.labelSmall)
}
