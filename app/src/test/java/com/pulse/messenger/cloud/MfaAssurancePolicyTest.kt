package com.pulse.messenger.cloud

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MfaAssurancePolicyTest {
    @Test fun noVerifiedFactorDoesNotForceEnrollmentDuringSignIn() {
        assertFalse(MfaAssurancePolicy.requiresSecondFactor("aal1", false))
        assertFalse(MfaAssurancePolicy.requiresSecondFactor(null, false))
    }

    @Test fun verifiedFactorRequiresAal2() {
        assertTrue(MfaAssurancePolicy.requiresSecondFactor("aal1", true))
        assertTrue(MfaAssurancePolicy.requiresSecondFactor(null, true))
    }

    @Test fun aal2SessionPassesTheGate() {
        assertFalse(MfaAssurancePolicy.requiresSecondFactor("aal2", true))
        assertTrue(MfaAssurancePolicy.isAal2("aal2"))
    }

    @Test fun unknownAssuranceNeverPretendsToBeAal2() {
        assertFalse(MfaAssurancePolicy.isAal2(null))
        assertFalse(MfaAssurancePolicy.isAal2("aal1"))
        assertFalse(MfaAssurancePolicy.isAal2("unknown"))
    }
}
