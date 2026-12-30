package com.pulse.messenger.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthInputPolicyTest {
    @Test fun acceptsCommonValidEmailsAndTrimsWhitespace() {
        assertTrue(AuthInputPolicy.isValidEmail("user@example.com"))
        assertTrue(AuthInputPolicy.isValidEmail("  first.last+tag@sub.example.co.uk  "))
    }

    @Test fun rejectsMalformedEmails() {
        listOf("", "user", "user@", "@example.com", "user@example", "user..name@example.com", "a b@example.com")
            .forEach { assertFalse("Should reject $it", AuthInputPolicy.isValidEmail(it)) }
    }

    @Test fun normalizesInternationalPhoneNumbersAndValidatesE164() {
        assertEquals("+31612345678", AuthInputPolicy.normalizePhone(" +31 (6) 1234-5678 "))
        assertTrue(AuthInputPolicy.isValidPhone("+31612345678"))
        assertFalse(AuthInputPolicy.isValidPhone("0612345678"))
        assertFalse(AuthInputPolicy.isValidPhone("+0123456789"))
        assertFalse(AuthInputPolicy.isValidPhone("+3161234"))
    }

    @Test fun validatesOtpAndPasswordBoundaries() {
        assertTrue(AuthInputPolicy.isValidOtp("123456"))
        assertTrue(AuthInputPolicy.isValidOtp("12345678"))
        assertFalse(AuthInputPolicy.isValidOtp("12345"))
        assertFalse(AuthInputPolicy.isValidOtp("123456789"))
        assertFalse(AuthInputPolicy.isValidOtp("12a456"))
        assertFalse(AuthInputPolicy.isValidPassword("1234567"))
        assertTrue(AuthInputPolicy.isValidPassword("12345678"))
        assertTrue(AuthInputPolicy.passwordsMatch("secret123", "secret123"))
        assertFalse(AuthInputPolicy.passwordsMatch("secret123", "secret124"))
    }

    @Test fun validatesDisplayNameBoundaries() {
        assertFalse(AuthInputPolicy.isValidDisplayName("A"))
        assertTrue(AuthInputPolicy.isValidDisplayName("AB"))
        assertTrue(AuthInputPolicy.isValidDisplayName("  Pulse User  "))
        assertFalse(AuthInputPolicy.isValidDisplayName("x".repeat(81)))
    }
}
