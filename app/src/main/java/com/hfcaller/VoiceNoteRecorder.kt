package com.hfcaller

import android.content.Context
import android.media.MediaRecorder
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

/** Anonymous, seekable app-private temporary file. No persistent pathname for audio. */
internal fun anonymousVoiceFile(context: Context): RandomAccessFile {
    val path = File.createTempFile("hfc-voice-", ".tmp", context.cacheDir)
    val file = try { RandomAccessFile(path, "rw") } catch (failure: Exception) {
        path.delete()
        throw failure
    }
    if (!path.delete()) {
        file.close()
        path.delete()
        error("Unable to unlink temporary audio")
    }
    return file
}

/** Must be used from the main thread; cancellation always discards partial audio. */
@Suppress("DEPRECATION")
internal class VoiceNoteRecorder(context: Context, onLimitOrError: () -> Unit) : Closeable {
    private val file = anonymousVoiceFile(context)
    private var recorder: MediaRecorder? = null
    init {
        try {
            val media = MediaRecorder()
            recorder = media
            media.setAudioSource(MediaRecorder.AudioSource.MIC)
            media.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            media.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            media.setAudioChannels(1)
            media.setAudioSamplingRate(16_000)
            media.setAudioEncodingBitRate(32_000)
            media.setOutputFile(file.fd)
            media.setMaxDuration(VoiceNotePolicy.MAX_DURATION_MS)
            media.setMaxFileSize(AttachmentCodec.MAX_FILE.toLong())
            media.setOnErrorListener { source, _, _ -> if(recorder===source)onLimitOrError() }
            media.setOnInfoListener { source, what, _ ->
                if (recorder===source && (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED ||
                    what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED)) onLimitOrError()
            }
            media.prepare()
            media.start()
        } catch (failure: Exception) {
            close()
            throw failure
        }
    }

    fun finish(): ByteArray {
        val media = requireNotNull(recorder)
        try {
            media.stop()
            val size = file.length()
            require(size in 1L..AttachmentCodec.MAX_FILE.toLong())
            file.seek(0)
            val bytes=ByteArray(size.toInt())
            try{file.readFully(bytes);return VoiceNotePolicy.encode(bytes)}
            finally{bytes.fill(0)}
        } finally { close() }
    }

    override fun close() {
        val media = recorder
        recorder = null
        if (media != null) {
            runCatching { media.setOnErrorListener(null) }
            runCatching { media.setOnInfoListener(null) }
            runCatching { media.reset() }
            runCatching { media.release() }
        }
        runCatching { file.close() }
    }
}
