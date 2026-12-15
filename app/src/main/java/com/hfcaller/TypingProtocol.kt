package com.hfcaller

/** Best-effort foreground-only direct typing presence. No message body, persistence or remote clock. */
internal object TypingProtocol {
    const val OPERATION=11
    const val VERSION=1
    const val ACTIVE=1
    const val SEND_INTERVAL=3000L
    const val TTL=5000L
    fun accept(entries:Map<String,Long>,pin:String,now:Long):Map<String,Long>{
        require(pin.matches(Regex("[0-9a-f]{64}")) && now in 0..Long.MAX_VALUE-TTL)
        val fresh=entries.filterValues{it>now}
        if(pin !in fresh && fresh.size>=64)return fresh
        return fresh+(pin to now+TTL)
    }
}
