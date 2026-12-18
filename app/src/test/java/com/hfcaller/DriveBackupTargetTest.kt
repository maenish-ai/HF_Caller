package com.hfcaller
import org.junit.Assert.*
import org.junit.Test
class DriveBackupTargetTest {
    @Test fun rejectsMalformedBearerCredentialsBeforeNetworkUse(){
        for(token in listOf("", " ", "token with spaces", "token\r\nInjected: yes", "token\u0000"))
            assertTrue("Accepted malformed bearer token", runCatching { DriveBackup(token) }.isFailure)
        assertTrue(runCatching { DriveBackup("ya29.valid-token_123+/=") }.isSuccess)
    }

    @Test fun fixedNamesAndLimits(){
        assertEquals(5,DriveBackupTarget.values().map{it.fileName}.distinct().size)
        for(t in DriveBackupTarget.values()){
            t.checkLength(48);t.checkLength(t.maximum)
            assertTrue(runCatching{t.checkLength(t.maximum+1)}.isFailure)
        }
        assertEquals(DriveBackupTarget.CHAT,DriveBackupTarget.chat(3))
    }
    @Test fun onlyExpectedHttpsUploadEndpoint(){
        val good="https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&upload_id=abc_123-xy"
        assertEquals(good.substringAfter("https://www.googleapis.com"),DriveLocationPolicy.uploadPath(good))
        for(bad in listOf(
            good.replace("https:","http:"),
            good.replace("www.googleapis.com","evil.example"),
            good.replace("www.googleapis.com","name@www.googleapis.com"),
            good+"#x",
            good.replace("/upload/","/other/"),
            good.substringBefore("&upload_id="),
            good+"&upload_id=second",
            good.replace("uploadType=resumable","uploadType=media"),
            good.replace("upload_id=abc_123-xy","upload_id=bad%2Fid"),
            good.replace("upload_id=abc_123-xy","upload_id="),
            good.replace("www.googleapis.com","www.googleapis.com:444"),
            good.replace("uploadType=resumable","%75ploadType=resumable"),
            good.replace("uploadType=resumable","uploadType=resumable%26upload_id=attacker"),
            good.replace("&upload_id=abc_123-xy","&upload_id=abc_123-xy&"),
            good.replace("upload_id=abc_123-xy","upload_id=abc%2F123"),
            good.replace("upload_id=abc_123-xy","upload_id=abc%5F123"),
            good.replace("upload_id=abc_123-xy","upload_id=abc_123-xy=extra"),
            good.replace("/upload/drive/v3/files","/upload/drive/v3/files/../files")
        )){
            assertTrue("Accepted unsafe resumable URL: $bad",
                runCatching{DriveLocationPolicy.uploadPath(bad)}.isFailure)
        }
    }
}
