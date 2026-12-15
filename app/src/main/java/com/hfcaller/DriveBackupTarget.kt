package com.hfcaller

import java.net.URI

/** Fixed appData objects; no user-controlled query or cloud filename. */
internal enum class DriveBackupTarget(val fileName:String,val maximum:Long) {
    TEXT("HF_Caller-1.hfc",ChatBackupEnvelope.MAX_ENCRYPTED_BYTES.toLong()),
    IMAGE("HF_Caller-2.hfc",ChatBackupEnvelope.MAX_ENCRYPTED_BYTES.toLong()),
    CHAT("HF_Caller-3.hfc",ChatBackupEnvelope.MAX_ENCRYPTED_BYTES.toLong()),
    GROUP("HF_Caller-group-archive.hfga",BackupCodec.MAX_ENCRYPTED_BYTES.toLong()),
    FILE("HF_Caller-file-archive.hfla",LargeFileArchiveCodec.MAX_ARCHIVE);
    fun checkLength(length:Long){require(length in 48L..maximum)}
    companion object {
        fun chat(mode:Int)=when(mode){1->TEXT;2->IMAGE;3->CHAT;else->error("Invalid chat category")}
    }
}
internal object DriveLocationPolicy {
    fun uploadPath(value:String):String {
        require(value.length in 1..8192 && value.none{it.isISOControl()})
        val uri=URI(value)
        require(uri.scheme=="https" && uri.host=="www.googleapis.com" && uri.rawUserInfo==null &&
            uri.port in listOf(-1,443) && uri.rawFragment==null && uri.rawPath=="/upload/drive/v3/files")
        val query=requireNotNull(uri.rawQuery)
        require(query.split('&').any{it.startsWith("upload_id=") && it.length>10})
        return uri.rawPath+"?"+query
    }
    fun validId(id:String)=id.matches(Regex("[A-Za-z0-9_-]{1,512}"))
}
