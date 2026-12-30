package com.pulse.messenger.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProfileRulesTest {
    @Test fun usernameIsNormalized() {
        assertEquals("roman_01", ProfileRules.normalizeUsername(" @Roman_01 "))
    }

    @Test fun usernameRejectsNonLatinCharacters() {
        assertEquals(
            "Username может содержать только латинские буквы, цифры и _.",
            ProfileRules.validateUsername("рома_01")
        )
        assertNull(ProfileRules.validateUsername("roman_01"))
    }

    @Test fun displayNameAndBioLimitsAreEnforced() {
        assertEquals("Имя не может быть пустым.", ProfileRules.validateDisplayName("  "))
        assertNull(ProfileRules.validateDisplayName("Роман"))
        assertEquals("Описание профиля — максимум 160 символов.", ProfileRules.validateBio("x".repeat(161)))
        assertNull(ProfileRules.validateBio("x".repeat(160)))
    }
}
