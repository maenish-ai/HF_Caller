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
import kotlinx.coroutines.launch

internal data class AccountDevice(val pin:String,val published:Boolean,val expiresInSeconds:Long)
internal object DeviceAccountPolicy {
    fun validate(device:AccountDevice) {
        require(device.pin.matches(Regex("[0-9a-f]{64}")))
        require(device.expiresInSeconds in 0L..3600L)
        require(device.published==(device.expiresInSeconds>0))
    }
}

@Composable
internal fun AccountDevicePanel(api:PhoneServiceClient,token:String,ownPin:String) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var shown by remember(token){mutableStateOf(false)}
    var devices by remember(token){mutableStateOf(emptyList<AccountDevice>())}
    var busy by remember(token){mutableStateOf(false)}
    var error by remember(token){mutableStateOf("")}
    var target by remember(token){mutableStateOf<AccountDevice?>(null)}
    fun load(){
        if(busy)return
        busy=true
        scope.launch{
            try{devices=api.ownDevices(token);error=""}
            catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){error=context.getString(R.string.devices_load_error)}
            finally{busy=false}
        }
    }
    TextButton(onClick={shown=!shown;if(shown)load()}){Text(if(shown)context.getString(R.string.devices_close) else context.getString(R.string.devices_verified))}
    if(shown) {
        Text(context.getString(R.string.devices_revoke_note))
        TextButton(enabled=!busy,onClick={load()}){Text(context.getString(R.string.devices_refresh))}
        if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        LazyColumn(Modifier.heightIn(max=240.dp)){
            items(devices,key={it.pin}){device->
                Column{
                    Text(if(device.pin==ownPin)context.getString(R.string.devices_this_phone) else device.pin.take(12)+"…")
                    Text(if(device.published)context.getString(R.string.devices_published) else context.getString(R.string.devices_unpublished))
                    if(device.pin!=ownPin)TextButton(enabled=!busy,onClick={target=device}){Text(context.getString(R.string.devices_revoke))}
                }
            }
        }
    }
    target?.let{device->
        AlertDialog(onDismissRequest={target=null},title={Text(context.getString(R.string.devices_revoke_title))},
            text={Text(context.getString(R.string.devices_revoke_warning,device.pin.take(12)))},
            confirmButton={TextButton(enabled=!busy,onClick={
                target=null;busy=true
                scope.launch{
                    try{api.revokeDevice(token,device.pin);devices=api.ownDevices(token);error=""}
                    catch(cancelled:CancellationException){throw cancelled}
                    catch(_:Exception){error=context.getString(R.string.devices_revoke_error)}
                    finally{busy=false}
                }
            }){Text(context.getString(R.string.devices_revoke_key))}},dismissButton={TextButton(onClick={target=null}){Text(context.getString(R.string.ui_back))}})
    }
}
