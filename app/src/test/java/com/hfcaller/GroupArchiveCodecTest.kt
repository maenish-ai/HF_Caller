package com.hfcaller

import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.util.UUID

class GroupArchiveCodecTest {
    private val header=GroupArchiveHeader("a".repeat(64),UUID(0,1).toString(),"b".repeat(64),3,"مجموعة")
    private val rows=(1..256).map{GroupArchiveMessage("c".repeat(64),UUID(0,it.toLong()).toString(),1,100L+it,"مرحبا $it")}
    private fun encode(records:List<GroupArchiveMessage>)=ByteArrayOutputStream().also{out->
        DataOutputStream(out).use{GroupArchiveCodec.write(it,header,records.asSequence())}
    }.toByteArray()
    @Test fun boundedCanonicalArchiveAndTruncation(){
        val result=mutableListOf<GroupArchiveMessage>()
        GroupArchiveCodec.read(DataInputStream(ByteArrayInputStream(encode(rows))),{assertEquals(header,it)},{_,m->result.add(m)})
        assertEquals(rows,result)
        val sample=encode(rows.take(2))
        for(i in sample.indices)assertTrue(runCatching{
            GroupArchiveCodec.read(DataInputStream(ByteArrayInputStream(sample.copyOf(i))),{},{_,_->})
        }.isFailure)
        assertTrue(runCatching{encode(listOf(rows[1],rows[0]))}.isFailure)
        assertTrue(runCatching{encode(listOf(rows[0],rows[0]))}.isFailure)
        assertTrue(runCatching{encode(rows+rows.last().copy(id=UUID(0,257).toString()))}.isFailure)
    }
}
