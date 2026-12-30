package com.pulse.messenger.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec

class EcdsaSignatureCodecTest {
    @Test
    fun convertsMinimalDerIntegersToFixedWidthJoseSignature() {
        val der = byteArrayOf(
            0x30, 0x06,
            0x02, 0x01, 0x01,
            0x02, 0x01, 0x02
        )
        val raw = EcdsaSignatureCodec.derToJose(der, 32)
        assertEquals(64, raw.size)
        assertEquals(1, raw[31].toInt())
        assertEquals(2, raw[63].toInt())
        assertArrayEquals(ByteArray(31), raw.copyOfRange(0, 31))
        assertArrayEquals(ByteArray(31), raw.copyOfRange(32, 63))
    }

    @Test
    fun stripsDerSignPaddingAndPreservesHighBitValues() {
        val r = byteArrayOf(0x00, 0x80.toByte())
        val s = byteArrayOf(0x7f)
        val der = byteArrayOf(
            0x30, 0x07,
            0x02, 0x02, r[0], r[1],
            0x02, 0x01, s[0]
        )
        val raw = EcdsaSignatureCodec.derToJose(der, 2)
        assertArrayEquals(byteArrayOf(0x00, 0x80.toByte(), 0x00, 0x7f), raw)
    }

    @Test
    fun rejectsMalformedOrOversizedDerValues() {
        assertThrows(IllegalArgumentException::class.java) {
            EcdsaSignatureCodec.derToJose(byteArrayOf(0x31, 0x00), 32)
        }
        assertThrows(IllegalArgumentException::class.java) {
            EcdsaSignatureCodec.derToJose(byteArrayOf(0x30, 0x04, 0x02, 0x02, 0x01, 0x01), 32)
        }
    }

    @Test
    fun convertsRealP256JcaSignatureToWebCryptoRawFormWithoutChangingVerification() {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"))
        val pair = generator.generateKeyPair()
        val payload = "PULSE-DEVICE-ENROLLMENT-v1\naccount\ninstallation\nchallenge\nnonce".toByteArray()

        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(pair.private)
        signer.update(payload)
        val jcaDer = signer.sign()
        val joseRaw = EcdsaSignatureCodec.derToJose(jcaDer, 32)

        assertEquals(64, joseRaw.size)
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(pair.public)
        verifier.update(payload)
        assertTrue(verifier.verify(joseRawToDer(joseRaw)))

        val altered = payload.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 0x01).toByte() }
        val alteredVerifier = Signature.getInstance("SHA256withECDSA")
        alteredVerifier.initVerify(pair.public)
        alteredVerifier.update(altered)
        assertFalse(alteredVerifier.verify(joseRawToDer(joseRaw)))
    }

    private fun joseRawToDer(raw: ByteArray): ByteArray {
        require(raw.size == 64)
        fun integer(offset: Int): ByteArray {
            var value = raw.copyOfRange(offset, offset + 32)
            val firstNonZero = value.indexOfFirst { it != 0.toByte() }
            value = if (firstNonZero < 0) byteArrayOf(0) else value.copyOfRange(firstNonZero, 32)
            if ((value[0].toInt() and 0x80) != 0) value = byteArrayOf(0) + value
            return byteArrayOf(0x02, value.size.toByte()) + value
        }
        val r = integer(0)
        val s = integer(32)
        val body = r + s
        return byteArrayOf(0x30, body.size.toByte()) + body
    }

    @Test
    fun enrollmentPayloadIsDomainSeparatedAndBindsAllIdentityFields() {
        val payload = DeviceProofKeyStore.enrollmentPayload(
            "user", "device", "challenge", "nonce", "public-key"
        ).toString(Charsets.UTF_8)
        assertEquals(
            "PULSE-DEVICE-ENROLLMENT-v1\nuser\ndevice\nchallenge\nnonce\npublic-key",
            payload
        )
    }
}
