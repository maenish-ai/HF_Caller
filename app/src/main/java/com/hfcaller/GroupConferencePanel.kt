package com.hfcaller

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun GroupConferencePanel(session:GroupConference,peers:List<Peer>,end:()->Unit){
    val connected by session.connected.collectAsState()
    val frames by session.remoteVideo.collectAsState()
    val local by session.localVideo.collectAsState()
    val camera by session.cameraEnabled.collectAsState()
    val captureProfile by session.captureProfile.collectAsState()
    val facing by session.cameraFacing.collectAsState()
    val names=peers.associate{it.pin to it.name}
    Column {
        Text(session.title,style=MaterialTheme.typography.titleLarge)
        Text("اتصالات مباشرة: "+connected.size+" / "+(session.members.size-1))
        Text("المكالمة تنتهي عند مغادرة التطبيق أو قفله. لا تُمرّر وسائط الأعضاء عبر أي هاتف آخر.")
        TextButton(onClick=end){Text("مغادرة المكالمة")}
        if(session.offer.video){
            ExplicitCameraControl(camera,session.hasLocalCamera,
                session.offer.sessionId.takeIf{connected.isNotEmpty()},session::enableCamera,session::disableCamera)
            if(session.hasLocalCamera)TextButton(onClick=session::switchCamera){Text(if(facing==CameraFacing.FRONT)"الكاميرا الأمامية · تبديل" else "الكاميرا الخلفية · تبديل")}
            if(camera)VideoQualityLabel(captureProfile)
            Text("تبدأ الكاميرا متوقفة حتى تختار تشغيلها.")
        }
        LazyColumn(Modifier.heightIn(max=450.dp)){
            items(connected.sorted(),key={it}){pin->
                val name=names[pin]?:pin.take(10)
                if(session.offer.video)VideoPreview(frames[pin],name)else Text(name)
            }
            if(session.offer.video)item{VideoPreview(local,"الكاميرا المحلية")}
        }
    }
}
