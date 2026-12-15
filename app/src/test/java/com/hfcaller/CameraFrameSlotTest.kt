package com.hfcaller

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

class CameraFrameSlotTest {
    @Test fun stalePublisherCannotOverwriteNewCapture(){
        repeat(20){
            val slot=CameraFrameSlot<Int>()
            val old=slot.reset()
            assertTrue(slot.publish(old,1))
            val ready=CountDownLatch(1)
            val worker=thread{ready.await();repeat(20){slot.publish(old,99)}}
            val next=slot.reset()
            ready.countDown()
            assertTrue(slot.publish(next,2))
            worker.join()
            assertFalse(slot.current(old))
            assertFalse(slot.publish(old,3))
            assertNull(slot.take(old))
            assertEquals(2,slot.take(next))
            assertNull(slot.take(next))
            slot.reset()
            assertFalse(slot.publish(next,4))
        }
    }
}
