package com.pulse.messenger.cloud

import java.net.URI

/**
 * Client-side configuration guard. This only prevents obviously unsafe/malformed values;
 * it does not prove that providers, redirect URLs, SMTP/SMS or WebAuthn are configured.
 */
internal object SupabaseConfigPolicy {
    private val publishableKeyPattern = Regex("^sb_publishable_[A-Za-z0-9_-]{8,512}$")

    fun isValidProjectUrl(value: String): Boolean = runCatching {
        val uri = URI(value.trim())
        uri.scheme.equals("https", ignoreCase = true) &&
            !uri.host.isNullOrBlank() &&
            (uri.port == -1 || uri.port == 443) &&
            uri.userInfo == null &&
            uri.query == null &&
            uri.fragment == null &&
            (uri.path.isNullOrEmpty() || uri.path == "/")
    }.getOrDefault(false)

    /**
     * Supabase's new publishable key format is preferred. Legacy JWT keys are accepted only
     * when the decoded role is exactly `anon`; service_role/secret keys are rejected.
     */
    fun isValidPublishableKey(value: String, legacyJwtRole: String? = null): Boolean {
        val key = value.trim()
        if (publishableKeyPattern.matches(key)) return true
        return key.length in 100..4096 && key.count { it == '.' } == 2 && legacyJwtRole == "anon"
    }
}
