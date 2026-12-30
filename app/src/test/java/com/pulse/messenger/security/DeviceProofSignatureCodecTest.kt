package com.pulse.messenger.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec

class DeviceProofSignatureCodecTest {
    @Test
    fun joseRoundTripVerifiesAndTamperingFails() {
        val generator = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        val pair = generator.generateKeyPair()
        val payload = "PULSE-DEVICE-SYNC-KEY-REGISTRATION-v1\nuser\ndevice\nfingerprint\npublic-key"
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(pair.private)
        signer.update(payload.toByteArray(Charsets.UTF_8))
        val der = signer.sign()
        val jose = EcdsaSignatureCodec.derToJose(der, 32)
        assertEqualsBytes(64, jose.size)
        assertArrayEquals(der, EcdsaSignatureCodec.joseToDer(jose, 32))

        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(pair.public)
        verifier.update(payload.toByteArray(Charsets.UTF_8))
        assertTrue(verifier.verify(EcdsaSignatureCodec.joseToDer(jose, 32)))

        jose[0] = (jose[0].toInt() xor 1).toByte()
        val tampered = Signature.getInstance("SHA256withECDSA")
        tampered.initVerify(pair.public)
        tampered.update(payload.toByteArray(Charsets.UTF_8))
        assertFalse(tampered.verify(EcdsaSignatureCodec.joseToDer(jose, 32)))
    }

    private fun assertEqualsBytes(expected: Int, actual: Int) {
        org.junit.Assert.assertEquals(expected, actual)
    }
}
