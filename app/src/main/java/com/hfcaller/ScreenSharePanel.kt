package com.hfcaller

import android.app.Activity
import android.media.projection.MediaProjectionManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

@Composable
internal fun ScreenShareButton(connection:DirectConnection,peer:Peer,enabled:Boolean){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var review by remember(peer.pin){mutableStateOf(false)}
    var pending by remember{mutableStateOf<ScreenShareConsent.Request?>(null)}
    var preparing by remember{mutableStateOf(false)}
    var error by remember(peer.pin){mutableStateOf("")}
    val share by connection.screenShare.view.collectAsState()
    val consent=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){result->
        val request=pending;pending=null
        if(request!=null){
            if(result.resultCode==Activity.RESULT_OK && result.data!=null && request.pin==peer.pin && enabled){
                try{ContextCompat.startForegroundService(context,ScreenShareService.intent(context,request,requireNotNull(result.data)))}
                catch(_:Exception){connection.screenShare.cancelConsent(request.id);error="تعذّر تشغيل مشاركة الشاشة."}
            }else{connection.screenShare.cancelConsent(request.id);error="لم تُمنح موافقة مشاركة الشاشة."}
        }
    }
    TextButton(enabled=enabled && share==null && pending==null && !preparing,onClick={review=true}){Text("مشاركة الشاشة")}
    if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
    if(review)AlertDialog(onDismissRequest={review=false},title={Text("مشاركة الشاشة مع "+peer.name+"؟")},
        text={Text("يطلب Android موافقتك على الشاشة أو التطبيق الذي تختاره، ثم يطلب قبول الهاتف المرتبط. لا يُسجَّل الصوت أو الشاشة ولا تُخزّن الصور. قد تظهر معلومات من تطبيقات أخرى؛ أوقف المشاركة من الإشعار أو التطبيق. تتوقف عند قفل الجهاز أو انتهاء التفويض، وعند إيقاف الاستقبال بالخلفية ومغادرة التطبيق.")},
        confirmButton={Button(onClick={
            review=false;preparing=true;error=""
            scope.launch{
                try{
                    val request=withContext(Dispatchers.IO){connection.prepareScreenShare(peer.pin)}
                    if(request==null){error="مشاركة الشاشة غير متاحة الآن.";return@launch}
                    pending=request
                    val manager=requireNotNull(context.getSystemService(MediaProjectionManager::class.java))
                    consent.launch(manager.createScreenCaptureIntent())
                }catch(cancelled:kotlinx.coroutines.CancellationException){pending?.let{connection.screenShare.cancelConsent(it.id)};pending=null;throw cancelled}
                catch(_:Exception){pending?.let{connection.screenShare.cancelConsent(it.id)};pending=null;error="تعذّر طلب موافقة النظام."}
                finally{preparing=false}
            }
        }){Text("طلب موافقة النظام")}},
        dismissButton={TextButton(onClick={review=false}){Text("إلغاء")}})
}

/** Return true when the accepted inbound share owns the visible viewer. */
@Composable
internal fun ScreenShareStatusPanel(connection:DirectConnection):Boolean{
    val state by connection.screenShare.view.collectAsState()
    val frame by connection.screenShare.frame.collectAsState()
    val current=state?:return false
    val lease=current.lease
    if(!lease.outgoing && !current.accepted){
        AlertDialog(onDismissRequest={connection.screenShare.answer(lease,false)},
            title={Text("طلب عرض شاشة وارد")},
            text={Text(lease.name+" يطلب مشاركة شاشته معك. لن يتم تشغيل كاميرتك أو مشاركة شاشتك.")},
            confirmButton={Button(onClick={connection.screenShare.answer(lease,true)}){Text("قبول العرض")}},
            dismissButton={TextButton(onClick={connection.screenShare.answer(lease,false)}){Text("رفض")}})
    }else{
        Column{
            Text(if(lease.outgoing) {
                if(current.accepted)"مشاركة الشاشة مع "+lease.name else "بانتظار قبول "+lease.name
            }else "شاشة "+lease.name,style=MaterialTheme.typography.titleMedium)
            TextButton(onClick={connection.screenShare.finish(lease)}){Text("إيقاف مشاركة الشاشة")}
            if(!lease.outgoing && current.accepted){
                var image by remember(lease,frame){mutableStateOf<Bitmap?>(null)}
                LaunchedEffect(lease,frame){
                    val bytes=frame
                    image=if(bytes==null)null else withContext(Dispatchers.Default){
                        if(ScreenCaptureSource.boundedJpeg(bytes))BitmapFactory.decodeByteArray(bytes,0,bytes.size)else null
                    }
                }
                if(image==null)Text("بانتظار صورة حديثة من الشاشة.")
                else Image(requireNotNull(image).asImageBitmap(),"الشاشة المشتركة",Modifier.fillMaxWidth().heightIn(max=480.dp))
            }
        }
    }
    return !lease.outgoing && current.accepted
}
