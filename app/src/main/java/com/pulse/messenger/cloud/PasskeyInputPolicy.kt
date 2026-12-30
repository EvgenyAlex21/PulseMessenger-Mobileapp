package com.pulse.messenger.cloud

/** Client-side guardrails for opaque WebAuthn identifiers and user-visible credential labels. */
internal object PasskeyInputPolicy {
    private val opaqueIdPattern = Regex("^[A-Za-z0-9_-]{1,256}$")

    /** Supabase challenge and credential IDs are opaque URL-safe identifiers, never path fragments. */
    fun isValidOpaqueId(value: String): Boolean = opaqueIdPattern.matches(value)

    /** WebAuthn rpId is a bare DNS host name, not a URL, port, path or origin string. */
    fun isValidRpId(value: String): Boolean {
        if (value.isBlank() || value.length > 253 || value.any(Char::isWhitespace) ||
            value.contains(":") || value.contains("/") || value.endsWith(".")) return false
        val labels = value.split('.')
        return labels.all { label ->
            label.length in 1..63 && !label.startsWith('-') && !label.endsWith('-') &&
                label.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }
        }
    }

    /**
     * Supabase currently limits friendly names to 120 characters. Do not silently truncate: the
     * caller should show a validation error and let the user choose the exact stored name.
     */
    fun normalizeFriendlyName(value: String): String? {
        if (value.any { it.isISOControl() && !it.isWhitespace() }) return null
        val normalized = value.trim().replace(Regex("\\s+"), " ")
        return normalized.takeIf { it.isNotEmpty() && it.length <= MAX_FRIENDLY_NAME_LENGTH }
    }

    const val MAX_FRIENDLY_NAME_LENGTH = 120
}
