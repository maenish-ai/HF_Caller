package com.hfcaller
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class MessageSignalStoreTest {
    private val context=InstrumentationRegistry.getInstrumentation().targetContext
    private val a=Peer("A","+12025550101","127.0.0.1","a".repeat(64))
    private val b=Peer("B","+12025550102","127.0.0.1","b".repeat(64))
    @Test fun reactionReceiptAndReplyAreScopedAndDurable(){
        val na="signal-a-${UUID.randomUUID()}";val nb="signal-b-${UUID.randomUUID()}"
        try{
            ChatStore(context,na).use{sender->ChatStore(context,nb).use{receiver->
                sender.pair(b);receiver.pair(a)
                val original=sender.queue(b,DirectConnection.TEXT,"one".toByteArray())
                receiver.receive(a.pin,original.id,original.kind,original.bytes)
                sender.acknowledge(original)
                val incoming=receiver.messages(a.pin).single()
                assertTrue(runCatching{receiver.queueSignal(incoming,b.pin,MessageSignalCodec.READ)}.isFailure)
                receiver.setReadReceipts(a.pin,true)
                receiver.queueSignal(incoming,b.pin,MessageSignalCodec.READ)
                receiver.queueSignal(incoming,b.pin,MessageSignalCodec.REACTION,"👍")
                val old=receiver.pendingSignals(a.pin,b.pin).single{MessageSignalCodec.decode(it,b.pin,a.pin).kind==MessageSignalCodec.REACTION}
                receiver.queueSignal(incoming,b.pin,MessageSignalCodec.REACTION,"❤️")
                receiver.acknowledgeSignal(a.pin,b.pin,old)
                receiver.pendingSignals(a.pin,b.pin).forEach{
                    sender.receiveSignal(b.pin,a.pin,it);receiver.acknowledgeSignal(a.pin,b.pin,it)
                }
                sender.receiveSignal(b.pin,a.pin,old)
                assertEquals("❤️",sender.signals(original,a.pin).single{it.second.kind==MessageSignalCodec.REACTION}.second.value)
                receiver.queueDraft(a,"reply",b.pin,incoming)
                val reply=receiver.pending(a.pin).single()
                assertTrue(receiver.pendingSignals(a.pin,b.pin).isEmpty())
                sender.receive(b.pin,reply.id,reply.kind,reply.bytes);receiver.acknowledge(reply)
                receiver.pendingSignals(a.pin,b.pin).forEach{sender.receiveSignal(b.pin,a.pin,it)}
                val visible=sender.messages(b.pin).single{!it.outgoing}
                assertEquals(original.id,sender.replyTarget(visible,a.pin)?.id)
                sender.pinMessage(original);assertEquals(original.id,sender.pinnedMessage(b.pin)?.id)
                sender.deleteLocal(original);assertNull(sender.pinnedMessage(b.pin));assertNull(sender.replyTarget(visible,a.pin))
            }}
        }finally{context.deleteDatabase(na);context.deleteDatabase(nb)}
    }
}
