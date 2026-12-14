package com.hfcaller

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.media.MediaPlayer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun Context.voiceLifecycle(): Lifecycle? {
    var current: Context = this
    while (true) {
        if (current is LifecycleOwner) return current.lifecycle
        if (current !is ContextWrapper || current.baseContext === current) return null
        current = current.baseContext
    }
}

/** Capture is explicit, visible, limited and cancelled on backgrounding or leaving the chat. */
@Composable
internal fun VoiceNotePanel(send: suspend (ByteArray) -> Unit) {
    val context = LocalContext.current
    val lifecycle = remember(context) { context.voiceLifecycle() }
    val scope = rememberCoroutineScope()
    var recording by remember { mutableStateOf<VoiceNoteRecorder?>(null) }
    var prepared by remember { mutableStateOf<ByteArray?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    fun discardRecording() {
        recording?.close()
        recording = null
    }
    fun finish() {
        val active = recording ?: return
        recording = null
        try {
            prepared = active.finish()
        } catch (_: Exception) {
            error = "تعذّر إنهاء التسجيل. حاول تسجيل مقطع جديد."
        } finally { active.close() }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        error = if (granted) "تم السماح. اضغط تسجيل لبدء المقطع." else "يلزم السماح بالميكروفون للتسجيل."
    }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                discardRecording()
                prepared = null
            }
        }
        lifecycle?.addObserver(observer)
        onDispose {
            lifecycle?.removeObserver(observer)
            discardRecording()
            prepared = null
        }
    }
    LaunchedEffect(recording) {
        if (recording != null) {
            delay(55_000)
            finish()
        }
    }

    Column {
        if (recording != null) {
            Text("جارٍ تسجيل رسالة صوتية (حتى 55 ثانية)")
            Row {
                TextButton(onClick = { finish() }) { Text("إنهاء التسجيل") }
                TextButton(onClick = { discardRecording() }) { Text("إلغاء التسجيل") }
            }
        } else if (prepared != null) {
            Text("التسجيل جاهز. لن يُرسل دون تأكيدك.")
            Row {
                TextButton(enabled = !busy, onClick = {
                    val envelope = prepared ?: return@TextButton
                    busy = true
                    scope.launch {
                        try {
                            send(envelope)
                            prepared = null
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            error = "تعذّر حفظ الرسالة الصوتية. يمكنك إعادة المحاولة."
                        } finally { busy = false }
                    }
                }) { Text("إرسال التسجيل") }
                TextButton(enabled = !busy, onClick = { prepared = null }) { Text("حذف التسجيل") }
            }
        } else {
            TextButton(enabled = lifecycle != null && !busy, onClick = {
                error = ""
                if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    permission.launch(Manifest.permission.RECORD_AUDIO)
                } else if (lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) == true) {
                    try {
                        recording = VoiceNoteRecorder(context) {
                            discardRecording()
                            error = "توقف التسجيل بسبب الحد الأقصى أو خطأ في الميكروفون."
                        }
                    } catch (_: Exception) { error = "تعذّر بدء التسجيل." }
                }
            }) { Text("تسجيل رسالة صوتية") }
        }
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
    }
}

/** Playback starts only after a deliberate tap; release when closed/backgrounded. */
@Composable
internal fun VoicePlaybackDialog(attachment: AttachmentCodec.Attachment, close: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = remember(context) { context.voiceLifecycle() }
    var status by remember { mutableStateOf("جارٍ تحضير التسجيل…") }
    DisposableEffect(attachment, lifecycle) {
        var player: MediaPlayer? = null
        fun release() {
            val active = player
            player = null
            runCatching { active?.release() }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                release()
                close()
            }
        }
        lifecycle?.addObserver(observer)
        try {
            require(lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) == true)
            require(VoiceNotePolicy.isVoiceNote(attachment))
            val media = MediaPlayer()
            player = media
            anonymousVoiceFile(context).use { file ->
                file.write(attachment.bytes)
                file.seek(0)
                media.setDataSource(file.fd)
            }
            media.setOnPreparedListener {
                if (player === it && lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) == true) {
                    try {
                        it.start()
                        status = "جارٍ تشغيل الرسالة الصوتية"
                    } catch (_: Exception) { release(); status = "تعذّر التشغيل." }
                } else release()
            }
            media.setOnCompletionListener { release(); status = "انتهى التشغيل." }
            media.setOnErrorListener { _, _, _ -> release(); status = "تعذّر التشغيل."; true }
            media.prepareAsync()
        } catch (_: Exception) { release(); status = "تعذّر التشغيل." }
        onDispose {
            lifecycle?.removeObserver(observer)
            release()
        }
    }
    AlertDialog(onDismissRequest = close, title = { Text("رسالة صوتية") },
        text = { Text(status) }, confirmButton = { TextButton(onClick = close) { Text("إغلاق") } })
}
