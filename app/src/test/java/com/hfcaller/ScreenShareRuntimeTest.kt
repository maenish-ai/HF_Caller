package com.hfcaller

import java.io.Closeable
import org.junit.Assert.*
import org.junit.Test

class ScreenShareRuntimeTest {
    @Test fun publishedFrameBelongsToExactAcceptedView(){
        val a="a".repeat(64);val b="b".repeat(64)
        val runtime=ScreenShareRuntime()
        val old=runtime.claimIncoming(java.util.UUID.randomUUID().toString(),a,"A")!!
        runtime.answer(old,true);runtime.accepted(old)
        val image=byteArrayOf(7)
        runtime.publish(old,image)
        assertSame(image,runtime.view.value?.frame)
        runtime.finish(old)
        val fresh=runtime.claimIncoming(java.util.UUID.randomUUID().toString(),b,"B")!!
        runtime.answer(fresh,true);runtime.accepted(fresh)
        runtime.publish(old,image)
        assertSame(fresh,runtime.view.value?.lease)
        assertNull(runtime.view.value?.frame)
        val next=byteArrayOf(8)
        runtime.publish(fresh,next);runtime.accepted(fresh)
        assertSame(next,runtime.view.value?.frame)
    }

    @Test fun stopBeforeTransportCancelsOnlyTheMatchingConsent(){
        val a="a".repeat(64);val b="b".repeat(64)
        val runtime=ScreenShareRuntime()
        val first=runtime.prepare(a,100)!!
        runtime.stopOutgoing(first.id)
        assertNull(runtime.claimOutgoing(first.id,a,"A",101))
        val second=runtime.prepare(b,102)!!
        runtime.stopOutgoing(first.id)
        val lease=runtime.claimOutgoing(second.id,b,"B",103)!!
        runtime.stopOutgoing(first.id)
        assertTrue(runtime.isCurrent(lease))
        runtime.stopOutgoing(second.id)
        assertNull(runtime.view.value)
    }

    @Test fun stoppedLeasesCannotAffectLaterSessions(){
        val a="a".repeat(64);val b="b".repeat(64)
        val runtime=ScreenShareRuntime()
        val request=runtime.prepare(a,100)!!
        val old=runtime.claimOutgoing(request.id,a,"A",101)!!
        var closed=0
        assertTrue(runtime.attach(old,Closeable{closed++}))
        assertNull(runtime.claimIncoming(request.id,b,"B"))
        runtime.stopOutgoing(old.id)
        assertEquals(1,closed)
        val incoming=runtime.claimIncoming(request.id,b,"B")!!
        assertFalse(runtime.accepted(incoming))
        assertTrue(runtime.answer(incoming,true));assertTrue(runtime.accepted(incoming))
        assertFalse(runtime.attach(old,Closeable{closed++}))
        runtime.finish(old);runtime.stopOutgoing(old.id)
        assertTrue(runtime.isCurrent(incoming))
        runtime.publish(incoming,byteArrayOf(1));assertNotNull(runtime.frame.value)
        runtime.stopIncoming();assertNull(runtime.frame.value);assertNull(runtime.view.value)
        assertEquals(2,closed)
    }
}
