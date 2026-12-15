package com.hfcaller

internal enum class BackupStage { SAVE, LOAD, ACCOUNT, AUTHORIZE, RESOLUTION, RUNNING }

/** Process-local operation ticket. Never save passwords, tokens or tickets in instance state. */
internal class BackupRequestGuard {
    class Ticket internal constructor(val restoring:Boolean,val category:Int)
    private var active:Ticket?=null
    private var stage:BackupStage?=null
    @Synchronized fun begin(restoring:Boolean,category:Int,initial:BackupStage,password:String,repeated:String):Ticket? {
        if(active!=null || !validSecret(restoring,password,repeated))return null
        if(category !in 1..3 || (initial!=BackupStage.ACCOUNT && initial!=if(restoring)BackupStage.LOAD else BackupStage.SAVE))return null
        return Ticket(restoring,category).also{active=it;stage=initial}
    }
    @Synchronized fun current(expected:BackupStage):Ticket?=active.takeIf{stage==expected}
    @Synchronized fun advance(ticket:Ticket,expected:BackupStage,next:BackupStage):Boolean {
        if(active!==ticket || stage!=expected)return false
        val allowed=when(expected){
            BackupStage.ACCOUNT->next==BackupStage.AUTHORIZE
            BackupStage.AUTHORIZE->next==BackupStage.RESOLUTION||next==BackupStage.RUNNING
            BackupStage.SAVE,BackupStage.LOAD,BackupStage.RESOLUTION->next==BackupStage.RUNNING
            BackupStage.RUNNING->false
        }
        if(!allowed)return false
        stage=next;return true
    }
    @Synchronized fun finish(ticket:Ticket):Boolean {
        if(active!==ticket)return false
        active=null;stage=null;return true
    }
    @Synchronized fun clear(){active=null;stage=null}
    companion object {
        fun validSecret(restoring:Boolean,password:String,repeated:String):Boolean =
            password.length in 12..128 && (restoring || password==repeated)
    }
}
