package com.hfcaller

/** Imported content is not a new instruction to transmit. Older archives retain their compatibility behavior. */
internal object BackupReplayPolicy {
    fun historical(version:Int, archived:Boolean, sameIdentity:Boolean, linked:Boolean,
                   outgoing:Boolean, delivered:Boolean):Boolean =
        archived || !sameIdentity || (version>=4 && !linked) || (version>=5 && outgoing && !delivered)

    fun restorePendingMutation(version:Int, sameIdentity:Boolean, outgoing:Boolean, pending:Boolean,
                               historical:Boolean, linked:Boolean):Boolean =
        version<5 && sameIdentity && outgoing && pending && !historical && (version<4 || linked)
}
