package com.hfcaller

import org.junit.Assert.*
import org.junit.Test

class AccountSessionInventoryPolicyTest {
    private fun id(n: Int) = n.toString(16).padStart(32, '0')
    private fun row(n: Int, current: Boolean = false) = AccountSession(id(n), current, 10, 100)
    private fun rejects(block: () -> Unit) {
        try { block(); fail("Invalid response accepted") } catch (_: IllegalArgumentException) {}
    }

    @Test fun validPagesAndRevocation() {
        val rows = (1..20).map { row(it, it == 1) }
        val page = AccountSessionPage(rows, id(20))
        assertEquals(page, AccountSessionInventoryPolicy.validate("", page))
        val last = AccountSessionPage(listOf(row(21)), null)
        assertEquals(last, AccountSessionInventoryPolicy.validate(id(20), last))
        val expiring = AccountSessionPage(listOf(rows[0].copy(accessExpiresInSeconds = 0)), null)
        assertEquals(expiring, AccountSessionInventoryPolicy.validate("", expiring))
        assertFalse(AccountSessionInventoryPolicy.canRevoke(rows[0]))
        assertTrue(AccountSessionInventoryPolicy.canRevoke(rows[1]))
        assertEquals(AccountSessionPage(emptyList(), null),
            AccountSessionInventoryPolicy.validate("", AccountSessionPage(emptyList(), null)))
    }

    @Test fun rejectsAmbiguousOrMalformedPages() {
        val good = row(1)
        val invalid = listOf(
            AccountSessionPage(listOf(good, good), null),
            AccountSessionPage(listOf(row(2), good), null),
            AccountSessionPage(listOf(good.copy(id = "bad")), null),
            AccountSessionPage(listOf(good.copy(accessExpiresInSeconds = -1)), null),
            AccountSessionPage(listOf(good.copy(accessExpiresInSeconds = 3601)), null),
            AccountSessionPage(listOf(good.copy(refreshExpiresInSeconds = 0)), null),
            AccountSessionPage(listOf(good.copy(refreshExpiresInSeconds = 2592001)), null),
            AccountSessionPage(listOf(good.copy(accessExpiresInSeconds = 101)), null),
            AccountSessionPage(listOf(row(1, true), row(2, true)), null),
            AccountSessionPage((1..21).map { row(it) }, null),
            AccountSessionPage(listOf(good), id(1)),
            AccountSessionPage(emptyList(), id(1))
        )
        invalid.forEach { rejects { AccountSessionInventoryPolicy.validate("", it) } }
        rejects { AccountSessionInventoryPolicy.validate(id(1), AccountSessionPage(listOf(good), null)) }
        rejects { AccountSessionInventoryPolicy.validate("bad", AccountSessionPage(emptyList(), null)) }
    }
}
