package com.hfcaller

import org.junit.Assert.*
import org.junit.Test

class BackupReplayPolicyTest {
    @Test fun importsNeverCreateV5OutboundWork(){
        for(mask in 0..31){
            val archived=mask and 1 != 0;val same=mask and 2 != 0;val linked=mask and 4 != 0
            val outgoing=mask and 8 != 0;val delivered=mask and 16 != 0
            val historical=BackupReplayPolicy.historical(5,archived,same,linked,outgoing,delivered)
            assertEquals(archived || !same || !linked || (outgoing && !delivered),historical)
            for(pending in listOf(false,true))
                assertFalse(BackupReplayPolicy.restorePendingMutation(5,same,outgoing,pending,historical,linked))
        }
    }
    @Test fun olderFormatsPreserveTheirPolicy(){
        for(version in 3..4)for(mask in 0..31){
            val archived=mask and 1 != 0;val same=mask and 2 != 0;val linked=mask and 4 != 0
            val outgoing=mask and 8 != 0;val delivered=mask and 16 != 0
            val historical=BackupReplayPolicy.historical(version,archived,same,linked,outgoing,delivered)
            assertEquals(archived || !same || (version==4 && !linked),historical)
            for(pending in listOf(false,true))
                assertEquals(same && outgoing && pending && !historical && (version==3 || linked),
                    BackupReplayPolicy.restorePendingMutation(version,same,outgoing,pending,historical,linked))
        }
    }
}
