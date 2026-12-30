package com.pulse.messenger.data

import java.util.Locale

/** Shared client-side constraints mirrored by the PostgreSQL profile migration. */
object ProfileRules {
    fun normalizeUsername(value: String): String =
        value.trim().removePrefix("@").lowercase(Locale.ROOT)

    fun validateDisplayName(value: String): String? = when {
        value.trim().isEmpty() -> "Имя не может быть пустым."
        value.trim().length > 50 -> "Имя должно содержать не более 50 символов."
        else -> null
    }

    fun validateUsername(value: String): String? = when {
        value.length !in 3..24 -> "Username должен содержать от 3 до 24 символов."
        !value.matches(Regex("[a-z0-9_]+")) -> "Username может содержать только латинские буквы, цифры и _."
        else -> null
    }

    fun validateBio(value: String): String? =
        if (value.trim().length > 160) "Описание профиля — максимум 160 символов." else null
}
