package com.hfcaller

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.security.KeyStore
import java.util.UUID
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhoneSessionStoreTest {
    @Test
    fun sessionIsEncryptedAndCanBeCleared() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.getSharedPreferences("hfcaller_auth_v1", 0).edit().clear().commit()
        val store = PhoneSessionStore(context)
        val session = PhoneSession(
            "+962791234567",
            "access-token-for-session-test-123456",
            "refresh-token-for-session-test-123456",
            System.currentTimeMillis() + 60_000
        )
        store.save(session)
        val encoded = context.getSharedPreferences("hfcaller_auth_v1", 0)
            .getString("encrypted_session", null)
        assertFalse(encoded.isNullOrBlank())
        assertFalse(encoded!!.contains(session.accessToken))
        assertFalse(encoded.contains(session.refreshToken))
        assertEquals(session, store.load())
        store.clear()
        assertNull(store.load())
    }

    @Test fun lostKeyDoesNotCreateReplacementDuringRead() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val name="session-test-${UUID.randomUUID()}"
        val alias="hfcaller-test-${UUID.randomUUID()}"
        val prefs=context.getSharedPreferences(name,0)
        val keyStore=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        try {
            val store=PhoneSessionStore(context,name,alias)
            val session=PhoneSession("+962791234567","access-token-for-session-test-123456",
                "refresh-token-for-session-test-123456",System.currentTimeMillis()+60_000)
            store.save(session)
            assertTrue(keyStore.containsAlias(alias))
            keyStore.deleteEntry(alias)
            assertTrue(runCatching{store.save(session)}.isFailure)
            assertFalse(keyStore.containsAlias(alias))
            assertNull(PhoneSessionStore(context,name,alias).load())
            assertFalse(keyStore.containsAlias(alias))
            store.save(session)
            assertEquals(session,store.load())
            store.clear()
        } finally {
            prefs.edit().clear().commit()
            keyStore.deleteEntry(alias)
        }
    }
}
