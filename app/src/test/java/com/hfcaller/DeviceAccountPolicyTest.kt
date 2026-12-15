package com.hfcaller
import org.junit.Assert.*
import org.junit.Test
class DeviceAccountPolicyTest {
    @Test fun acceptsOnlyCanonicalBoundedDeviceState(){
        DeviceAccountPolicy.validate(AccountDevice("a".repeat(64),true,3600))
        DeviceAccountPolicy.validate(AccountDevice("b".repeat(64),false,0))
        for(device in listOf(AccountDevice("bad",false,0),AccountDevice("a".repeat(64),true,0),
            AccountDevice("a".repeat(64),false,1),AccountDevice("a".repeat(64),true,3601))) {
            assertTrue(runCatching{DeviceAccountPolicy.validate(device)}.isFailure)
        }
    }
}
