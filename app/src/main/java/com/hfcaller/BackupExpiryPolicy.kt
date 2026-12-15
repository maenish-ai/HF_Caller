package com.hfcaller

/** Restore an existing per-message deadline without changing future-message preferences.
 * A zero deadline denotes an outgoing original that has not been acknowledged. */
internal data class BackupExpiry(val days:Int,val expires:Long) {
    init { require(days in listOf(1,7,30) && expires>=0) }
}
internal object BackupExpiryPolicy {
    fun merge(existing:BackupExpiry?, imported:BackupExpiry, outgoing:Boolean,
              delivered:Boolean, historical:Boolean):BackupExpiry? {
        require(outgoing || imported.expires>0)
        // Do not invent an ACK time, or rearm a pending historical outgoing original.
        if(imported.expires==0L && (delivered || historical))return existing
        if(existing==null)return imported
        if(imported.expires==0L)return existing
        if(existing.expires==0L)return imported
        return if(existing.expires<=imported.expires)existing else imported
    }
    fun due(expiry:BackupExpiry, now:Long, delivered:Boolean, historical:Boolean,
            pendingMutation:Boolean):Boolean {
        require(now>=0)
        return (delivered || historical) && expiry.expires>0 && expiry.expires<=now && !pendingMutation
    }
}
