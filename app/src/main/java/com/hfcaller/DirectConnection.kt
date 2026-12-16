package com.hfcaller

import android.annotation.SuppressLint
import android.Manifest
import android.content.pm.PackageManager
import kotlinx.coroutines.delay
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLSocket

internal class DirectConnection(
    private val identity: PeerIdentity,
    private val store: ChatStore,
    private val port: Int = CALLER_PORT,
    private val groups: GroupStore? = null,
    private val files: LargeFileRuntime? = null,
    private val mediaContext: Context? = null,
    private val requireForegroundReceiver: Boolean = false
) : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sockets = ConcurrentHashMap.newKeySet<SSLSocket>()
    private val sending = RetryWorkGate<String>(3)
    private val retryScanning=AtomicBoolean(false)
    private val listenerRunning=AtomicBoolean(false)
    private val messageRound=RetryRound<String>()
    private val signalRound=RetryRound<String>()
    private val mutationRound=RetryRound<String>()
    private val groupRound=RetryRound<String>()
    private val rosterRound=RetryRound<String>()
    private val retryStates = ConcurrentHashMap<String, DeliveryRetryState>()
    private val connectionSlots = Semaphore(8)
    private val typingSending=ConcurrentHashMap.newKeySet<String>()
    private val typingLast=ConcurrentHashMap<String,Long>()
    private val typingSlots=Semaphore(2)
    val typingUntil=MutableStateFlow<Map<String,Long>>(emptyMap())
    private val signalSending=RetryWorkGate<String>(2)
    private val expirySending=RetryWorkGate<String>(2)
    private val expiryRound=RetryRound<String>()
    private val signalRetry=ConcurrentHashMap<String,DeliveryRetryState>()
    private val mutationSending = RetryWorkGate<String>(2)
    private val mutationRetry = ConcurrentHashMap<String,DeliveryRetryState>()
    private val groupSending = RetryWorkGate<String>(2)
    private val groupRetry=ConcurrentHashMap<Pair<String,String>,DeliveryRetryState>()
    private val rosterSending=RetryWorkGate<Pair<String,String>>(2)
    private val rosterRetry=ConcurrentHashMap<Pair<String,String>,DeliveryRetryState>()
    private val lock = Any()
    val screenShare=ScreenShareRuntime()
    @Volatile private var listener: ServerSocket? = null
    @Volatile private var closed = false
    @Volatile private var accountGrant = AccountTrafficGrant.create(true,null,0,0)
    private var expiryJob: Job? = null
    @Volatile private var expiredGrant: AccountTrafficGrant? = null
    fun isAccountTrafficAllowed(): Boolean {
        val grant=accountGrant
        if(grant===expiredGrant || !grant.enabled)return false
        if(grant.permits(System.currentTimeMillis(),SystemClock.elapsedRealtime()))return grant===accountGrant && grant!==expiredGrant
        synchronized(lock) {
            if(accountGrant===grant)expiredGrant=grant
        }
        return false
    }

    private val accountEnabled: Boolean
        get() = isAccountTrafficAllowed() && (!requireForegroundReceiver || foreground)

    private fun stopTrafficLocked() {
        files?.pauseAll()
        screenShare.stopAll()
        incoming.value?.answer?.complete(false)
        incomingGroup.value?.answer?.complete(false)
        conference.value?.close()
        typingUntil.value=emptyMap()
        sockets.forEach { runCatching{it.close()} }
    }

    /** A managed grant expires even when refresh or the UI is unavailable.
     * Explicit local/debug mode and isolated transport tests may omit the expiry. */
    fun setAccountEnabled(enabled:Boolean, expiresAtMillis:Long?=null) {
        synchronized(lock) {
            val next=AccountTrafficGrant.create(enabled,expiresAtMillis,System.currentTimeMillis(),
                SystemClock.elapsedRealtime(),accountGrant)
            if(next==accountGrant) {
                if(!isAccountTrafficAllowed())stopTrafficLocked()
                return
            }
            expiryJob?.cancel();expiryJob=null
            val keepExpired=expiredGrant===accountGrant && next.wallExpiry!=null && next.wallExpiry==accountGrant.wallExpiry
            expiredGrant=if(keepExpired)next else null
            accountGrant=next
            if(!isAccountTrafficAllowed())stopTrafficLocked()
            else if(next.monotonicDeadline!=null) {
                expiryJob=scope.launch {
                    while(accountGrant===next && !closed && isAccountTrafficAllowed()) {
                        val remaining=next.monotonicDeadline-SystemClock.elapsedRealtime()
                        delay(remaining.coerceIn(1L,15_000L))
                    }
                    synchronized(lock) {
                        if(accountGrant===next && !isAccountTrafficAllowed())stopTrafficLocked()
                    }
                }
            }
        }
    }

    @Volatile var foreground = false
        set(value) {
            synchronized(lock) {
                field=value
                if(!value && requireForegroundReceiver)stopTrafficLocked()
            }
        }
    private var active: SSLSocket? = null
    private var activeVideo=false
    val conference=MutableStateFlow<GroupConference?>(null)
    data class IncomingGroup(val offer:GroupCallOffer,val title:String,val peer:Peer,val answer:CompletableDeferred<Boolean>)
    val incomingGroup=MutableStateFlow<IncomingGroup?>(null)
    @Volatile private var videoForeground=false
    private val audioRouting=mediaContext?.let{CallAudioRoute(it)}
    val audioRoute=MutableStateFlow(AudioRouteChoice.DEFAULT)
    val callQuality=MutableStateFlow(CallQuality.UNKNOWN)
    val callSession=MutableStateFlow<String?>(null)
    val videoActive=MutableStateFlow(false)
    val videoCaptureProfile=MutableStateFlow(VideoCaptureProfile.NORMAL)
    val localVideo=MutableStateFlow<VideoImage?>(null)
    val remoteVideo=MutableStateFlow<VideoImage?>(null)
    private val cameraEnabled=MutableStateFlow(false)
    val videoCameraEnabled=cameraEnabled.asStateFlow()
    private val cameraFacing=MutableStateFlow(CameraFacing.FRONT)
    private val cameraRevision=AtomicLong(0)
    val videoCameraFacing=cameraFacing.asStateFlow()
    fun switchVideoCamera()=synchronized(lock){
        if(activeVideo && videoActive.value && videoForeground && !closed){
            cameraFacing.value=if(cameraFacing.value==CameraFacing.FRONT)CameraFacing.BACK else CameraFacing.FRONT
            cameraRevision.incrementAndGet();localVideo.value=null
        }
    }
    val supportsVideo:Boolean get()=mediaContext!=null
    val hasLocalCamera:Boolean get()=mediaContext?.let(VideoCallMedia::hasCamera)==true

    fun setVideoForeground(visible:Boolean) {
        synchronized(lock) {
            videoForeground=visible
            if(!visible){screenShare.stopIncoming();incomingGroup.value?.answer?.complete(false);conference.value?.close()}
            if(!visible && activeVideo) {
                cameraEnabled.value=false;cameraRevision.incrementAndGet();localVideo.value=null
                incoming.value?.takeIf{it.video}?.answer?.complete(false)
                runCatching{active?.close()}
            }
        }
    }
    fun chooseAudioRoute(choice:AudioRouteChoice) {
        scope.launch {
            synchronized(lock) {
                if((active!=null || conference.value!=null) && callActive.value && !closed) {
                    if(audioRouting?.choose(choice)==true)audioRoute.value=choice
                    else status.value="مسار الصوت غير متاح."
                }
            }
        }
    }

    fun disableVideoCamera()=synchronized(lock){
        if(cameraEnabled.value){cameraEnabled.value=false;cameraRevision.incrementAndGet();localVideo.value=null}
    }

    fun enableVideoCamera(requestedSession:String?):Boolean=synchronized(lock){
        val permitted=CameraConsentPolicy.canEnable(requestedSession,callSession.value,videoForeground,
            accountEnabled && !closed,mediaContext?.let(VideoCallMedia::cameraPermitted)==true,
            activeVideo && videoActive.value && active?.isClosed==false)
        if(permitted && !cameraEnabled.value){cameraRevision.incrementAndGet();cameraEnabled.value=true}
        permitted
    }

    val updates = MutableStateFlow(0)
    val available = MutableStateFlow<Boolean?>(null)
    private val observedNetwork=MutableStateFlow(NetworkObservation.UNKNOWN)
    val networkObservation=observedNetwork.asStateFlow()
    fun onDefaultNetworkChanged(observation:NetworkObservation){
        if(closed)return
        observedNetwork.value=observation
        if(observation==NetworkObservation.AVAILABLE && accountEnabled)retryPending()
    }
    val status = MutableStateFlow("")
    val incoming = MutableStateFlow<IncomingCall?>(null)
    val receivedMessages = MutableSharedFlow<Peer>(extraBufferCapacity = 16)
    val callActive = MutableStateFlow(false)
    private val muted = MutableStateFlow(false)
    val microphoneMuted = muted.asStateFlow()

    fun toggleMicrophoneMute() = synchronized(lock) {
        if ((active != null || conference.value!=null) && callActive.value && !closed) muted.value = !muted.value
    }

    data class IncomingCall(val peer: Peer, val answer: CompletableDeferred<Boolean>,val video:Boolean=false)

    /** One process-local listener. Retry transient bind/accept failures, never bypass TLS trust. */
    fun start() {
        if(closed || !listenerRunning.compareAndSet(false,true))return
        scope.launch {
            var failures=0
            try {
                while(isActive && !closed) {
                    try {
                        val context=identity.context{pin->accountEnabled && store.canCommunicate(pin)}
                        context.serverSocketFactory.createServerSocket().use{server->
                            synchronized(lock) {
                                if(closed)return@launch
                                server.reuseAddress=true
                                server.bind(InetSocketAddress(port))
                                listener=server
                            }
                            failures=0
                            available.value=true
                            try {
                                while(isActive && !closed) {
                                    val socket=server.accept() as SSLSocket
                                    synchronized(lock) {
                                        if(closed || !accountEnabled || !connectionSlots.tryAcquire())socket.close()
                                        else {
                                            sockets.add(socket)
                                            scope.launch {
                                                try{socket.use(::receive)}
                                                catch(cancelled:CancellationException){throw cancelled}
                                                catch(_:Exception){}
                                            }.invokeOnCompletion {
                                                runCatching{socket.close()}
                                                sockets.remove(socket)
                                                connectionSlots.release()
                                            }
                                        }
                                    }
                                }
                            }finally{
                                synchronized(lock){if(listener===server)listener=null}
                                available.value=false
                            }
                        }
                    }catch(cancelled:CancellationException){throw cancelled}
                    catch(_:Exception){available.value=false}
                    if(!closed && isActive) {
                        failures=(failures+1).coerceAtMost(6)
                        delay(ListenerRetryPolicy.delayMillis(failures))
                    }
                }
            }finally{
                available.value=false
            }
        }.invokeOnCompletion { listenerRunning.set(false) }
    }

    /** Periodic retry is shared by the UI and the foreground receiver. */
    fun retryPending() {
        if(closed || !retryScanning.compareAndSet(false,true))return
        scope.launch {
            try {
                // Local retention must not depend on access to the network.
                val expired=runCatching{store.expireDue()}.getOrDefault(0)
                val expiredGroup=runCatching{groups?.expireDue()?:0}.getOrDefault(0)
                if(expired>0 || expiredGroup>0)refresh()
                if(closed || !accountEnabled)return@launch
                val peers=store.peers().associateBy{it.pin}
                val linkedPins=peers.keys
                val now=SystemClock.elapsedRealtime()
                typingLast.keys.retainAll(linkedPins)
                typingUntil.update{entries->entries.filter{it.key in linkedPins && it.value>now}}
                retryStates.keys.retainAll(linkedPins)
                val pendingPins=store.pendingPeerPins()
                messageRound.order(pendingPins.filter{it in linkedPins && store.canCommunicate(it)}).forEach{
                    send(requireNotNull(peers[it]),automatic=true)
                }
                val expiryPins=runCatching{store.pendingAutoExpiryPins()}.getOrDefault(emptySet())
                expiryRound.order(expiryPins.filter{it in linkedPins}).forEach{sendAutoExpiry(it)}
                mutationRetry.keys.retainAll(linkedPins)
                signalRetry.keys.retainAll(linkedPins)
                val signals=store.pendingSignalPins()
                signalRound.order(signals.filter{it in linkedPins && store.canCommunicate(it)}).forEach{sendSignals(it,true)}
                val mutations=store.pendingMutationPins()
                mutationRound.order(mutations.filter{it in linkedPins && store.canCommunicate(it)}).forEach{sendMutations(it,true)}
                val rosterTargets=runCatching{groups?.pendingRosterTargets().orEmpty()}.getOrDefault(emptySet())
                rosterRetry.keys.retainAll(rosterTargets.filterTo(hashSetOf()){it.second in linkedPins})
                val eligible=rosterTargets.filter{it.second in linkedPins && store.canCommunicate(it.second)}
                    .associateBy{it.first+":"+it.second}
                rosterRound.order(eligible.keys).forEach{key->
                    val target=requireNotNull(eligible[key]);sendRosters(target.first,target.second,true)
                }
                val groupIds=runCatching{groups?.pendingGroupIds().orEmpty()}.getOrDefault(emptySet())
                groupRetry.keys.removeAll{it.first !in groupIds || it.second !in linkedPins}
                groupRound.order(groupIds).forEach{sendGroup(it,true)}
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){if(!closed)status.value="تعذّر فحص الرسائل المعلّقة. ستُعاد المحاولة."}
        }.invokeOnCompletion { retryScanning.set(false) }
    }

    fun sendTyping(pin:String){
        if(closed || !accountEnabled || !videoForeground || !typingSending.add(pin))return
        if(!typingSlots.tryAcquire()){typingSending.remove(pin);return}
        scope.launch {
            try{
                val now=SystemClock.elapsedRealtime()
                if(now-(typingLast[pin]?:-10_000L)<TypingProtocol.SEND_INTERVAL)return@launch
                if(!store.typingEnabled(pin)||!store.canCommunicate(pin))return@launch
                typingLast[pin]=now
                val peer=store.peers().firstOrNull{it.pin==pin}?:return@launch
                withPeer(peer){socket->
                    val input=DataInputStream(socket.inputStream);val output=DataOutputStream(socket.outputStream)
                    output.writeInt(MAGIC);output.writeByte(TypingProtocol.OPERATION);output.flush()
                    require(input.readUnsignedByte()==TypingProtocol.VERSION)
                    if(videoForeground && accountEnabled && store.canCommunicate(pin) && store.typingEnabled(pin)){
                        output.writeByte(TypingProtocol.ACTIVE);output.flush()
                    }
                }
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){}
        }.invokeOnCompletion { typingSending.remove(pin);typingSlots.release() }
    }

    /** Ordinary message delivery is independent of optional expiry negotiation. */
    private fun sendAutoExpiry(pin:String) {
        if(closed || !accountEnabled)return
        if(!runCatching{store.autoExpiryDays(pin)>0 && store.canCommunicate(pin)}.getOrDefault(false))return
        if(!expirySending.tryStart(pin))return
        scope.launch {
            try {
                repeat(AutoExpiryPolicy.MAX_PER_SCAN){
                    if(closed || !accountEnabled || !store.canCommunicate(pin))return@launch
                    val request=store.claimAutoExpiry(pin)?:return@launch
                    var result:Boolean?=null
                    try {
                        fun allowed()=accountEnabled && !closed && store.autoExpiryAllowed(pin,request)
                        val peer=store.peers().firstOrNull{it.pin==pin}?:return@launch
                        if(!allowed())return@launch
                        result=exchangeSharedExpiry(peer,request,::allowed)
                    }catch(cancelled:CancellationException){throw cancelled}
                    catch(_:Exception){return@launch}
                    finally {
                        try{store.finishAutoExpiry(pin,request,if(accountEnabled && !closed)result else null)}finally{refresh()}
                    }
                }
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){}
        }.invokeOnCompletion{expirySending.finish(pin)}
    }

    private fun exchangeSharedExpiry(peer:Peer,request:SharedExpiryRequest,allowed:()->Boolean):Boolean =
        withPeer(peer){socket->
            require(allowed())
            val input=DataInputStream(socket.inputStream)
            val output=DataOutputStream(socket.outputStream)
            output.writeInt(MAGIC);output.writeByte(SharedExpiryWire.OPERATION);output.flush()
            SharedExpiryWire.request(input,output,SharedExpiryWire.encode(request,identity.pin,peer.pin),allowed)
        }

    /** Explicit one-shot request; unsupported peers receive no expiry frame. */
    suspend fun requestSharedExpiry(message:Message,days:Int):Boolean =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            val pin=message.peer
            fun allowed()=accountEnabled && !closed && store.canCommunicate(pin)
            require(allowed())
            check(expirySending.tryStart(pin)){"Expiry operation busy"}
            try {
                val request=store.prepareSharedExpiry(message,days)
                val peer=requireNotNull(store.peers().firstOrNull{it.pin==pin})
                val accepted=exchangeSharedExpiry(peer,request,::allowed)
                if(!accepted)return@withContext false
                check(allowed() && store.confirmManualExpiry(pin,request)){"Remote accepted; local expiry not confirmed"}
                refresh()
                true
            }finally{expirySending.finish(pin)}
        }

    fun sendSignals(pin:String,automatic:Boolean=false){
        if(closed || !accountEnabled || (automatic && signalRetry[pin]?.canRetry(SystemClock.elapsedRealtime())==false) || !signalSending.tryStart(pin))return
        scope.launch {
            try{
                if(automatic && signalRetry[pin]?.canRetry(SystemClock.elapsedRealtime())==false)return@launch
                repeat(25){
                    if(closed || !accountEnabled || store.pendingSignals(pin,identity.pin).isEmpty())return@launch
                    val peer=store.peers().firstOrNull{it.pin==pin}?:return@launch
                    val sent=withPeer(peer){socket->
                        val input=DataInputStream(socket.inputStream);val output=DataOutputStream(socket.outputStream)
                        output.writeInt(MAGIC);output.writeByte(MessageSignalCodec.OPERATION);output.flush()
                        MessageSignalCodec.send(input,output,{if(accountEnabled && store.canCommunicate(pin))store.pendingSignals(pin,identity.pin).firstOrNull()else null}){
                            store.acknowledgeSignal(pin,identity.pin,it);refresh()
                        }
                    }
                    if(!sent)return@launch
                    signalRetry.remove(pin)
                }
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){if(!closed)signalRetry[pin]=(signalRetry[pin]?:DeliveryRetryState()).failed(SystemClock.elapsedRealtime())}
        }.invokeOnCompletion { signalSending.finish(pin) }
    }

    fun sendMutations(pin:String,automatic:Boolean=false) {
        if(closed || !accountEnabled || (automatic && mutationRetry[pin]?.canRetry(SystemClock.elapsedRealtime())==false) || !mutationSending.tryStart(pin))return
        scope.launch {
            try {
                if(automatic && mutationRetry[pin]?.canRetry(SystemClock.elapsedRealtime())==false)return@launch
                for(attempt in 0 until 25) {
                    if(closed || !accountEnabled || !store.canCommunicate(pin) || store.pendingMutations(pin,identity.pin).isEmpty())break
                    val peer=store.peers().firstOrNull{it.pin==pin}?:break
                    val sent=withPeer(peer){socket->
                        val input=DataInputStream(socket.inputStream);val output=DataOutputStream(socket.outputStream)
                        output.writeInt(MAGIC);output.writeByte(MessageMutationCodec.OPERATION);output.flush()
                        MessageMutationCodec.send(input,output,{if(accountEnabled && store.canCommunicate(pin))store.pendingMutations(pin,identity.pin).firstOrNull()else null}){id,hash->
                            store.acknowledgeMutation(pin,id,hash);refresh()
                        }
                    }
                    if(!sent)break
                }
                mutationRetry.remove(pin)
            } catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){
                if(!closed) {
                    mutationRetry[pin]=(mutationRetry[pin]?:DeliveryRetryState()).failed(SystemClock.elapsedRealtime())
                    status.value="تعديل أو حذف الرسالة بانتظار دعم الهاتف الآخر واتصاله."
                }
            }
        }.invokeOnCompletion { mutationSending.finish(pin);refresh() }
    }

    fun send(peer: Peer) = send(peer, automatic = false)

    private fun send(peer: Peer, automatic: Boolean) {
        if(closed)return
        if(!accountEnabled) {
            if(!automatic)status.value="الاتصال المباشر غير متاح حالياً. تبقى الرسائل المعلّقة محفوظة."
            return
        }
        if(automatic && retryStates[peer.pin]?.canRetry(SystemClock.elapsedRealtime())==false)return
        if(!sending.tryStart(peer.pin))return
        scope.launch {
            try {
                if (automatic && retryStates[peer.pin]?.canRetry(SystemClock.elapsedRealtime()) == false) return@launch
                for(batch in 0 until 4) {
                    if(closed || !accountEnabled)break
                    // Do not reuse a stale endpoint or send queued data to an unlinked identity.
                    val current = store.peers().firstOrNull { it.pin == peer.pin } ?: break
                    // Legacy text/images must never be blocked by a file awaiting an upgraded peer.
                    val legacy = store.pendingRefs(peer.pin, attachmentOnly = false, limit=5)
                    val extended = legacy.isEmpty()
                    val pending = if (extended) store.pendingRefs(peer.pin, attachmentOnly = true, limit=5) else legacy
                    if (pending.isEmpty()) {
                        retryStates.remove(peer.pin)
                        break
                    }
                    withPeer(current) { socket ->
                        val output = DataOutputStream(socket.outputStream)
                        val input = DataInputStream(socket.inputStream)
                        output.writeInt(MAGIC)
                        output.writeByte(if (extended) TRANSFER_FILES else TRANSFER)
                        if (extended) {
                            output.flush()
                            // An old peer closes unknown operations. No file bytes are sent to it.
                            check(input.readUnsignedByte() == ACCEPTED)
                        }
                        output.writeInt(pending.size)
                        output.flush()
                        for (message in pending) {
                            require(accountEnabled && store.canCommunicate(current.pin))
                            // The count is fixed for HFC1 compatibility. Abort if a queued
                            // original disappeared instead of transmitting a stale snapshot.
                            val original=store.pendingOriginal(current.pin,message.id,message.kind)
                                ?:throw IOException("Queued original no longer eligible")
                            try{
                                require(accountEnabled && store.canCommunicate(current.pin))
                                output.writeUTF(message.id)
                                output.writeByte(message.kind)
                                output.writeInt(original.size)
                                output.write(original)
                                output.flush()
                                check(input.readUnsignedByte() == ACCEPTED)
                                store.acknowledge(current.pin,message.id)
                            }finally{original.fill(0)}
                            sendSignals(peer.pin)
                            sendAutoExpiry(peer.pin)
                            retryStates.remove(peer.pin)
                            refresh()
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (!closed) {
                    val previous = retryStates[peer.pin] ?: DeliveryRetryState()
                    retryStates[peer.pin] = previous.failed(SystemClock.elapsedRealtime())
                    status.value = "بقيت الرسائل معلّقة. تأكد من عنوان الهاتف الآخر وأن التطبيق مفتوح."
                }
            }
        }.invokeOnCompletion { sending.finish(peer.pin) }
    }

    /** Bounded direct owner-roster retry, independent from group text delivery. */
    fun sendRosters(groupId:String,pin:String,automatic:Boolean=false) {
        val groupStore=groups?:return
        val key=groupId to pin
        if(closed || !accountEnabled || !store.canCommunicate(pin))return
        if(automatic && rosterRetry[key]?.canRetry(SystemClock.elapsedRealtime())==false)return
        if(!rosterSending.tryStart(key))return
        scope.launch {
            try {
                repeat(16) {
                    if(closed || !accountEnabled || !store.canCommunicate(pin))return@launch
                    if(groupStore.nextRoster(pin,groupId)==null)return@launch
                    val peer=store.peers().firstOrNull{it.pin==pin}?:return@launch
                    val sent=withPeer(peer){socket->
                        val input=DataInputStream(socket.inputStream);val output=DataOutputStream(socket.outputStream)
                        output.writeInt(MAGIC);output.writeByte(GroupRosterWire.OPERATION);output.flush()
                        GroupRosterWire.send(input,output,{
                            if(accountEnabled && store.canCommunicate(pin))groupStore.nextRoster(pin,groupId)else null
                        }){pending,digest->groupStore.acknowledgeRoster(pending,digest)}
                    }
                    if(!sent)return@launch
                    rosterRetry.remove(key);refresh()
                }
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){if(!closed && accountEnabled){
                rosterRetry[key]=(rosterRetry[key]?:DeliveryRetryState()).failed(SystemClock.elapsedRealtime())
                if(!automatic)status.value="بقيت تحديثات عضوية معلّقة."
            }}
        }.invokeOnCompletion { rosterSending.finish(key);refresh() }
    }

    /** Explicit retry/send action; at most one batch per group and two concurrent batches. */
    fun sendGroup(id: String,automatic:Boolean=false) {
        val groupStore = groups ?: return
        if (closed || !accountEnabled || !groupSending.tryStart(id)) return
        scope.launch {
            try {
                val group = groupStore.get(id) ?: return@launch
                for (recipient in group.verified.roster.memberPins.filter { it != identity.pin }) {
                    if (closed || !accountEnabled) break
                    val retryKey=id to recipient
                    if(automatic && groupRetry[retryKey]?.canRetry(SystemClock.elapsedRealtime())==false)continue
                    try {
                        // Bound one action; no unbounded loop or cross-peer fallback.
                        for (attempt in 0 until 25) {
                            if (closed || !accountEnabled) break
                            val current = store.peers().firstOrNull { it.pin == recipient } ?: break
                            if (groupStore.pendingText(id,recipient).isEmpty()) break
                            val sent = withPeer(current) { socket ->
                                val input = DataInputStream(socket.inputStream)
                                val output = DataOutputStream(socket.outputStream)
                                output.writeInt(MAGIC)
                                output.writeByte(GroupWire.OPERATION)
                                output.flush()
                                GroupWire.send(input,output,id, {
                                    // Recheck current pairing and roster after negotiation.
                                    if (!accountEnabled || !store.canCommunicate(recipient)) null
                                    else groupStore.pendingText(id,recipient).firstOrNull()
                                }) { pending,digest ->
                                    groupStore.acknowledgeText(id,pending.messageId,pending.revision,digest,recipient)
                                    groupRetry.remove(retryKey)
                                    refresh()
                                }
                            }
                            if (!sent) break
                        }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) {
                        if (!closed && accountEnabled){
                            groupRetry[retryKey]=(groupRetry[retryKey]?:DeliveryRetryState()).failed(SystemClock.elapsedRealtime())
                            if(!automatic)status.value="بقيت بعض رسائل المجموعة معلّقة."
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (!closed && accountEnabled && !automatic) status.value="تعذّر فحص رسائل المجموعة."
            }
        }.invokeOnCompletion { groupSending.finish(id);refresh() }
    }

    /** Explicit transfer action. Each operation reconnects with the currently paired identity. */
    fun sendLargeFile(recipient: String,id: String) {
        val runtime = files ?: return
        if (closed || !accountEnabled || !store.canCommunicate(recipient)) return
        val lease=runtime.begin(recipient,id) ?: return
        scope.launch {
            try {
                fun allowed()=accountEnabled && !closed && runtime.allowed(lease) && store.canCommunicate(recipient)
                val retryBudget=TransferRetryBudget()
                suspend fun <T> exchange(action: (DataInputStream,DataOutputStream)->T): T {
                    while (true) {
                        check(allowed())
                        val peer = store.peers().firstOrNull { it.pin==recipient } ?: error("Peer unlinked")
                        try {
                            return withPeer(peer) { socket ->
                                check(allowed())
                                val input=DataInputStream(socket.inputStream)
                                val output=DataOutputStream(socket.outputStream)
                                output.writeInt(MAGIC); output.writeByte(LargeFileWire.OPERATION); output.flush()
                                action(input,output)
                            }
                        } catch (failure: IOException) {
                            if (!allowed()) throw failure
                            val wait=retryBudget.nextDelay(failure) ?: throw failure
                            delay(wait)
                        }
                    }
                }
                val offered=exchange { i,o -> LargeFileWire.offer(i,o,runtime.send,recipient,id,::allowed) }
                if (offered==FileReceiveState.OFFERED) {
                    status.value="بانتظار قبول الملف عند المستلم."
                    return@launch
                }
                if (offered==FileReceiveState.CANCELLED) {
                    status.value="ألغى المستلم الملف."
                    return@launch
                }
                if (runtime.send.progress(recipient,id)?.state==FileSendState.COMPLETE) return@launch
                for (part in 0 until LargeFileCodec.MAX_CHUNKS) {
                    if (!runtime.allowed(lease) || closed) return@launch
                    if (runtime.send.progress(recipient,id)?.state==FileSendState.CHUNKS_ACKED) break
                    if (!exchange { i,o -> LargeFileWire.chunk(i,o,runtime.send,recipient,id,::allowed) }) break
                    refresh()
                }
                if (allowed() && runtime.send.progress(recipient,id)?.state==FileSendState.CHUNKS_ACKED) {
                    exchange { i,o -> LargeFileWire.finish(i,o,runtime.send,recipient,id,::allowed) }
                    status.value="اكتمل نقل الملف."
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                if (!closed && runtime.allowed(lease)) status.value="نقل الملف معلّق. أعد المحاولة لاستئنافه."
            }
        }.invokeOnCompletion { if(runtime.stop(lease))refresh() }
    }

    /** Explicit, retryable cancellation notification for an already locally cancelled file. */
    fun cancelRemoteLargeFile(recipient: String,id: String) {
        val runtime = files ?: return
        if(closed || !accountEnabled || !store.canCommunicate(recipient))return
        val lease=runtime.begin(recipient,id) ?: return
        scope.launch {
            try {
                val peer = store.peers().firstOrNull { it.pin == recipient } ?: error("Peer unlinked")
                withPeer(peer) { socket ->
                    require(accountEnabled && runtime.allowed(lease) && store.canCommunicate(recipient))
                    val input=DataInputStream(socket.inputStream)
                    val output=DataOutputStream(socket.outputStream)
                    output.writeInt(MAGIC); output.writeByte(LargeFileWire.OPERATION); output.flush()
                    LargeFileWire.cancel(input,output,runtime.send,recipient,id){accountEnabled && !closed && runtime.allowed(lease) && store.canCommunicate(recipient)}
                }
                status.value="تم تأكيد إلغاء النقل عند المستلم."
            } catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){if(!closed)status.value="تم الإلغاء محلياً؛ لم يؤكد المستلم الإلغاء."}
        }.invokeOnCompletion { if(runtime.stop(lease))refresh() }
    }

    private fun checkedGroup(offer:GroupCallOffer):VerifiedGroupRoster {
        val current=requireNotNull(groups?.get(offer.groupId))
        require(current.state==GroupLocalState.ACTIVE && !current.conflicted &&
            current.requiredRevision==current.verified.roster.revision && offer.matches(current.verified))
        val members=current.verified.roster.memberPins
        require(identity.pin in members && members.all{it==identity.pin || store.canCommunicate(it)})
        return current.verified
    }

    private fun groupPermission():Boolean {
        val context=mediaContext?:return false
        return VideoCallMedia.microphonePermitted(context)
    }

    fun callGroup(offer:GroupCallOffer) {
        scope.launch {
            val attempt=CallAttempt(identity.pin,true,if(offer.video)CallKind.VIDEO else CallKind.AUDIO)
            var handedOff=false
            try{
                require(offer.initiator==identity.pin && videoForeground && accountEnabled && groupPermission())
                val session=reserveConference(offer,checkedGroup(offer),null)?:run{attempt.outcome=CallOutcome.BUSY;return@launch}
                attempt.outcome=CallOutcome.NOT_ACCEPTED
                runConference(session,attempt);handedOff=true
                for(pin in session.members-identity.pin)scope.launch {
                    try{
                        if(!session.running)return@launch
                        val peer=requireNotNull(store.peers().firstOrNull{it.pin==pin})
                        withPeer(peer){socket->
                            socket.soTimeout=RING_TIMEOUT+5000
                            val input=DataInputStream(socket.inputStream);val output=DataOutputStream(socket.outputStream)
                            require(session.running && videoForeground && accountEnabled)
                            output.writeInt(MAGIC);output.writeByte(GroupCallProtocol.INVITE);output.flush()
                            require(input.readUnsignedByte()==GroupCallProtocol.READY && input.readUnsignedByte()==GroupCallProtocol.VERSION)
                            require(session.running && videoForeground && accountEnabled)
                            GroupCallProtocol.write(output,offer)
                            input.readUnsignedByte() // acceptance alone never starts media
                        }
                    }catch(_:Exception){}
                }
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){status.value="تعذّرت المكالمة الجماعية. تحقق من العضوية والربط والأذونات."}
            finally{if(!handedOff)finishGroupAttempt(offer,attempt)}
        }
    }

    private fun reserveConference(offer:GroupCallOffer,roster:VerifiedGroupRoster,request:IncomingGroup?):GroupConference? {
        val context=mediaContext?:return null
        val members=roster.roster.memberPins.toSet()
        val authorization=MediaAuthorization{checkedGroup(offer);true}
        synchronized(lock){
            if(closed || !accountEnabled || !foreground || !videoForeground || active!=null ||
                conference.value!=null || incomingGroup.value!==request || !groupPermission())return null
            val session=GroupConference(offer,roster.roster.title,members,identity.pin,context,scope,
                {videoForeground && accountEnabled && !closed && authorization.permitted() && VideoCallMedia.microphonePermitted(context)},
                {muted.value})
            incomingGroup.value=null
            muted.value=false;callQuality.value=CallQuality.UNKNOWN;audioRoute.value=AudioRouteChoice.DEFAULT
            callSession.value=offer.sessionId
            conference.value=session
            return session
        }
    }

    private fun finishGroupAttempt(offer:GroupCallOffer,attempt:CallAttempt){
        runCatching{groups?.recordGroupCall(offer,attempt.record())}
        refresh()
    }

    private fun runConference(session:GroupConference,attempt:CallAttempt) {
        for(pin in session.members-identity.pin)if(GroupCallProtocol.opensLink(identity.pin,pin))scope.launch {
            // Each pair has a single connecting side; bounded reconnect attempts per session.
            val budget=GroupReconnectBudget()
            while(session.running && !closed && accountEnabled && videoForeground) {
                if(!session.hasLink(pin)){
                    if(!budget.canAttempt())return@launch
                    budget.started()
                    var connectedAt:Long?=null
                    try{
                        checkedGroup(session.offer)
                        val peer=requireNotNull(store.peers().firstOrNull{it.pin==pin})
                        withPeer(peer){socket->
                            val input=DataInputStream(socket.inputStream);val output=DataOutputStream(socket.outputStream)
                            require(session.running && videoForeground && accountEnabled)
                            output.writeInt(MAGIC);output.writeByte(GroupCallProtocol.LINK);output.flush()
                            require(input.readUnsignedByte()==GroupCallProtocol.READY && input.readUnsignedByte()==GroupCallProtocol.VERSION)
                            require(session.running && videoForeground && accountEnabled)
                            GroupCallProtocol.write(output,session.offer)
                            if(input.readUnsignedByte()==ACCEPTED){
                                connectedAt=SystemClock.elapsedRealtime()
                                session.link(pin,socket,input,output)
                            }
                        }
                    }catch(cancelled:CancellationException){throw cancelled}
                    catch(_:Exception){}
                    finally{budget.finished(connectedAt?.let{(SystemClock.elapsedRealtime()-it).coerceAtLeast(0)}?:0)}
                }
                delay(2000)
            }
        }
        scope.launch {
            try{
                session.runMedia{
                    synchronized(lock){
                        require(conference.value===session && session.running)
                        audioRouting?.begin();callActive.value=true
                        attempt.answered()
                    }
                }
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){
                if(attempt.outcome!=CallOutcome.ANSWERED)attempt.outcome=CallOutcome.FAILED
                status.value="تعذّر تشغيل وسائط المكالمة الجماعية."
            }
            finally{
                session.close()
                synchronized(lock){
                    if(conference.value===session){
                        audioRouting?.end();callActive.value=false;callSession.value=null
                        muted.value=false;callQuality.value=CallQuality.UNKNOWN;audioRoute.value=AudioRouteChoice.DEFAULT
                        conference.value=null
                    }
                }
                finishGroupAttempt(session.offer,attempt)
            }
        }
    }

    private fun handleGroupCall(operation:Int,socket:SSLSocket,input:DataInputStream,output:DataOutputStream,peer:Peer){
        if(mediaContext==null)return
        output.writeByte(GroupCallProtocol.READY);output.writeByte(GroupCallProtocol.VERSION);output.flush()
        val offer=GroupCallProtocol.read(input)
        val roster=checkedGroup(offer)
        if(operation==GroupCallProtocol.LINK){
            val session=conference.value
            if(session==null || session.offer!=offer || !session.running ||
                !GroupCallProtocol.opensLink(peer.pin,identity.pin) || peer.pin !in session.members || session.hasLink(peer.pin)){
                output.writeByte(REJECTED);output.flush();return
            }
            session.link(peer.pin,socket,input,output){output.writeByte(ACCEPTED);output.flush()}
            return
        }
        require(peer.pin==offer.initiator && peer.pin!=identity.pin)
        val request=IncomingGroup(offer,roster.roster.title,peer,CompletableDeferred())
        val attempt=CallAttempt(peer.pin,false,if(offer.video)CallKind.VIDEO else CallKind.AUDIO)
        var handedOff=false
        try{
            val reservation=synchronized(lock){
                when{
                    incomingGroup.value?.offer==offer || conference.value?.offer==offer->2
                    closed || !accountEnabled || !videoForeground || active!=null ||
                        conference.value!=null || incomingGroup.value!=null->0
                    else->{incomingGroup.value=request;1}
                }
            }
            if(reservation!=1){
                // A duplicate concurrent invitation must not write BUSY before the real attempt ends.
                if(reservation==2)handedOff=true
                else attempt.outcome=CallOutcome.BUSY
                output.writeByte(REJECTED);output.flush();return
            }
            val answer=runBlocking{withTimeoutOrNull(RING_TIMEOUT.toLong()){request.answer.await()}}
            attempt.outcome=when(answer){null->CallOutcome.MISSED;false->CallOutcome.NOT_ACCEPTED;true->CallOutcome.FAILED}
            val session=if(answer==true)reserveConference(offer,checkedGroup(offer),request)else null
            if(session!=null){
                try{output.writeByte(ACCEPTED);output.flush()}
                catch(failure:Exception){session.close();runConference(session,attempt);handedOff=true;throw failure}
                runConference(session,attempt);handedOff=true
            }else{output.writeByte(REJECTED);output.flush()}
        }finally{
            incomingGroup.compareAndSet(request,null)
            if(!handedOff)finishGroupAttempt(offer,attempt)
        }
    }

    fun callVideo(peer:Peer) = dial(peer,true)
    fun call(peer:Peer) = dial(peer,false)

    private fun finishAttempt(attempt:CallAttempt) {
        runCatching{store.recordCall(attempt.record())}
        refresh()
    }

    private fun dial(peer:Peer,video:Boolean) {
        val context=mediaContext
        if(video && (context==null || !videoForeground || !VideoCallMedia.microphonePermitted(context)))return
        scope.launch {
            val attempt=CallAttempt(peer.pin,true,if(video)CallKind.VIDEO else CallKind.AUDIO)
            try {
                val current=store.peers().firstOrNull{it.pin==peer.pin}?:return@launch
                withPeer(current){socket->
                    if(!claim(socket,video)) {
                        attempt.outcome=CallOutcome.BUSY
                        return@withPeer
                    }
                    try {
                        socket.soTimeout=RING_TIMEOUT+5000
                        val input=DataInputStream(socket.inputStream);val output=DataOutputStream(socket.outputStream)
                        output.writeInt(MAGIC);output.writeByte(if(video)VideoCallProtocol.OPERATION else CALL);output.flush()
                        if(video)require(input.readUnsignedByte()==VideoCallProtocol.READY &&
                            input.readUnsignedByte()==VideoCallProtocol.VERSION)
                        status.value=if(video)"جارٍ الاتصال بالفيديو بـ ${peer.name}…" else "جارٍ الاتصال بـ ${peer.name}…"
                        if(input.readUnsignedByte()==ACCEPTED && accountEnabled && store.canCommunicate(peer.pin) &&
                            (!video || videoForeground)) {
                            attempt.answered()
                            startMedia(socket,peer.pin,video)
                        } else {
                            attempt.outcome=CallOutcome.NOT_ACCEPTED
                            status.value="لم تُقبل المكالمة."
                        }
                    }finally{release(socket)}
                }
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){if(!closed)status.value="تعذّرت المكالمة أو انتهت."}
            finally{finishAttempt(attempt)}
        }
    }

    private fun startMedia(socket:SSLSocket,pin:String,video:Boolean) {
        require(accountEnabled && store.canCommunicate(pin))
        audioRouting?.begin()
        val monitor=CallGapMonitor{callQuality.value=it}
        val authorization=MediaAuthorization{store.canCommunicate(pin)}
        callActive.value=true
        if(video) {
            val context=requireNotNull(mediaContext)
            require(videoForeground && VideoCallMedia.microphonePermitted(context))
            cameraFacing.value=VideoCameraSource.defaultFacing(context)
            cameraEnabled.value=false;cameraRevision.incrementAndGet();videoActive.value=true
            status.value="مكالمة فيديو نشطة"
            VideoCallMedia.run(context,socket,scope,
                {videoForeground && accountEnabled && !closed && !socket.isClosed && authorization.permitted()},
                {muted.value},{cameraEnabled.value},{cameraFacing.value},{cameraRevision.get()},
                {revision->synchronized(lock){if(active===socket && cameraRevision.get()==revision)disableVideoCamera()}},
                {revision,image->synchronized(lock){
                    if(active===socket && cameraRevision.get()==revision && (image==null ||
                        (cameraEnabled.value && videoForeground && !closed)))localVideo.value=image
                }},
                {image->synchronized(lock){if(active===socket)remoteVideo.value=image}},
                monitor::audioArrived,{profile->synchronized(lock){if(active===socket)videoCaptureProfile.value=profile}})
        } else {
            status.value="مكالمة صوتية نشطة"
            audio(socket,authorization,monitor)
        }
    }

    private fun handleIncomingCall(socket:SSLSocket,output:DataOutputStream,peer:Peer,video:Boolean) {
        val attempt=CallAttempt(peer.pin,false,if(video)CallKind.VIDEO else CallKind.AUDIO)
        try {
            if(video) {
                if(!supportsVideo)return
                output.writeByte(VideoCallProtocol.READY);output.writeByte(VideoCallProtocol.VERSION);output.flush()
            }
            if(!claim(socket,video)) {
                attempt.outcome=CallOutcome.BUSY
                output.writeByte(REJECTED);output.flush();return
            }
            val request=IncomingCall(peer,CompletableDeferred(),video)
            incoming.value=request
            try {
                val answer=runBlocking{withTimeoutOrNull(RING_TIMEOUT.toLong()){request.answer.await()}}
                incoming.compareAndSet(request,null)
                val permitted=answer==true && foreground && accountEnabled && store.canCommunicate(peer.pin) &&
                    (!video || (videoForeground && mediaContext?.let(VideoCallMedia::microphonePermitted)==true))
                attempt.outcome=if(answer==null)CallOutcome.MISSED else CallOutcome.NOT_ACCEPTED
                output.writeByte(if(permitted)ACCEPTED else REJECTED);output.flush()
                if(permitted) {
                    attempt.answered()
                    startMedia(socket,peer.pin,video)
                }
            } finally {
                incoming.compareAndSet(request,null);release(socket)
                if(!closed)status.value="انتهت المكالمة."
            }
        }finally{finishAttempt(attempt)}
    }

    fun prepareScreenShare(pin:String):ScreenShareConsent.Request? {
        if(closed || !accountEnabled || !videoForeground || !store.canCommunicate(pin))return null
        return screenShare.prepare(pin,SystemClock.elapsedRealtime())
    }

    /** Called only by the nonexported foreground service after a fresh OS consent result. */
    fun runOutgoingScreenShare(pin:String,id:String,externalAllowed:()->Boolean,
                               createSource:(()->Boolean)->ScreenFrameSource){
        if(closed || !accountEnabled || !videoForeground || !externalAllowed() || !store.canCommunicate(pin)){
            screenShare.cancelConsent(id);return
        }
        val peer=store.peers().firstOrNull{it.pin==pin}?:run{screenShare.cancelConsent(id);return}
        val lease=screenShare.claimOutgoing(id,pin,peer.name,SystemClock.elapsedRealtime())?:return
        fun allowed()=runCatching{screenShare.isCurrent(lease) && !closed && accountEnabled && externalAllowed() && store.canCommunicate(pin)}.getOrDefault(false)
        try{
            withPeer(peer){socket->
                require(screenShare.attach(lease,socket) && allowed())
                socket.soTimeout=RING_TIMEOUT+5000
                val input=DataInputStream(socket.inputStream);val output=DataOutputStream(socket.outputStream)
                output.writeInt(MAGIC);output.writeByte(ScreenShareProtocol.OPERATION);output.flush()
                require(input.readUnsignedByte()==ScreenShareProtocol.READY && input.readUnsignedByte()==ScreenShareProtocol.VERSION)
                ScreenShareProtocol.writeOffer(output,id)
                if(input.readUnsignedByte()!=ScreenShareProtocol.ACCEPTED){
                    status.value="لم تُقبل مشاركة الشاشة.";return@withPeer
                }
                require(allowed() && screenShare.accepted(lease))
                // No capture before both system consent and the authenticated peer's acceptance.
                val source=createSource(::allowed)
                require(screenShare.attach(lease,source) && allowed())
                socket.soTimeout=6000
                var sequence=1L
                while(allowed() && source.running){
                    val frame=source.takeFrame()
                    try{
                        if(!allowed() || !source.running)break
                        ScreenShareProtocol.writePacket(output,sequence,frame)
                        ScreenShareProtocol.requireAck(input,sequence)
                    }finally{frame?.fill(0)}
                    if(sequence==Long.MAX_VALUE)break
                    sequence++
                    Thread.sleep(350)
                }
            }
        }catch(_:Exception){
            if(screenShare.isCurrent(lease) && !closed)status.value="تعذّرت مشاركة الشاشة أو انتهت."
        }finally{screenShare.finish(lease)}
    }

    private fun receiveScreenShare(socket:SSLSocket,input:DataInputStream,output:DataOutputStream,peer:Peer){
        output.writeByte(ScreenShareProtocol.READY);output.writeByte(ScreenShareProtocol.VERSION);output.flush()
        val id=ScreenShareProtocol.readOffer(input)
        val lease=if(videoForeground && accountEnabled && store.canCommunicate(peer.pin))
            screenShare.claimIncoming(id,peer.pin,peer.name)else null
        if(lease==null){output.writeByte(ScreenShareProtocol.REJECTED);output.flush();return}
        fun allowed()=runCatching{screenShare.isCurrent(lease) && !closed && videoForeground && accountEnabled && store.canCommunicate(peer.pin)}.getOrDefault(false)
        try{
            require(screenShare.attach(lease,socket) && allowed())
            val answer=runBlocking{withTimeoutOrNull(RING_TIMEOUT.toLong()){lease.answer.await()}}
            val accepted=answer==true && allowed() && screenShare.accepted(lease)
            output.writeByte(if(accepted)ScreenShareProtocol.ACCEPTED else ScreenShareProtocol.REJECTED);output.flush()
            if(!accepted)return
            socket.soTimeout=6000
            var sequence=1L;var lastFrame=0L
            while(allowed()){
                val frame=ScreenShareProtocol.readPacket(input,sequence)
                if(!allowed())break
                val now=SystemClock.elapsedRealtime()
                if(frame!=null){
                    require(ScreenCaptureSource.boundedJpeg(frame))
                    screenShare.publish(lease,frame);lastFrame=now
                }else if(now-lastFrame>2000L)screenShare.publish(lease,null)
                if(!allowed())break
                ScreenShareProtocol.acknowledge(output,sequence)
                if(sequence==Long.MAX_VALUE)break
                sequence++
            }
        }finally{screenShare.finish(lease)}
    }

    private inline fun <T> withPeer(peer: Peer, action: (SSLSocket) -> T): T {
        val socket = connect(peer)
        try {
            return socket.use(action)
        } finally {
            sockets.remove(socket)
        }
    }

    private fun connect(peer: Peer): SSLSocket {
        require(accountEnabled && store.canCommunicate(peer.pin))
        val factory = identity.context { accountEnabled && it == peer.pin && store.canCommunicate(it) }.socketFactory
        val socket = factory.createSocket() as SSLSocket
        synchronized(lock) {
            if (closed || !accountEnabled) {
                socket.close()
                throw IOException("Connection stopped")
            }
            sockets.add(socket)
        }
        try {
            socket.enabledProtocols = socket.supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }.toTypedArray()
            socket.tcpNoDelay = true
            socket.soTimeout = 10_000
            socket.connect(InetSocketAddress(peer.host, port), 5_000)
            socket.startHandshake()
            require(accountEnabled && !closed && store.canCommunicate(peer.pin))
            return socket
        } catch (failure: Exception) {
            socket.close()
            throw failure
        } finally {
            if (socket.isClosed) sockets.remove(socket)
        }
    }

    private fun receive(socket: SSLSocket) {
        socket.needClientAuth = true
        socket.enabledProtocols = socket.supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }.toTypedArray()
        socket.soTimeout = 10_000
        socket.tcpNoDelay = true
        socket.startHandshake()
        val certificate = socket.session.peerCertificates.first() as java.security.cert.X509Certificate
        val pin = PeerIdentity.fingerprint(certificate)
        if(!accountEnabled || !store.canCommunicate(pin)) return
        val peer = store.peers().firstOrNull { it.pin == pin } ?: return
        val input = DataInputStream(socket.inputStream)
        val output = DataOutputStream(socket.outputStream)
        require(input.readInt() == MAGIC)
        val operation=input.readUnsignedByte()
        require(accountEnabled && store.canCommunicate(pin))
        when (operation) {
            TRANSFER, TRANSFER_FILES -> {
                if (operation == TRANSFER_FILES) {
                    output.writeByte(ACCEPTED)
                    output.flush()
                }
                val count = input.readInt()
                require(count in 1..25)
                var notified=false
                repeat(count) {
                    require(accountEnabled && store.canCommunicate(pin))
                    val id = input.readUTF().also{require(UUID.fromString(it).toString()==it)}
                    val kind = input.readUnsignedByte()
                    val size = input.readInt()
                    require(if (operation == TRANSFER_FILES) kind == FILE else kind == TEXT || kind == IMAGE)
                    require(validPayloadSize(kind, size))
                    val bytes = ByteArray(size).apply { input.readFully(this) }
                    require(accountEnabled && store.canCommunicate(pin))
                    val inserted=try{store.receiveInserted(pin,id,kind,bytes,requireLinked=true)}finally{bytes.fill(0)}
                    if(inserted && !notified && accountEnabled){
                        receivedMessages.tryEmit(peer);notified=true
                    }
                    output.writeByte(ACCEPTED)
                    output.flush()
                    refresh()
                }
            }
            TypingProtocol.OPERATION -> {
                output.writeByte(TypingProtocol.VERSION);output.flush()
                require(input.readUnsignedByte()==TypingProtocol.ACTIVE)
                require(accountEnabled && store.canCommunicate(pin))
                if(videoForeground)typingUntil.update{entries->
                    TypingProtocol.accept(entries,pin,SystemClock.elapsedRealtime())
                }
            }
            SharedExpiryWire.OPERATION -> {
                SharedExpiryWire.receive(input,output){frame->
                    require(accountEnabled && !closed && store.canCommunicate(pin))
                    val request=SharedExpiryWire.decode(frame,pin,identity.pin)
                    store.applySharedExpiry(pin,false,request)
                }
                refresh()
            }
            MessageSignalCodec.OPERATION -> {
                MessageSignalCodec.receive(input,output){frame->
                    require(accountEnabled && store.canCommunicate(pin));store.receiveSignal(pin,identity.pin,frame)
                }
                refresh()
            }
            MessageMutationCodec.OPERATION -> {
                MessageMutationCodec.receive(input,output){frame->
                    require(accountEnabled && store.canCommunicate(pin))
                    store.receiveMutation(pin,identity.pin,frame)
                }
                refresh()
            }
            GroupRosterWire.OPERATION -> {
                val groupStore=groups?:return
                GroupRosterWire.receive(input,output){frame->
                    require(accountEnabled && store.canCommunicate(pin))
                    val result=groupStore.offer(frame,pin)
                    // A gap/conflict persists fail-closed, but cannot clear the sender's pending revision.
                    refresh()
                    require(result in setOf(RosterResult.STORED,RosterResult.UNCHANGED,RosterResult.STALE))
                }
                refresh()
            }
            GroupWire.OPERATION -> {
                val groupStore = groups ?: return
                GroupWire.receive(input,output) { id,frame ->
                    require(store.canCommunicate(pin))
                    require(accountEnabled)
                    if(groupStore.receiveTextResult(id,frame,pin).shouldNotify)receivedMessages.tryEmit(peer)
                }
                refresh()
            }
            LargeFileWire.OPERATION -> {
                val runtime=files ?: return
                require(store.canCommunicate(pin))
                LargeFileWire.receive(input,output,runtime.receive,pin,allowed={accountEnabled && !closed && store.canCommunicate(pin)}){
                    if(accountEnabled)receivedMessages.tryEmit(peer)
                }
                refresh()
            }
            GroupCallProtocol.INVITE, GroupCallProtocol.LINK -> handleGroupCall(operation,socket,input,output,peer)
            ScreenShareProtocol.OPERATION -> receiveScreenShare(socket,input,output,peer)
            VideoCallProtocol.OPERATION -> handleIncomingCall(socket,output,peer,true)
            CALL -> handleIncomingCall(socket,output,peer,false)
        }
    }

    private fun claim(socket: SSLSocket,video:Boolean=false): Boolean = synchronized(lock) {
        if (active != null || conference.value!=null || incomingGroup.value!=null || closed || !accountEnabled || !foreground || (video && !videoForeground)) return@synchronized false
        muted.value = false
        activeVideo=video
        callQuality.value=CallQuality.UNKNOWN
        audioRoute.value=AudioRouteChoice.DEFAULT
        callSession.value=UUID.randomUUID().toString()
        active = socket
        true
    }

    private fun release(socket: SSLSocket) {
        synchronized(lock) {
            if (active == socket) {
                active = null
                audioRouting?.end()
                callSession.value=null
                callQuality.value=CallQuality.UNKNOWN
                audioRoute.value=AudioRouteChoice.DEFAULT
                activeVideo=false
                videoActive.value=false
                videoCaptureProfile.value=VideoCaptureProfile.NORMAL
                cameraEnabled.value=false;cameraRevision.incrementAndGet()
                localVideo.value=null
                remoteVideo.value=null
                callActive.value = false
                muted.value = false
            }
        }
    }

    fun endCall() {
        incomingGroup.value?.answer?.complete(false)
        conference.value?.close()
        incoming.value?.answer?.complete(false)
        scope.launch { synchronized(lock) { active }?.close() }
    }

    @SuppressLint("MissingPermission")
    private fun audio(socket: SSLSocket,authorization:MediaAuthorization,monitor:CallGapMonitor) {
        val context=mediaContext
        fun live()=!socket.isClosed && accountEnabled && authorization.permitted() && (context==null || VideoCallMedia.microphonePermitted(context))
        require(live())
        val rate = 16_000
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val inputBuffer = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, encoding)
        val outputBuffer = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, encoding)
        require(inputBuffer > 0 && outputBuffer > 0)
        val recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate,
            AudioFormat.CHANNEL_IN_MONO, encoding, inputBuffer.coerceAtLeast(1280))
        try {
            val speaker = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(encoding)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(outputBuffer.coerceAtLeast(1280)).build()
            try {
                require(recorder.state==AudioRecord.STATE_INITIALIZED && speaker.state==AudioTrack.STATE_INITIALIZED && live())
                socket.soTimeout = 12_000
                val input = DataInputStream(socket.inputStream)
                val output = socket.outputStream
                recorder.startRecording()
                speaker.play()
                val writer = scope.launch {
                    val bytes = ByteArray(640)
                    try {
                        while (live()) {
                            if(!CallMediaPolicy.complete(bytes.size,::live){offset,count->recorder.read(bytes,offset,count)})break
                            PcmMutePolicy.apply(bytes, bytes.size, muted.value)
                            if(!live())break
                            output.write(bytes)
                        }
                    } catch (_: Exception) {
                    } finally {
                        socket.close()
                    }
                }
                try {
                    val bytes = ByteArray(640)
                    while (live()) {
                        input.readFully(bytes)
                        if(!live())break
                        monitor.audioArrived()
                        if(!CallMediaPolicy.complete(bytes.size,::live){offset,count->speaker.write(bytes,offset,count)})break
                    }
                } finally {
                    socket.close()
                    runCatching { recorder.stop() }
                    runBlocking { writer.join() }
                }
            } finally {
                speaker.release()
            }
        } finally {
            recorder.release()
        }
    }

    fun refresh() = updates.update { it + 1 }

    override fun close() {
        synchronized(lock) {
            closed = true
            files?.pauseAll()
            screenShare.stopAll()
            incomingGroup.value?.answer?.complete(false)
            conference.value?.close()
            incoming.value?.answer?.complete(false)
            runCatching { listener?.close() }
            sockets.forEach { runCatching { it.close() } }
        }
        scope.cancel()
    }

    companion object {
        const val TEXT = 1
        const val IMAGE = 2
        const val FILE = 3
        private const val MAGIC = 0x48464331
        private const val TRANSFER = 1
        private const val CALL = 2
        private const val TRANSFER_FILES = 3
        private const val ACCEPTED = 1
        private const val REJECTED = 0
        private const val RING_TIMEOUT = 25_000
    }
}
