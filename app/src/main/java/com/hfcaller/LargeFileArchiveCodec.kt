package com.hfcaller

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** One completed received file per archive. Each bounded section uses the existing HFB5
 * authenticated envelope. The authenticated manifest binds all ordered file chunks. */
internal object LargeFileArchiveCodec {
    private const val MAGIC=0x48464c41 // HFLA
    private const val HEADER=0x48464c48
    private const val PART=0x48464c50
    private const val OVERHEAD=48 // HFB5 magic, salt, nonce, GCM tag
    private const val PER_SECTION=128 // 8 MiB of 64 KiB chunks
    private const val MAX_HEADER=LargeFileCodec.MAX_MANIFEST+256+OVERHEAD
    const val MAX_ARCHIVE=LargeFileCodec.MAX_FILE+128*1024L

    private fun writeSection(out:DataOutputStream,password:CharArray,length:Int,write:(DataOutputStream)->Unit){
        require(length in 1..8*1024*1024+64)
        out.writeInt(length+OVERHEAD)
        BackupCodec.writeStaged(out,password,5,write)
    }
    private fun readSection(input:DataInputStream,password:CharArray,length:Int,read:(DataInputStream)->Unit){
        val actual=input.readInt()
        require(actual==length+OVERHEAD)
        readBoundedSection(input,password,actual,read)
    }
    private fun readBoundedSection(input:DataInputStream,password:CharArray,length:Int,read:(DataInputStream)->Unit){
        require(length in OVERHEAD+1..8*1024*1024+64+OVERHEAD)
        var remaining=length
        val bounded=object:InputStream(){
            override fun read():Int {
                if(remaining==0)return -1
                val b=input.read();require(b>=0);remaining--;return b
            }
            override fun read(bytes:ByteArray,offset:Int,count:Int):Int {
                if(count==0)return 0
                if(remaining==0)return -1
                val n=input.read(bytes,offset,minOf(count,remaining));require(n>0);remaining-=n;return n
            }
        }
        BackupCodec.readVersioned(bounded,password){version,data->
            require(version==5);read(data);require(data.read()==-1)
        }
        require(remaining==0)
    }
    private fun digest(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes)
    private fun readPin(input:DataInputStream):String{
        val length=input.readUnsignedShort()
        require(length==64)
        val bytes=ByteArray(length).apply(input::readFully)
        return try{
            require(bytes.all{val c=it.toInt() and 0xff;c in '0'.code..'9'.code || c in 'a'.code..'f'.code})
            String(bytes,Charsets.US_ASCII)
        }finally{bytes.fill(0)}
    }
    private fun hex(bytes:ByteArray)=bytes.joinToString(""){"%02x".format(it.toInt() and 255)}
    private fun verify(m:LargeFileManifest,index:Int,bytes:ByteArray){
        require(bytes.size==LargeFileCodec.chunkLength(m.size,index))
        val actual=digest(bytes)
        try{require(hex(actual)==m.chunkHashes[index])}finally{actual.fill(0)}
    }
    fun write(output:OutputStream,password:CharArray,m:LargeFileManifest,chunk:(Int)->ByteArray){
        val manifest=LargeFileCodec.encodeManifest(m)
        try{
            val binding=digest(manifest)
            try{
                val out=DataOutputStream(output)
                out.writeInt(MAGIC)
                // The endpoint pins are archive metadata, never evidence of a live authenticated peer.
                writeSection(out,password,4+66+66+4+manifest.size){data->
                    data.writeInt(HEADER);data.writeUTF(m.senderPin);data.writeUTF(m.recipientPin)
                    data.writeInt(manifest.size);data.write(manifest)
                }
                val whole=MessageDigest.getInstance("SHA-256")
                for(first in m.chunkHashes.indices step PER_SECTION){
                    val end=minOf(first+PER_SECTION,m.chunkHashes.size)
                    val length=40+(first until end).sumOf{LargeFileCodec.chunkLength(m.size,it)}
                    writeSection(out,password,length){data->
                        data.writeInt(PART);data.write(binding);data.writeInt(first)
                        for(i in first until end){
                            val bytes=chunk(i)
                            try{verify(m,i,bytes);whole.update(bytes);data.write(bytes)}finally{bytes.fill(0)}
                        }
                    }
                }
                val actual=whole.digest()
                try{require(hex(actual)==m.wholeHash)}finally{actual.fill(0)}
                out.flush()
            }finally{binding.fill(0)}
        }finally{manifest.fill(0)}
    }
    /** Call within one rollback-capable transaction; callbacks may run before the final section.
     * Only commit/expose imported bytes after this method returns successfully. */
    fun read(input:InputStream,password:CharArray,begin:(LargeFileManifest)->Unit,
             consume:(LargeFileManifest,Int,ByteArray)->Unit){
        val data=DataInputStream(input)
        require(data.readInt()==MAGIC)
        val headerLength=data.readInt();require(headerLength in OVERHEAD+1..MAX_HEADER)
        var decoded:LargeFileManifest?=null
        readBoundedSection(data,password,headerLength){section->
            require(section.readInt()==HEADER)
            val sender=readPin(section);val recipient=readPin(section)
            val n=section.readInt();require(n in 1..LargeFileCodec.MAX_MANIFEST)
            require(headerLength==4+66+66+4+n+OVERHEAD)
            val encoded=ByteArray(n).apply(section::readFully)
            try{decoded=LargeFileCodec.decodeManifest(encoded,sender,recipient)}finally{encoded.fill(0)}
        }
        val m=requireNotNull(decoded)
        val binding=LargeFileCodec.manifestDigest(m)
        try{
            begin(m)
            val whole=MessageDigest.getInstance("SHA-256")
            for(first in m.chunkHashes.indices step PER_SECTION){
                val end=minOf(first+PER_SECTION,m.chunkHashes.size)
                val length=40+(first until end).sumOf{LargeFileCodec.chunkLength(m.size,it)}
                readSection(data,password,length){section->
                    require(section.readInt()==PART)
                    val receivedBinding=ByteArray(32).apply(section::readFully)
                    try{require(MessageDigest.isEqual(binding,receivedBinding))}
                    finally{receivedBinding.fill(0)}
                    require(section.readInt()==first)
                    for(i in first until end){
                        val bytes=ByteArray(LargeFileCodec.chunkLength(m.size,i)).apply(section::readFully)
                        try{verify(m,i,bytes);whole.update(bytes);consume(m,i,bytes)}finally{bytes.fill(0)}
                    }
                }
            }
            require(data.read()==-1)
            val actual=whole.digest()
            try{require(hex(actual)==m.wholeHash)}finally{actual.fill(0)}
        }finally{binding.fill(0)}
    }
}
