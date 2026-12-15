package com.hfcaller

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun VideoCallPanel(connection:DirectConnection) {
    val remote by connection.remoteVideo.collectAsState()
    val local by connection.localVideo.collectAsState()
    val camera by connection.videoCameraEnabled.collectAsState()
    Column {
        VideoPreview(remote,"الطرف الآخر")
        VideoPreview(local,"الكاميرا المحلية")
        TextButton(onClick=connection::toggleVideoCamera){Text(if(camera)"إيقاف الكاميرا" else "تشغيل الكاميرا")}
        Text("تنتهي مكالمة الفيديو عند مغادرة التطبيق أو قفله.")
    }
}

@Composable
internal fun VideoPreview(frame:VideoImage?,label:String) {
    var bitmap by remember(frame){mutableStateOf<Bitmap?>(null)}
    LaunchedEffect(frame){
        bitmap=if(frame==null)null else withContext(Dispatchers.Default){
            if(VideoCallMedia.boundedImage(frame))BitmapFactory.decodeByteArray(frame.jpeg,0,frame.jpeg.size) else null
        }
    }
    Text(label,style=MaterialTheme.typography.labelMedium)
    val image=bitmap
    if(image==null)Text("الكاميرا متوقفة أو بانتظار الصورة.")
    else Image(image.asImageBitmap(),label,Modifier.heightIn(max=150.dp).graphicsLayer{
        rotationZ=(frame?.rotation?:0).toFloat()
    })
}
