package com.hfcaller

import org.junit.Assert.*
import org.junit.Test

class AccountProfilePolicyTest {
    @Test fun validatesUnicodeAndRejectsControlAndRevisionErrors() {
        for(name in listOf("مرحبا", "Alice", "😀", "😀".repeat(100))) {
            AccountProfilePolicy.validate(AccountProfile(name, true, 0))
        }
        for(name in listOf("", " leading", "a\n", "a\u202e", "\ud800", "😀".repeat(101))) {
            assertTrue(runCatching { AccountProfilePolicy.validate(AccountProfile(name, false, 1)) }.isFailure)
        }
        for(revision in listOf(-1L, 9007199254740992L)) {
            assertTrue(runCatching { AccountProfilePolicy.validate(AccountProfile("Name", true, revision)) }.isFailure)
        }
    }

    @Test fun legacyNameCanBeLoadedForRepairButNotSaved() {
        for (name in listOf("a\u202e", "\ud800", " leading")) {
            val old = AccountProfile(name, false, 1)
            AccountProfilePolicy.validateEnvelope(old)
            assertTrue(runCatching { AccountProfilePolicy.validate(old) }.isFailure)
        }
    }
}
