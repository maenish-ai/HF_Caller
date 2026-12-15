package com.hfcaller

/** Process-scoped single-flight manual transfer coordinator. Pause takes effect between requests. */
internal class LargeFileRuntime(val send: LargeFileSendStore,val receive: LargeFileReceiveStore) {
    private val running = mutableSetOf<String>()
    private val pause = mutableSetOf<String>()
    private fun key(pin:String,id:String)="$pin:$id"
    @Synchronized fun start(pin:String,id:String):Boolean {
        val key=key(pin,id)
        if(running.size>=2 || !running.add(key)) return false
        pause.remove(key)
        return true
    }
    @Synchronized fun requestPause(pin:String,id:String) {
        val key=key(pin,id)
        if(key in running) pause.add(key)
    }
    @Synchronized fun paused(pin:String,id:String):Boolean = key(pin,id) in pause
    @Synchronized fun active(pin:String,id:String):Boolean = key(pin,id) in running
    @Synchronized fun stop(pin:String,id:String) {
        val key=key(pin,id)
        running.remove(key); pause.remove(key)
    }
}
