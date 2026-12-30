package com.pulse.messenger.cloud

/** Structural checks for a session returned by Supabase Auth over the authenticated HTTPS flow. */
internal object AuthSessionTokenPolicy {
    private const val CLOCK_SKEW_SECONDS = 60L

    /** Local encrypted-session integrity check; the JWT signature is still verified by Supabase. */
    fun identityMatches(userId: String, tokenSubject: String?): Boolean =
        userId.isNotBlank() && !tokenSubject.isNullOrBlank() && tokenSubject == userId

    fun isConsistent(
        userId: String,
        tokenSubject: String?,
        tokenExpiresAt: Long,
        responseExpiresAt: Long,
        nowEpochSeconds: Long
    ): Boolean {
        if (!identityMatches(userId, tokenSubject)) return false
        if (tokenExpiresAt <= 0L || responseExpiresAt <= 0L) return false
        if (tokenExpiresAt < nowEpochSeconds - CLOCK_SKEW_SECONDS) return false
        if (responseExpiresAt < nowEpochSeconds - CLOCK_SKEW_SECONDS) return false
        // The server response may not extend the validity beyond the signed JWT's exp claim.
        return responseExpiresAt <= tokenExpiresAt + CLOCK_SKEW_SECONDS
    }

    fun effectiveExpiry(tokenExpiresAt: Long, responseExpiresAt: Long): Long =
        minOf(tokenExpiresAt, responseExpiresAt)
}
