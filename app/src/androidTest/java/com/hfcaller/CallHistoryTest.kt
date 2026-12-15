package com.hfcaller
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
@RunWith(AndroidJUnit4::class)
class CallHistoryTest {
    @Test fun persistsBoundedHistoryWithoutChangingMessages(){
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val name="calls-${UUID.randomUUID()}"
        val pin="a".repeat(64)
        try{
            ChatStore(context,name).use{store->
                repeat(501){i->
                    store.recordCall(CallRecord(UUID.randomUUID().toString(),pin,true,CallKind.AUDIO,
                        CallOutcome.NOT_ACCEPTED,(i+1).toLong(),0))
                }
                assertEquals(500,store.callHistory().size)
                assertEquals(501L,store.callHistory().first().startedAt)
                assertEquals(2L,store.callHistory().last().startedAt)
            }
            ChatStore(context,name).use{store->
                assertEquals(500,store.callHistory().size)
                assertTrue(store.messages(pin).isEmpty())
                store.clearCallHistory();assertTrue(store.callHistory().isEmpty())
            }
        }finally{context.deleteDatabase(name)}
    }
}
