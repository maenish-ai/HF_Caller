package com.hfcaller

/** A send owns a disposable copy; UI cancellation can wipe its draft independently. */
internal object VoicePayloadScope {
    suspend fun <T> useCopy(draft:ByteArray,send:suspend(ByteArray)->T):T {
        val copy=draft.copyOf()
        try{return send(copy)}finally{copy.fill(0)}
    }
}
