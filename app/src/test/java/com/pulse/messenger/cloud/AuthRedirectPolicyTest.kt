package com.pulse.messenger.cloud

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthRedirectPolicyTest {
    @Test fun onlyManifestRegisteredCallbackSchemesAreAccepted() {
        assertTrue(AuthRedirectPolicy.isAllowed("pulse://auth/callback"))
        assertTrue(AuthRedirectPolicy.isAllowed("com.pulse.messenger://auth/callback"))
        assertFalse(AuthRedirectPolicy.isAllowed("https://attacker.example/callback"))
        assertFalse(AuthRedirectPolicy.isAllowed("pulse://auth/other"))
        assertFalse(AuthRedirectPolicy.isAllowed("pulse://evil/callback"))
        assertFalse(AuthRedirectPolicy.isAllowed("pulse://user@auth/callback"))
        assertFalse(AuthRedirectPolicy.isAllowed("pulse://auth/callback?next=https://attacker.example"))
        assertFalse(AuthRedirectPolicy.isAllowed("pulse://auth/callback#fragment"))
        assertFalse(AuthRedirectPolicy.isAllowed(null))
    }
    @Test fun callbackAllowsAuthParametersButRejectsAuthorityAndPathConfusion() {
        assertTrue(AuthRedirectPolicy.isAllowedCallback("pulse://auth/callback?code=abc"))
        assertTrue(AuthRedirectPolicy.isAllowedCallback("com.pulse.messenger://auth/callback#access_token=abc"))
        assertFalse(AuthRedirectPolicy.isAllowedCallback("pulse://user@auth/callback?code=abc"))
        assertFalse(AuthRedirectPolicy.isAllowedCallback("pulse://auth:8443/callback?code=abc"))
        assertFalse(AuthRedirectPolicy.isAllowedCallback("pulse://evil/callback?code=abc"))
        assertFalse(AuthRedirectPolicy.isAllowedCallback("pulse://auth/other?code=abc"))
        assertFalse(AuthRedirectPolicy.isAllowedCallback("pulse://auth/callback?redirect_to=https%3A%2F%2Fattacker.example"))
        assertFalse(AuthRedirectPolicy.isAllowedCallback("pulse://auth/callback?code=first&code=second"))
        assertFalse(AuthRedirectPolicy.isAllowedCallback("pulse://auth/callback?code=abc#access_token=def"))
        assertTrue(AuthRedirectPolicy.isAllowedCallback("pulse://auth/callback?code=abc&state=opaque"))
    }

}
