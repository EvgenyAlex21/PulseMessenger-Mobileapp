package com.pulse.messenger.cloud

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/** Restricts Auth callbacks to the two app links registered by AndroidManifest.xml. */
internal object AuthRedirectPolicy {
    private val allowedCallbacks = setOf(
        Triple("pulse", "auth", "/callback"),
        Triple("com.pulse.messenger", "auth", "/callback")
    )

    fun isAllowed(value: String?): Boolean = runCatching {
        if (value.isNullOrBlank() || value.length > 512) return false
        val uri = URI(value.trim())
        uri.isAbsolute && uri.scheme != null && uri.host != null &&
            uri.userInfo == null && uri.port == -1 &&
            uri.query == null && uri.fragment == null &&
            uri.rawPath == "/callback" &&
            Triple(uri.scheme.lowercase(), uri.host.lowercase(), uri.rawPath) in allowedCallbacks
    }.getOrDefault(false)

    /** Callback accepts only known Supabase Auth fields; query and fragment cannot be mixed. */
    fun isAllowedCallback(value: String?): Boolean = runCatching {
        if (value.isNullOrBlank() || value.length > 4096) return false
        val uri = URI(value.trim())
        val validOrigin = uri.isAbsolute && !uri.isOpaque &&
            uri.scheme?.lowercase() in setOf("pulse", "com.pulse.messenger") &&
            uri.rawAuthority == "auth" && uri.host?.lowercase() == "auth" &&
            uri.userInfo == null && uri.port == -1 && uri.rawPath == "/callback"
        if (!validOrigin || (uri.rawQuery != null && uri.rawFragment != null)) return false
        val rawParameters = uri.rawQuery ?: uri.rawFragment ?: return true
        if (rawParameters.isBlank() || rawParameters.length > 3500) return false
        val allowedKeys = setOf(
            "type", "error", "error_description", "code", "token_hash",
            "access_token", "refresh_token", "expires_in", "expires_at", "token_type",
            "provider_token", "provider_refresh_token", "state"
        )
        val keys = rawParameters.split('&').map { part ->
            if (part.isBlank()) return false
            val rawKey = part.substringBefore('=')
            if (rawKey.isBlank()) return false
            URLDecoder.decode(rawKey, StandardCharsets.UTF_8.name())
        }
        keys.size <= 16 && keys.distinct().size == keys.size && keys.all { it in allowedKeys }
    }.getOrDefault(false)
}
