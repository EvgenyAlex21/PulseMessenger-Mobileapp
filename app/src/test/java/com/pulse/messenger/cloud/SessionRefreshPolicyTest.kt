package com.pulse.messenger.cloud

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionRefreshPolicyTest {
    @Test fun oldCallerMustStopWhenAnotherAccountReplacesSession() {
        assertTrue(SessionRefreshPolicy.isSuperseded("user-a", "user-b"))
        assertFalse(SessionRefreshPolicy.isSuperseded("user-a", "user-a"))
    }

    @Test fun concurrentRefreshIsRecognizedOnlyWhenRefreshTokenChanged() {
        assertTrue(SessionRefreshPolicy.wasRotatedByAnotherComponent("refresh-old", "refresh-new"))
        assertFalse(SessionRefreshPolicy.wasRotatedByAnotherComponent("refresh-same", "refresh-same"))
    }
}
