package com.hfcaller

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class DriveDownloadInputTest {
    @Test fun exactAndUnknownLengthValidateEof(){
        for(max in listOf(48L,100L,8192L))for(declared in listOf(-1L,48L,max).distinct())
            for(size in listOf(0,47,48,max.toInt(),max.toInt()+1).distinct()){
                val input=DriveDownloadInput(ByteArrayInputStream(ByteArray(size)),max,declared)
                val allowed=size.toLong() in 48L..max && (declared==-1L || declared==size.toLong())
                assertEquals(allowed,runCatching{input.readBytes()}.isSuccess)
                assertEquals(allowed,input.verifiedEnd)
            }
    }
    @Test fun stalledReadFailsClosed(){
        val input=DriveDownloadInput(object:InputStream(){
            override fun read()=0
            override fun read(b:ByteArray,off:Int,len:Int)=0
        },100)
        assertTrue(runCatching{input.read(ByteArray(4))}.isFailure)
        assertFalse(input.verifiedEnd)
        assertTrue(runCatching{input.read()}.isFailure)
    }
}
