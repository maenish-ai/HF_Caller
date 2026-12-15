package com.hfcaller

import java.io.InputStream

/** Enforce the selected encrypted object's bounds inside its transactional parser. */
internal class DriveDownloadInput(private val source:InputStream,private val maximum:Long,
                                  private val declared:Long=-1L):InputStream(){
    init{require(maximum>=48 && (declared==-1L || declared in 48L..maximum))}
    private val limit=if(declared<0)maximum else declared
    private var count=0L
    private var failed=false
    private var closed=false
    var verifiedEnd=false;private set
    private fun ended():Int{
        require(count>=48 && (declared<0 || count==declared))
        verifiedEnd=true
        return -1
    }
    override fun read():Int{
        check(!failed && !closed)
        if(verifiedEnd)return -1
        try{
            val b=source.read()
            if(b==-1)return ended()
            require(b in 0..255 && count<limit)
            count++
            return b
        }catch(t:Throwable){failed=true;throw t}
    }
    override fun read(b:ByteArray,off:Int,len:Int):Int{
        require(off>=0 && len>=0 && off<=b.size && len<=b.size-off)
        if(len==0)return 0
        check(!failed && !closed)
        if(verifiedEnd)return -1
        try{
            if(count==limit){require(source.read()==-1);return ended()}
            val requested=minOf(len.toLong(),limit-count).toInt()
            val n=source.read(b,off,requested)
            if(n==-1)return ended()
            require(n in 1..requested)
            count+=n
            return n
        }catch(t:Throwable){failed=true;throw t}
    }
    override fun close(){if(!closed){closed=true;source.close()}}
}
