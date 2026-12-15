package com.hfcaller

import org.junit.Assert.*
import org.junit.Test

class CameraConsentPolicyTest {
    @Test fun allSessionAndPermissionCombinations() {
        for(requested in listOf(null,"","A","B"))for(current in listOf(null,"","A","B"))for(mask in 0..15){
            val actual=CameraConsentPolicy.canEnable(requested,current,
                (mask and 1) != 0,(mask and 2) != 0,(mask and 4) != 0,(mask and 8) != 0)
            assertEquals(requested in listOf("A","B") && requested==current && mask==15,actual)
        }
    }
}
