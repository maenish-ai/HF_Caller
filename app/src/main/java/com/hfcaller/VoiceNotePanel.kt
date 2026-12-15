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
import kotlinx.coroutines.CoroutineStart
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
    fun discardPrepared(){prepared?.fill(0);prepared=null}
    fun finish() {
        val active = recording ?: return
        recording = null
        try {
            discardPrepared()
            prepared = active.finish()
        } catch (_: Exception) {
            error = context.getString(R.string.voice_finish_error)
        } finally { active.close() }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        error = if (granted) context.getString(R.string.voice_permission_granted) else context.getString(R.string.voice_permission_required)
    }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                discardRecording()
                discardPrepared()
            }
        }
        lifecycle?.addObserver(observer)
        onDispose {
            lifecycle?.removeObserver(observer)
            discardRecording()
            discardPrepared()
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
            Text(context.getString(R.string.voice_recording))
            Row {
                TextButton(onClick = { finish() }) { Text(context.getString(R.string.voice_finish)) }
                TextButton(onClick = { discardRecording() }) { Text(context.getString(R.string.voice_cancel)) }
            }
        } else if (prepared != null) {
            Text(context.getString(R.string.voice_ready))
            Row {
                TextButton(enabled = !busy, onClick = {
                    val envelope = prepared ?: return@TextButton
                    busy = true
                    scope.launch(start=CoroutineStart.UNDISPATCHED) {
                        try {
                            VoicePayloadScope.useCopy(envelope,send)
                            if(prepared===envelope)discardPrepared()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            error = context.getString(R.string.voice_send_error)
                        } finally { busy = false }
                    }
                }) { Text(context.getString(R.string.voice_send)) }
                TextButton(enabled = !busy, onClick = { discardPrepared() }) { Text(context.getString(R.string.voice_delete)) }
            }
        } else {
            TextButton(enabled = lifecycle != null && !busy, onClick = {
                error = ""
                if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    try{permission.launch(Manifest.permission.RECORD_AUDIO)}
                    catch(_:Exception){error=context.getString(R.string.voice_permission_required)}
                } else if (lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) == true) {
                    try {
                        recording = VoiceNoteRecorder(context) {
                            discardRecording()
                            error = context.getString(R.string.voice_limit_error)
                        }
                    } catch (_: Exception) { error = context.getString(R.string.voice_start_error) }
                }
            }) { Text(context.getString(R.string.voice_record)) }
        }
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
    }
}

/** Playback starts only after a deliberate tap; release when closed/backgrounded. */
@Composable
internal fun VoicePlaybackDialog(attachment: AttachmentCodec.Attachment, close: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = remember(context) { context.voiceLifecycle() }
    var status by remember { mutableStateOf(context.getString(R.string.voice_preparing)) }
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
                        status = context.getString(R.string.voice_playing)
                    } catch (_: Exception) { release(); status = context.getString(R.string.voice_play_error) }
                } else release()
            }
            media.setOnCompletionListener {
                if(player===it){release();status=context.getString(R.string.voice_finished)}
            }
            media.setOnErrorListener { failed, _, _ ->
                if(player===failed){release();status=context.getString(R.string.voice_play_error)}
                true
            }
            media.prepareAsync()
        } catch (_: Exception) { release(); status = context.getString(R.string.voice_play_error) }
        onDispose {
            lifecycle?.removeObserver(observer)
            release()
        }
    }
    AlertDialog(onDismissRequest = close, title = { Text(context.getString(R.string.voice_title)) },
        text = { Text(status) }, confirmButton = { TextButton(onClick = close) { Text(context.getString(R.string.ui_close)) } })
}
