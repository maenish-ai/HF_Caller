package com.hfcaller

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom

/** HFB6: ordered, individually authenticated HFB5 envelopes for an HFB5 record stream.
 * Only a transactional parser that verifies EOF before committing may consume this stream. */
internal object SegmentedBackup {
    const val MAGIC=0x48464236
    private const val SECTION_MAGIC=0x48465331
    const val SECTION_BYTES=4*1024*1024
    private const val OVERHEAD=48
    private const val PREFIX=25 // section magic, archive ID, sequence, final flag
    const val MAX_PLAIN=BackupCodec.MAX_BYTES
    const val MAX_ENCRYPTED=MAX_PLAIN+4+7*(4+PREFIX+OVERHEAD)

    fun write(destination:OutputStream,password:CharArray,records:(DataOutputStream)->Unit){
        val out=DataOutputStream(destination)
        val id=ByteArray(16).also(SecureRandom()::nextBytes)
        val buffer=ByteArray(SECTION_BYTES)
        var sequence=0;var size=0;var total=0;var failed=false
        fun emit(final:Boolean){
            check(!failed)
            out.writeInt(PREFIX+size+OVERHEAD)
            BackupCodec.writeStaged(out,password,5){section->
                section.writeInt(SECTION_MAGIC);section.write(id);section.writeInt(sequence)
                section.writeByte(if(final)1 else 0);section.write(buffer,0,size)
            }
            sequence++;buffer.fill(0);size=0
        }
        val stream=object:OutputStream(){
            override fun write(b:Int)=write(byteArrayOf(b.toByte()),0,1)
            override fun write(b:ByteArray,off:Int,len:Int){
                check(!failed)
                try{
                    require(off>=0 && len>=0 && off<=b.size && len<=b.size-off && len<=MAX_PLAIN-total)
                    var p=off;val end=off+len
                    while(p<end){
                        if(size==SECTION_BYTES)emit(false)
                        val n=minOf(end-p,SECTION_BYTES-size)
                        b.copyInto(buffer,size,p,p+n);size+=n;p+=n;total+=n
                    }
                }catch(t:Throwable){failed=true;throw t}
            }
        }
        try{
            out.writeInt(MAGIC)
            DataOutputStream(stream).use(records)
            check(!failed);emit(true);out.flush()
        }finally{buffer.fill(0);id.fill(0)}
    }

    /** The record callback must read EOF inside its rollback-capable transaction.
     * A valid prefix is not proof of a complete archive. No plaintext is staged on disk. */
    fun readTransactional(source:InputStream,password:CharArray,records:(DataInputStream)->Unit){
        DataInputStream(source).use{input->
            require(input.readInt()==MAGIC)
            val stream=VerifiedSections(input,password)
            try{
                records(DataInputStream(stream))
                check(stream.verifiedEnd){"Transactional parser did not verify authenticated EOF"}
            }finally{stream.close()}
        }
    }

    private class VerifiedSections(private val input:DataInputStream,private val password:CharArray):InputStream(){
        private var archiveId:ByteArray?=null
        private var buffer=ByteArray(0)
        private var position=0;private var sequence=0;private var total=0
        private var final=false;private var closed=false;private var failed=false
        var verifiedEnd=false;private set
        private fun next():Boolean{
            check(!closed && !failed)
            if(position<buffer.size)return true
            buffer.fill(0);buffer=ByteArray(0);position=0
            if(final){verifiedEnd=true;return false}
            try{
                val length=input.readInt()
                require(length in PREFIX+OVERHEAD..PREFIX+SECTION_BYTES+OVERHEAD)
                val payload=length-PREFIX-OVERHEAD
                require(payload<=MAX_PLAIN-total && sequence<=MAX_PLAIN/SECTION_BYTES)
                var remaining=length
                val bounded=object:InputStream(){
                    override fun read():Int{
                        if(remaining==0)return -1
                        val b=input.read();require(b>=0);remaining--;return b
                    }
                    override fun read(b:ByteArray,off:Int,len:Int):Int{
                        if(len==0)return 0
                        if(remaining==0)return -1
                        val n=input.read(b,off,minOf(len,remaining));require(n>0);remaining-=n;return n
                    }
                }
                BackupCodec.readVersioned(bounded,password){version,section->
                    require(version==5 && section.readInt()==SECTION_MAGIC)
                    val id=ByteArray(16).apply(section::readFully)
                    val old=archiveId
                    if(old==null)archiveId=id else try{require(MessageDigest.isEqual(old,id))}finally{id.fill(0)}
                    require(section.readInt()==sequence)
                    val flag=section.readUnsignedByte();require(flag in 0..1)
                    require(flag==1 || payload==SECTION_BYTES)
                    require(flag==0 || sequence==0 || payload>0)
                    buffer=ByteArray(payload).apply(section::readFully)
                    require(section.read()==-1)
                    final=flag==1
                }
                require(remaining==0)
                total+=payload;sequence++
                if(final)require(input.read()==-1)
                if(buffer.isEmpty()){require(final);verifiedEnd=true;return false}
                return true
            }catch(t:Throwable){failed=true;buffer.fill(0);buffer=ByteArray(0);throw t}
        }
        override fun read():Int=if(next())buffer[position++].toInt() and 255 else -1
        override fun read(b:ByteArray,off:Int,len:Int):Int{
            require(off>=0 && len>=0 && off<=b.size && len<=b.size-off)
            if(len==0)return 0
            if(!next())return -1
            val n=minOf(len,buffer.size-position)
            buffer.copyInto(b,off,position,position+n);position+=n;return n
        }
        override fun close(){closed=true;buffer.fill(0);archiveId?.fill(0);archiveId=null}
    }
}
