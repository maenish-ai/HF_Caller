package com.hfcaller

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class VoicePayloadScopeTest {
    @Test fun draftAndSendHaveIndependentLifetimes()=runBlocking {
        val draft=byteArrayOf(1,2,3)
        lateinit var copy:ByteArray
        VoicePayloadScope.useCopy(draft){
            copy=it;draft.fill(0);assertArrayEquals(byteArrayOf(1,2,3),copy)
        }
        assertArrayEquals(ByteArray(3),copy)
        val entered=CompletableDeferred<Unit>()
        val job=launch{
            VoicePayloadScope.useCopy(byteArrayOf(4)){
                copy=it;entered.complete(Unit);awaitCancellation()
            }
        }
        entered.await()
        job.cancelAndJoin()
        assertArrayEquals(ByteArray(1),copy)
    }
}
