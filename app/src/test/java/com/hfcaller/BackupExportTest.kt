package com.hfcaller

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class BackupExportTest {
    @Test fun publishesOnlyCompleteBoundedStageAndCleansUp() {
        val dir=Files.createTempDirectory("hfc-export-test").toFile()
        try {
            val bytes=ByteArray(8192){it.toByte()}
            assertTrue(BackupExport.staged(dir,bytes.size.toLong(),{it.write(bytes)}){length,input->
                length==bytes.size.toLong() && input.readBytes().contentEquals(bytes)
            })
            var published=false
            assertTrue(runCatching{
                BackupExport.staged(dir,1,{it.write(byteArrayOf(1,2))}){_,_->published=true}
            }.isFailure)
            assertTrue(runCatching{
                BackupExport.staged(dir,10,{it.write(1);error("serialization")}){_,_->published=true}
            }.isFailure)
            assertFalse(published)
            assertTrue(runCatching{
                BackupExport.staged(dir,10,{it.write(1)}){_,_->error("provider")}
            }.isFailure)
            assertTrue(dir.list()!!.isEmpty())
        }finally{dir.deleteRecursively()}
    }
}
