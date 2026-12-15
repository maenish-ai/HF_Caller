package com.hfcaller

import java.io.Closeable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One independent direct share per process. A lease, not a remote UUID alone, owns resources. */
internal class ScreenShareRuntime {
    class Lease internal constructor(val id:String,val pin:String,val name:String,val outgoing:Boolean) {
        internal val answer=CompletableDeferred<Boolean>()
        internal val resources=mutableListOf<Closeable>()
    }
    data class View(val lease:Lease,val accepted:Boolean,val frame:ByteArray?=null)
    private val lock=Any()
    private val consent=ScreenShareConsent()
    private var current:Lease?=null
    private val mutableView=MutableStateFlow<View?>(null)
    val view=mutableView.asStateFlow()
    private val mutableFrame=MutableStateFlow<ByteArray?>(null)
    val frame=mutableFrame.asStateFlow()

    fun prepare(pin:String,now:Long):ScreenShareConsent.Request?=synchronized(lock){
        if(current!=null)null else consent.issue(pin,now)
    }
    fun cancelConsent(id:String)=synchronized(lock){consent.cancel(id)}
    fun claimOutgoing(id:String,pin:String,name:String,now:Long):Lease?=synchronized(lock){
        if(current!=null){consent.cancel(id);return@synchronized null}
        if(!consent.consume(id,pin,now))return@synchronized null
        claim(Lease(id,pin,name,true))
    }
    fun claimIncoming(id:String,pin:String,name:String):Lease?=synchronized(lock){
        require(ScreenShareProtocol.validId(id) && pin.matches(Regex("[0-9a-f]{64}")))
        if(current!=null)null else claim(Lease(id,pin,name,false))
    }
    private fun claim(lease:Lease):Lease {
        current=lease;mutableFrame.value=null;mutableView.value=View(lease,false)
        return lease
    }
    fun isCurrent(lease:Lease):Boolean=synchronized(lock){current===lease}
    fun attach(lease:Lease,resource:Closeable):Boolean {
        val attached=synchronized(lock){
            if(current!==lease)false else {lease.resources.add(resource);true}
        }
        if(!attached)runCatching{resource.close()}
        return attached
    }
    fun answer(lease:Lease,accepted:Boolean):Boolean=synchronized(lock){
        current===lease && !lease.outgoing && mutableView.value?.accepted==false && lease.answer.complete(accepted)
    }
    fun accepted(lease:Lease):Boolean=synchronized(lock){
        if(current!==lease)return@synchronized false
        if(!lease.outgoing && lease.answer.getCompletedOrFalse()!=true)return@synchronized false
        if(mutableView.value?.accepted!=true)mutableView.value=View(lease,true)
        true
    }
    fun publish(lease:Lease,jpeg:ByteArray?)=synchronized(lock){
        if(current===lease && !lease.outgoing && mutableView.value?.accepted==true){
            mutableView.value=View(lease,true,jpeg)
            mutableFrame.value=jpeg
        }
    }
    fun finish(lease:Lease)=stopMatching{it===lease}
    fun stopIncoming()=stopMatching{!it.outgoing}
    /** Cancel the consent and detach its lease atomically, including before transport starts. */
    fun stopOutgoing(id:String){
        val removed=synchronized(lock){consent.cancel(id);detach{it.outgoing && it.id==id}}
        release(removed)
    }
    fun stopActive()=stopMatching{true}
    fun stopAll(){
        val removed=synchronized(lock){consent.clear();detach{true}}
        release(removed)
    }
    private fun stopMatching(match:(Lease)->Boolean){
        val removed=synchronized(lock){detach(match)}
        release(removed)
    }
    private fun detach(match:(Lease)->Boolean):Lease? {
        val lease=current?:return null
        if(!match(lease))return null
        current=null;mutableFrame.value=null;mutableView.value=null
        return lease
    }
    private fun release(lease:Lease?){
        lease?:return
        lease.answer.complete(false)
        lease.resources.forEach{runCatching{it.close()}}
        lease.resources.clear()
    }
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun CompletableDeferred<Boolean>.getCompletedOrFalse():Boolean =
        isCompleted && !isCancelled && runCatching{getCompleted()}.getOrDefault(false)
}
