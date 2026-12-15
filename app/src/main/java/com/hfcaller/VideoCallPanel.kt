package com.hfcaller

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun VideoCallPanel(connection:DirectConnection) {
    val remote by connection.remoteVideo.collectAsState()
    val local by connection.localVideo.collectAsState()
    val camera by connection.videoCameraEnabled.collectAsState()
    val captureProfile by connection.videoCaptureProfile.collectAsState()
    val facing by connection.videoCameraFacing.collectAsState()
    Column {
        VideoPreview(remote,"الطرف الآخر")
        VideoPreview(local,"الكاميرا المحلية")
        Row {
            TextButton(onClick=connection::toggleVideoCamera){Text(if(camera)"إيقاف الكاميرا" else "تشغيل الكاميرا")}
            TextButton(onClick=connection::switchVideoCamera){Text(if(facing==CameraFacing.FRONT)"الكاميرا الأمامية · تبديل" else "الكاميرا الخلفية · تبديل")}
        }
        if(camera)VideoQualityLabel(captureProfile)
        Text("تبدأ الكاميرا متوقفة حتى تختار تشغيلها.")
        Text("تنتهي مكالمة الفيديو عند مغادرة التطبيق أو قفله.")
    }
}

@Composable
internal fun VideoQualityLabel(profile:VideoCaptureProfile) {
    Text(when(profile){
        VideoCaptureProfile.NORMAL->"جودة الإرسال: عادية"
        VideoCaptureProfile.REDUCED->"جودة الإرسال: مخفّضة"
        VideoCaptureProfile.MINIMAL->"جودة الإرسال: منخفضة لتخفيف الضغط"
    },style=MaterialTheme.typography.labelSmall)
}

@Composable
internal fun VideoPreview(frame:VideoImage?,label:String) {
    var bitmap by remember(frame){mutableStateOf<Bitmap?>(null)}
    LaunchedEffect(frame){
        bitmap=if(frame==null)null else withContext(Dispatchers.Default){
            if(!VideoCallMedia.boundedImage(frame))null else {
                val original=BitmapFactory.decodeByteArray(frame.jpeg,0,frame.jpeg.size)
                if(original==null || frame.rotation==0)original else {
                    val rotated=Bitmap.createBitmap(original,0,0,original.width,original.height,Matrix().apply{postRotate(frame.rotation.toFloat())},true)
                    if(rotated!==original)original.recycle()
                    rotated
                }
            }
        }
    }
    Text(label,style=MaterialTheme.typography.labelMedium)
    val image=bitmap
    if(image==null)Text("الكاميرا متوقفة أو بانتظار الصورة.")
    else Image(image.asImageBitmap(),label,Modifier.heightIn(max=150.dp))
}
