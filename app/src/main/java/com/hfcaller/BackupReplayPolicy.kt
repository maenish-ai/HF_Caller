package com.hfcaller

/** Imported content is not a new instruction to transmit. Older archives retain their compatibility behavior. */
internal object BackupReplayPolicy {
    fun historical(version:Int, archived:Boolean, sameIdentity:Boolean, linked:Boolean,
                   outgoing:Boolean, delivered:Boolean):Boolean =
        archived || !sameIdentity || (version>=4 && !linked) || (version>=5 && outgoing && !delivered)

    fun restorePendingMutation(version:Int, sameIdentity:Boolean, outgoing:Boolean, pending:Boolean,
                               historical:Boolean, linked:Boolean):Boolean =
        version<5 && sameIdentity && outgoing && pending && !historical && (version<4 || linked)

    /** Do not let a new-format historical import delete or change a live pending send/edit. */
    fun requireNoPendingConflict(version:Int,outgoing:Boolean,delivered:Boolean,historical:Boolean,mutationPending:Boolean){
        if(version>=5)require(!mutationPending && (!outgoing || delivered || historical)){"Pending local work conflicts with backup"}
    }
}
