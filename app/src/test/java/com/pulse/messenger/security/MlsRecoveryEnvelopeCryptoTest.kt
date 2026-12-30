package com.pulse.messenger.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MlsRecoveryEnvelopeCryptoTest {
    private val userId = "1f4b7f4e-2e12-4aa3-9444-91dce7a4b0d7"
    private val recoveryCode = "7H4K9M2Q8V5R1T6X3P9D4N8C2W7J5L1A".toCharArray()

    @Test
    fun roundTripAuthenticatesEnvelopeAndPayload() {
        val payload = ByteArray(4096) { (it % 239).toByte() }
        val sealed = MlsRecoveryEnvelopeCrypto.seal(userId, 7L, recoveryCode, payload)
        val opened = MlsRecoveryEnvelopeCrypto.open(userId, 7L, recoveryCode, sealed)
        assertArrayEquals(payload, opened)
    }

    @Test
    fun wrongAccountOrGenerationFailsAuthentication() {
        val sealed = MlsRecoveryEnvelopeCrypto.seal(userId, 2L, recoveryCode, byteArrayOf(1, 2, 3))
        assertThrows(Exception::class.java) {
            MlsRecoveryEnvelopeCrypto.open("8f4b7f4e-2e12-4aa3-9444-91dce7a4b0d7", 2L, recoveryCode, sealed)
        }
        assertThrows(Exception::class.java) {
            MlsRecoveryEnvelopeCrypto.open(userId, 3L, recoveryCode, sealed)
        }
    }

    @Test
    fun modifiedCiphertextFailsBeforeRestore() {
        val sealed = MlsRecoveryEnvelopeCrypto.seal(userId, 1L, recoveryCode, "mls-bundle".toByteArray())
        val changed = sealed.copy(ciphertextBase64Url = sealed.ciphertextBase64Url.dropLast(1) + "A")
        assertThrows(Exception::class.java) {
            MlsRecoveryEnvelopeCrypto.open(userId, 1L, recoveryCode, changed)
        }
    }
}
