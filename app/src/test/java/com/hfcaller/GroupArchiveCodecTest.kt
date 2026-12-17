package com.hfcaller

import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.util.UUID

class GroupArchiveCodecTest {
    private val header=GroupArchiveHeader("a".repeat(64),UUID(0,1).toString(),"b".repeat(64),3,"مجموعة")
    private val rows=(1..256).map{GroupArchiveMessage("c".repeat(64),UUID(0,it.toLong()).toString(),1,100L+it,"مرحبا $it")}
    private fun encode(records:List<GroupArchiveMessage>,calls:List<GroupArchiveCall> = emptyList())=
        ByteArrayOutputStream().also{out->
            DataOutputStream(out).use{GroupArchiveCodec.write(it,header,records.asSequence(),calls.asSequence())}
        }.toByteArray()

    private fun writeString(out:DataOutputStream,value:String){
        val bytes=value.toByteArray(Charsets.UTF_8)
        out.writeInt(bytes.size);out.write(bytes)
    }
    private fun legacyArchive(body:ByteArray = "legacy".toByteArray()):ByteArray=
        ByteArrayOutputStream().also{buffer->DataOutputStream(buffer).use{out->
            out.writeInt(0x48464741);out.writeByte(1)
            out.writeUTF(header.source);out.writeUTF(header.groupId);out.writeUTF(header.owner);out.writeLong(header.revision)
            writeString(out,header.title)
            out.writeByte(1);out.writeUTF("c".repeat(64));out.writeUTF(UUID(0,9).toString())
            out.writeLong(1);out.writeLong(100);out.writeInt(body.size);out.write(body)
            out.writeByte(0)
        }}.toByteArray()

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

    @Test fun legacyV1ArchiveRemainsReadableAndV1CannotCarryCallRecords(){
        val result=mutableListOf<GroupArchiveMessage>()
        GroupArchiveCodec.read(DataInputStream(ByteArrayInputStream(legacyArchive())),{assertEquals(header,it)},{_,m->result.add(m)})
        assertEquals(1,result.size)
        assertEquals("legacy",result.single().body)
        val malformed=ByteArrayOutputStream().also{buffer->DataOutputStream(buffer).use{out->
            out.writeInt(0x48464741);out.writeByte(1)
            out.writeUTF(header.source);out.writeUTF(header.groupId);out.writeUTF(header.owner);out.writeLong(header.revision)
            writeString(out,header.title);out.writeByte(2)
            out.writeUTF(UUID(0,2).toString());out.writeUTF(header.source);out.writeBoolean(true)
            out.writeUTF("AUDIO");out.writeUTF("ANSWERED");out.writeLong(100);out.writeLong(10);out.writeByte(0)
        }}.toByteArray()
        assertTrue(runCatching{GroupArchiveCodec.read(DataInputStream(ByteArrayInputStream(malformed)),{},{_,_->})}.isFailure)
    }

    @Test fun v2CallHistoryRoundTripsAndRejectsInvalidDirectionAndOrder(){
        val calls=listOf(
            GroupArchiveCall(UUID(0,1).toString(),header.source,true,"AUDIO","ANSWERED",100,20),
            GroupArchiveCall(UUID(0,2).toString(),"d".repeat(64),false,"VIDEO","MISSED",200,0)
        )
        val found=mutableListOf<GroupArchiveCall>()
        GroupArchiveCodec.read(DataInputStream(ByteArrayInputStream(encode(emptyList(),calls))),{},{_,_->},{_,c->found.add(c)})
        assertEquals(calls,found)
        assertTrue(runCatching{encode(emptyList(),listOf(calls[0].copy(outgoing=false)))}.isFailure)
        assertTrue(runCatching{encode(emptyList(),calls.reversed())}.isFailure)
        assertTrue(runCatching{encode(emptyList(),listOf(calls[0],calls[0]))}.isFailure)
        assertTrue(runCatching{encode(emptyList(),listOf(calls[1].copy(durationMs=1)))}.isFailure)
    }

    @Test fun strictUtf8UnknownRecordsAndTrailingBytesAreRejected(){
        assertTrue(runCatching{GroupArchiveCodec.read(DataInputStream(ByteArrayInputStream(legacyArchive(byteArrayOf(0xc3.toByte(),0x28)))),{},{_,_->})}.isFailure)
        val valid=encode(emptyList())
        val unknown=valid.copyOf().also{it[it.size-1]=99}
        assertTrue(runCatching{GroupArchiveCodec.read(DataInputStream(ByteArrayInputStream(unknown)),{},{_,_->})}.isFailure)
        val trailing=valid+byteArrayOf(1)
        assertTrue(runCatching{GroupArchiveCodec.read(DataInputStream(ByteArrayInputStream(trailing)),{},{_,_->})}.isFailure)
        val badVersion=valid.copyOf().also{it[4]=3}
        assertTrue(runCatching{GroupArchiveCodec.read(DataInputStream(ByteArrayInputStream(badVersion)),{},{_,_->})}.isFailure)
    }

    @Test fun invalidHeaderAndMessageLimitsAreRejected(){
        assertTrue(runCatching{encode(listOf(rows.first().copy(body=" ")))}.isFailure)
        assertTrue(runCatching{encode(listOf(rows.first().copy(time=0)))}.isFailure)
        assertTrue(runCatching{encode(listOf(rows.first().copy(body="x".repeat(16_385))))}.isFailure)
        assertTrue(runCatching{
            val bad=header.copy(title="bad\u0000title")
            DataOutputStream(ByteArrayOutputStream()).use{GroupArchiveCodec.write(it,bad,emptySequence())}
        }.isFailure)
    }

    @Test fun fixedIdentifiersAreLengthBoundedAsciiBeforeAllocation(){
        fun malformed(source:String)=ByteArrayOutputStream().also{buffer->DataOutputStream(buffer).use{out->
            out.writeInt(0x48464741);out.writeByte(1);out.writeUTF(source)
        }}.toByteArray()
        assertTrue(runCatching{GroupArchiveCodec.read(DataInputStream(ByteArrayInputStream(malformed("a".repeat(50_000)))),{},{_,_->})}.isFailure)
        assertTrue(runCatching{GroupArchiveCodec.read(DataInputStream(ByteArrayInputStream(malformed("é".repeat(32)))),{},{_,_->})}.isFailure)
    }


    @Test fun isolatedSurrogateUtf8IsRejectedOnWrite() {
        // Java's UTF-8 encoder replaces malformed UTF-16 unless the codec checks round-trip fidelity.
        val invalidValues = listOf("bad\uD800value", "bad\uDC00value", "\uD800", "\uDC00")
        for (invalid in invalidValues) {
            assertTrue(runCatching {
                encode(listOf(rows.first().copy(body = invalid)))
            }.isFailure)
            assertTrue(runCatching {
                DataOutputStream(ByteArrayOutputStream()).use {
                    GroupArchiveCodec.write(it, header.copy(title = invalid), emptySequence())
                }
            }.isFailure)
        }
    }
}
