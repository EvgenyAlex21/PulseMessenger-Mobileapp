package com.pulse.messenger.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PasskeyInputPolicyTest {
    @Test
    fun opaqueIdsAcceptUrlSafeCharactersAndRejectPathOrControlCharacters() {
        assertTrue(PasskeyInputPolicy.isValidOpaqueId("4e2f1e12-abcdef_123"))
        assertTrue(PasskeyInputPolicy.isValidOpaqueId("challenge_id"))
        assertFalse(PasskeyInputPolicy.isValidOpaqueId(""))
        assertFalse(PasskeyInputPolicy.isValidOpaqueId("../other"))
        assertFalse(PasskeyInputPolicy.isValidOpaqueId("id with spaces"))
        assertFalse(PasskeyInputPolicy.isValidOpaqueId("id?query"))
        assertFalse(PasskeyInputPolicy.isValidOpaqueId("x".repeat(257)))
    }

    @Test
    fun rpIdMustBeBareValidDnsHostName() {
        assertTrue(PasskeyInputPolicy.isValidRpId("auth.pulse.example.com"))
        assertTrue(PasskeyInputPolicy.isValidRpId("localhost"))
        assertFalse(PasskeyInputPolicy.isValidRpId("https://auth.example.com"))
        assertFalse(PasskeyInputPolicy.isValidRpId("auth.example.com:443"))
        assertFalse(PasskeyInputPolicy.isValidRpId("auth.example.com/path"))
        assertFalse(PasskeyInputPolicy.isValidRpId("-invalid.example.com"))
        assertFalse(PasskeyInputPolicy.isValidRpId("auth..example.com"))
    }

    @Test
    fun friendlyNameIsTrimmedAndWhitespaceIsCollapsed() {
        assertEquals("Мой телефон", PasskeyInputPolicy.normalizeFriendlyName("  Мой   телефон  "))
        assertEquals("Pixel 10 Pro", PasskeyInputPolicy.normalizeFriendlyName("Pixel\t10\nPro"))
    }

    @Test
    fun friendlyNameRejectsBlankControlCharactersAndMoreThan120Characters() {
        assertNull(PasskeyInputPolicy.normalizeFriendlyName("   "))
        assertNull(PasskeyInputPolicy.normalizeFriendlyName("Pixel\u0000Pro"))
        assertNull(PasskeyInputPolicy.normalizeFriendlyName("x".repeat(121)))
        assertEquals("x".repeat(120), PasskeyInputPolicy.normalizeFriendlyName("x".repeat(120)))
    }
}
