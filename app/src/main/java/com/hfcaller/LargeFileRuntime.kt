package com.hfcaller

/** Process-scoped single-flight manual transfer coordinator. Pause takes effect between requests. */
internal class LargeFileRuntime(val send: LargeFileSendStore,val receive: LargeFileReceiveStore) {
    private val gate = TransferRunGate()
    fun begin(pin:String,id:String):TransferRunGate.Lease? = gate.begin(pin,id)
    fun requestPause(pin:String,id:String) = gate.pause(pin,id)
    fun allowed(lease:TransferRunGate.Lease):Boolean = gate.allowed(lease)
    fun active(pin:String,id:String):Boolean = gate.active(pin,id)
    fun stop(lease:TransferRunGate.Lease):Boolean = gate.finish(lease)
    fun pauseAll() = gate.pauseAll()
}
