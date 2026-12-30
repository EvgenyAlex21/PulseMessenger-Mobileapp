package com.pulse.messenger.cloud

/** Shared client-side input rules. Supabase remains authoritative for provider/password policy. */
internal object AuthInputPolicy {
    private val emailPattern = Regex(
        "^[A-Z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Z0-9](?:[A-Z0-9-]{0,61}[A-Z0-9])?(?:\\.[A-Z0-9](?:[A-Z0-9-]{0,61}[A-Z0-9])?)+$",
        RegexOption.IGNORE_CASE
    )
    private val e164Pattern = Regex("\\+[1-9][0-9]{7,14}")

    fun isValidEmail(value: String): Boolean {
        val normalized = value.trim()
        if (normalized.length > 254 || !emailPattern.matches(normalized)) return false
        val localPart = normalized.substringBefore('@')
        return !localPart.startsWith('.') && !localPart.endsWith('.') && ".." !in localPart
    }

    fun normalizePhone(value: String): String = value.trim()
        .replace(" ", "")
        .replace("-", "")
        .replace("(", "")
        .replace(")", "")

    fun isValidPhone(value: String): Boolean = e164Pattern.matches(normalizePhone(value))

    fun isValidOtp(value: String): Boolean = value.trim().matches(Regex("[0-9]{6,8}"))

    fun isValidPassword(value: String): Boolean = value.length >= MIN_PASSWORD_LENGTH

    fun passwordsMatch(password: String, confirmation: String): Boolean = password == confirmation

    fun isValidDisplayName(value: String): Boolean = value.trim().length in 2..80

    const val MIN_PASSWORD_LENGTH = 8
}
