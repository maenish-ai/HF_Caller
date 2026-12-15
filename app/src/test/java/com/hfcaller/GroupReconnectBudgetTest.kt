package com.hfcaller

import org.junit.Assert.*
import org.junit.Test

class GroupReconnectBudgetTest {
    @Test fun stableLinkResetsOutageBudgetButShortFailuresDoNot(){
        val budget=GroupReconnectBudget(3)
        repeat(3){assertTrue(budget.canAttempt());budget.started();budget.finished(9999)}
        assertFalse(budget.canAttempt())
        assertTrue(runCatching{budget.started()}.isFailure)
        budget.finished(10000)
        assertTrue(budget.canAttempt())
        repeat(10){budget.started();budget.finished(10000);assertTrue(budget.canAttempt())}
    }
}
