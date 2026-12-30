package com.pulse.messenger.cloud

/** Pure policy shared by the client MFA gate and unit tests. */
object MfaAssurancePolicy {
    fun requiresSecondFactor(currentLevel: String?, hasVerifiedFactor: Boolean): Boolean {
        if (!hasVerifiedFactor) return false
        return currentLevel != "aal2"
    }

    fun isAal2(accessTokenAal: String?): Boolean = accessTokenAal == "aal2"
}
