package com.pulse.messenger.cloud

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AuthSecureStorageTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val sessionStore = SecureSessionStore(context)
    private val pkceStore = OAuthPkceStore(context)

    @After fun cleanUp() {
        sessionStore.clear(deleteKey = true)
        pkceStore.clear()
    }

    @Test fun secureSessionStoreRoundTripsAndDoesNotPersistRawTokens() {
        val testUserId = "10000000-0000-4000-8000-000000000001"
        val session = SupabaseSession(
            accessToken = testJwt(testUserId, 1_900_000_000L),
            refreshToken = "test-refresh-token-never-store-in-plain-text",
            userId = testUserId,
            email = "test@example.com",
            expiresAtEpochSeconds = 1_900_000_000L,
            sessionId = "20000000-0000-4000-8000-000000000002",
            phone = "+31612345678"
        )

        assertTrue(sessionStore.write(session))
        val restored = sessionStore.read()
        assertNotNull(restored)
        assertEquals(session, restored)

        val storedPayload = context.getSharedPreferences("pulse_secure_session", Context.MODE_PRIVATE)
            .getString("payload", "").orEmpty()
        assertFalse(storedPayload.contains(session.accessToken))
        assertFalse(storedPayload.contains(session.refreshToken))
        assertTrue(storedPayload.startsWith("v2:"))
    }

    @Test fun secureSessionStoreRejectsTokenForDifferentUser() {
        val user = "10000000-0000-4000-8000-000000000001"
        val other = "10000000-0000-4000-8000-000000000002"
        assertFalse(sessionStore.write(SupabaseSession(testJwt(other, 1_900_000_000L), "refresh", user, "", 1_900_000_000L)))
    }

    @Test fun secureSessionStoreClearRemovesPersistedSession() {
        val user = "10000000-0000-4000-8000-000000000001"
        assertTrue(sessionStore.write(SupabaseSession(testJwt(user, 1_900_000_000L), "refresh", user, "", 1_900_000_000L)))
        sessionStore.clear(deleteKey = true)
        assertNull(sessionStore.read())
    }

    @Test fun pkceVerifierIsEncryptedOneTimeAndExpires() {
        val state = OAuthPkceState(
            verifier = "a".repeat(64),
            createdAtEpochMillis = System.currentTimeMillis(),
            provider = "google"
        )
        assertTrue(pkceStore.write(state))
        val packed = context.getSharedPreferences("pulse_oauth_pkce", Context.MODE_PRIVATE)
            .getString("pending", "").orEmpty()
        assertFalse(packed.contains(state.verifier))
        assertEquals(state, pkceStore.consume(state.createdAtEpochMillis + 1_000L))
        assertNull(pkceStore.consume(state.createdAtEpochMillis + 1_000L))

        val expired = state.copy(createdAtEpochMillis = System.currentTimeMillis() - 6 * 60 * 1000L)
        assertTrue(pkceStore.write(expired))
        assertNull(pkceStore.consume())
    }

    @Test fun pkceStoreRejectsUnsupportedProviderAndInvalidVerifier() {
        assertFalse(pkceStore.write(OAuthPkceState("short", System.currentTimeMillis(), "google")))
        assertFalse(pkceStore.write(OAuthPkceState("a".repeat(64), System.currentTimeMillis(), "facebook")))
        assertNull(pkceStore.consume())
    }

    private fun testJwt(userId: String, exp: Long): String {
        val encoder = java.util.Base64.getUrlEncoder().withoutPadding()
        val header = encoder.encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".toByteArray())
        val payload = encoder.encodeToString("{\"sub\":\"$userId\",\"exp\":$exp}".toByteArray())
        return "$header.$payload.test-signature"
    }

}
