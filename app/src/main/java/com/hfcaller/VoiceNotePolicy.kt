package com.hfcaller

/** Voice notes reuse the existing bounded authenticated attachment transport and HFB2. */
internal object VoiceNotePolicy {
    const val MAX_DURATION_MS = 60_000
    const val NAME = "voice-note.m4a"
    const val MIME = "audio/mp4"

    private fun looksLikeMp4(bytes: ByteArray): Boolean =
        bytes.size in 12..AttachmentCodec.MAX_FILE &&
            bytes[4] == 0x66.toByte() && bytes[5] == 0x74.toByte() &&
            bytes[6] == 0x79.toByte() && bytes[7] == 0x70.toByte()

    fun isVoiceNote(attachment: AttachmentCodec.Attachment): Boolean =
        attachment.name == NAME && attachment.mime == MIME && looksLikeMp4(attachment.bytes)

    fun encode(bytes: ByteArray): ByteArray {
        require(looksLikeMp4(bytes))
        return AttachmentCodec.encode(NAME, MIME, bytes)
    }
}
