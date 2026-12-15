package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class MessageMutationTest {
    private val context=InstrumentationRegistry.getInstrumentation().targetContext
    private val a=Peer("A","+12025550101","127.0.0.1","a".repeat(64))
    private val b=Peer("B","+12025550102","127.0.0.1","b".repeat(64))
    @Test fun onlyOriginalSenderMayEditAndDeleteWithExactRevisionAndAck() {
        val sa="mut-a-${UUID.randomUUID()}";val sb="mut-b-${UUID.randomUUID()}"
        try {
            ChatStore(context,sa).use { sender->ChatStore(context,sb).use { receiver->
                sender.pair(b);receiver.pair(a)
                sender.queueForLinkedPin(b.pin,DirectConnection.TEXT,"original".toByteArray())
                val original=sender.pending(b.pin).single()
                receiver.receive(a.pin,original.id,original.kind,original.bytes)
                sender.acknowledge(original)
                sender.queueMutation(sender.messages(b.pin).single(),a.pin,MessageMutation.EDIT,"new")
                val (id,frame)=sender.pendingMutations(b.pin,a.pin).single()
                assertEquals("new",sender.messages(b.pin).single().bytes.toString(Charsets.UTF_8))
                assertTrue(sender.messages(b.pin).single().mutationPending)
                assertTrue(runCatching{sender.receiveMutation(b.pin,a.pin,frame)}.isFailure)
                receiver.receiveMutation(a.pin,b.pin,frame)
                receiver.receiveMutation(a.pin,b.pin,frame)
                assertEquals("new",receiver.messages(a.pin).single().bytes.toString(Charsets.UTF_8))
                assertEquals(1,receiver.searchMessages(a.pin,"new").size)
                assertTrue(receiver.searchMessages(a.pin,"original").isEmpty())
                sender.acknowledgeMutation(b.pin,id,MessageMutationCodec.digest(frame))
                sender.queueMutation(sender.messages(b.pin).single(),a.pin,MessageMutation.DELETE)
                val deletion=sender.pendingMutations(b.pin,a.pin).single().second
                receiver.receiveMutation(a.pin,b.pin,deletion)
                receiver.receiveMutation(a.pin,b.pin,deletion)
                assertTrue(sender.messages(b.pin).isEmpty())
                assertTrue(receiver.messages(a.pin).isEmpty())
                receiver.receive(a.pin,original.id,original.kind,original.bytes)
                assertTrue(receiver.messages(a.pin).isEmpty())
                assertTrue(runCatching{receiver.receiveMutation(a.pin,b.pin,frame)}.isFailure)
                sender.acknowledgeMutation(b.pin,id,MessageMutationCodec.digest(deletion))
                assertTrue(sender.pendingMutations(b.pin,a.pin).isEmpty())
            }}
        } finally {context.deleteDatabase(sa);context.deleteDatabase(sb)}
    }
}
