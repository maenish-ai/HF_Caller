package com.hfcaller

import org.junit.Assert.*
import org.junit.Test

class BackupPendingConflictTest {
    @Test fun newArchivesCannotReplaceLivePendingLocalWork(){
        for(v in 1..6)for(o in listOf(false,true))for(d in listOf(false,true))
            for(h in listOf(false,true))for(m in listOf(false,true)){
                val expected=v<5 || (!m && (!o || d || h))
                assertEquals(expected,runCatching{BackupReplayPolicy.requireNoPendingConflict(v,o,d,h,m)}.isSuccess)
            }
    }
}
