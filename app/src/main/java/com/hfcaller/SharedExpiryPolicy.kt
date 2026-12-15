package com.hfcaller

/** Shared expiry is an opt-in upper bound on retention, not a remote wipe guarantee. */
internal object SharedExpiryPolicy {
    val durations = listOf(1,7,30)
    private const val DAY = 86_400_000L

    fun proposed(days:Int, now:Long):BackupExpiry {
        require(days in durations && now in 0..Long.MAX_VALUE-days*DAY)
        return BackupExpiry(days,now+days*DAY)
    }

    fun choose(existing:BackupExpiry?, days:Int, now:Long):BackupExpiry {
        val next=proposed(days,now)
        return if(existing!=null && existing.expires>0 && existing.expires<=next.expires)existing else next
    }

    /** An exact retry cannot change a previous agreement or re-arm an explicitly cleared timer. */
    fun canApply(previousDays:Int?, existing:BackupExpiry?, days:Int):Boolean {
        require(days in durations)
        return previousDays==null || (previousDays==days && existing!=null && existing.expires>0)
    }
}
