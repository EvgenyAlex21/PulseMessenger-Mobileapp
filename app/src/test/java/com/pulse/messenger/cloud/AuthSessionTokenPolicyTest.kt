package com.pulse.messenger.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthSessionTokenPolicyTest {
    @Test fun encryptedLocalSessionIdentityMustMatchTokenSubject() {
        assertTrue(AuthSessionTokenPolicy.identityMatches("user-1", "user-1"))
        assertFalse(AuthSessionTokenPolicy.identityMatches("user-1", "user-2"))
        assertFalse(AuthSessionTokenPolicy.identityMatches("user-1", null))
        assertFalse(AuthSessionTokenPolicy.identityMatches("", "user-1"))
    }

    @Test fun tokenSubjectMustMatchAuthenticatedUserId() {
        assertTrue(AuthSessionTokenPolicy.isConsistent("user-1", "user-1", 2_000L, 2_000L, 1_000L))
        assertFalse(AuthSessionTokenPolicy.isConsistent("user-1", "user-2", 2_000L, 2_000L, 1_000L))
        assertFalse(AuthSessionTokenPolicy.isConsistent("user-1", null, 2_000L, 2_000L, 1_000L))
    }

    @Test fun expiredOrMissingExpiryIsRejected() {
        assertFalse(AuthSessionTokenPolicy.isConsistent("user-1", "user-1", 900L, 900L, 1_000L))
        assertFalse(AuthSessionTokenPolicy.isConsistent("user-1", "user-1", 0L, 2_000L, 1_000L))
        assertFalse(AuthSessionTokenPolicy.isConsistent("user-1", "user-1", 2_000L, 0L, 1_000L))
    }

    @Test fun responseCannotExtendJwtExpiry() {
        assertFalse(AuthSessionTokenPolicy.isConsistent("user-1", "user-1", 2_000L, 2_200L, 1_000L))
        assertEquals(1_900L, AuthSessionTokenPolicy.effectiveExpiry(2_000L, 1_900L))
    }
}
