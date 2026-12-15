package com.hfcaller

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class BackupSecretCleanupTest {
    @Test fun cancelledScopeStillWipesSecretBeforeAnyIo()=runBlocking {
        val parent=Job()
        parent.cancel()
        val scope=CoroutineScope(parent+Dispatchers.Default)
        val secret="test recovery phrase".toCharArray()
        var entered=false
        var io=false
        scope.launch(start=CoroutineStart.UNDISPATCHED){
            try{
                entered=true
                withContext(Dispatchers.IO){io=true}
            }finally{secret.fill('\u0000')}
        }.join()
        assertTrue(entered)
        assertFalse(io)
        assertTrue(secret.all{it=='\u0000'})
    }
}
