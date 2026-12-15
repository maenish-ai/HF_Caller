package com.hfcaller

import org.junit.Assert.*
import org.junit.Test

class BackupRequestGuardTest {
    private val phrase="abcdefghijkl"
    @Test fun staleOrDisposedCallbacksCannotConsumeNewRequests(){
        val guard=BackupRequestGuard()
        val old=guard.begin(false,3,BackupStage.SAVE,phrase,phrase)!!
        guard.clear()
        val next=guard.begin(true,1,BackupStage.LOAD,phrase,"")!!
        assertFalse(guard.advance(old,BackupStage.SAVE,BackupStage.RUNNING))
        assertFalse(guard.finish(old))
        assertSame(next,guard.current(BackupStage.LOAD))
        assertTrue(guard.advance(next,BackupStage.LOAD,BackupStage.RUNNING))
        assertFalse(guard.advance(next,BackupStage.LOAD,BackupStage.RUNNING))
        assertTrue(guard.finish(next))
        assertNull(guard.begin(false,3,BackupStage.SAVE,"",""))
    }
    @Test fun validDriveStagesAreSingleUse(){
        val guard=BackupRequestGuard()
        val ticket=guard.begin(false,3,BackupStage.ACCOUNT,phrase,phrase)!!
        assertFalse(guard.advance(ticket,BackupStage.ACCOUNT,BackupStage.RUNNING))
        assertTrue(guard.advance(ticket,BackupStage.ACCOUNT,BackupStage.AUTHORIZE))
        assertTrue(guard.advance(ticket,BackupStage.AUTHORIZE,BackupStage.RESOLUTION))
        assertTrue(guard.advance(ticket,BackupStage.RESOLUTION,BackupStage.RUNNING))
        assertTrue(guard.finish(ticket))
    }
}
