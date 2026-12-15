package com.hfcaller
import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.util.UUID
class GroupArchiveCallCodecTest {
    @Test fun boundedCallHistoryRoundtrip(){
        val h=GroupArchiveHeader("a".repeat(64),UUID(0,1).toString(),"b".repeat(64),5,"Group")
        val call=GroupArchiveCall(UUID(0,2).toString(),h.source,true,"VIDEO","ANSWERED",100,200)
        val raw=ByteArrayOutputStream().also{out->
            DataOutputStream(out).use{GroupArchiveCodec.write(it,h,emptySequence(),sequenceOf(call))}
        }.toByteArray()
        val restored=mutableListOf<GroupArchiveCall>()
        GroupArchiveCodec.read(DataInputStream(ByteArrayInputStream(raw)),{assertEquals(h,it)},{_,_->error("unexpected message")},{_,c->restored.add(c)})
        assertEquals(listOf(call),restored)
        for(i in raw.indices)assertTrue(runCatching{
            GroupArchiveCodec.read(DataInputStream(ByteArrayInputStream(raw.copyOf(i))),{},{_,_->},{_,_->})
        }.isFailure)
        assertTrue(runCatching{
            GroupArchiveCodec.write(DataOutputStream(ByteArrayOutputStream()),h,emptySequence(),sequenceOf(call.copy(outgoing=false)))
        }.isFailure)
    }
}
