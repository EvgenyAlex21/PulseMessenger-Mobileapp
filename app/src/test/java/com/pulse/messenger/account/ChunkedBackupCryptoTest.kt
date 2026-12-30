package com.pulse.messenger.account

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class ChunkedBackupCryptoTest {
    private val password = "CorrectHorseBattery!2026"

    @Test fun roundTripsEmptyAndMultiChunkPayloads() {
        listOf(ByteArray(0), ByteArray(150_000) { (it % 239).toByte() }, ByteArray(700_000) { (it % 251).toByte() }).forEach { source ->
            val encrypted = ByteArrayOutputStream()
            val encodedMeta = ChunkedBackupCrypto.encrypt(ByteArrayInputStream(source), encrypted, password, 64 * 1024)
            val restored = ByteArrayOutputStream()
            val decodedMeta = ChunkedBackupCrypto.decrypt(ByteArrayInputStream(encrypted.toByteArray()), restored, password)
            assertArrayEquals(source, restored.toByteArray())
            assertEquals(encodedMeta, decodedMeta)
        }
    }

    @Test fun rejectsWrongPasswordAndTamperedCiphertext() {
        val encrypted = ByteArrayOutputStream().also {
            ChunkedBackupCrypto.encrypt(ByteArrayInputStream("secret media payload".toByteArray()), it, password, 16 * 1024)
        }.toByteArray()
        assertThrows(IllegalArgumentException::class.java) {
            ChunkedBackupCrypto.decrypt(ByteArrayInputStream(encrypted), ByteArrayOutputStream(), "wrong password 123")
        }
        val tampered = encrypted.copyOf().also { it[it.lastIndex - 2] = (it[it.lastIndex - 2].toInt() xor 0x40).toByte() }
        assertThrows(IllegalArgumentException::class.java) {
            ChunkedBackupCrypto.decrypt(ByteArrayInputStream(tampered), ByteArrayOutputStream(), password)
        }
    }

    @Test fun enforcesMaximumDecryptedArchiveSize() {
        val encrypted = ByteArrayOutputStream().also {
            ChunkedBackupCrypto.encrypt(ByteArrayInputStream(ByteArray(40_000) { 3 }), it, password, 16 * 1024)
        }.toByteArray()
        assertThrows(IllegalArgumentException::class.java) {
            ChunkedBackupCrypto.decrypt(ByteArrayInputStream(encrypted), ByteArrayOutputStream(), password, maxPlaintextBytes = 20_000)
        }
    }

    @Test fun rejectsAppendedBytesAndShortPasswords() {
        assertThrows(IllegalArgumentException::class.java) {
            ChunkedBackupCrypto.encrypt(ByteArrayInputStream(byteArrayOf(1)), ByteArrayOutputStream(), "too-short")
        }
        val encrypted = ByteArrayOutputStream().also {
            ChunkedBackupCrypto.encrypt(ByteArrayInputStream(ByteArray(40_000) { 5 }), it, password, 16 * 1024)
        }.toByteArray()
        val appended = encrypted + byteArrayOf(0x01, 0x02, 0x03)
        assertThrows(IllegalArgumentException::class.java) {
            ChunkedBackupCrypto.decrypt(ByteArrayInputStream(appended), ByteArrayOutputStream(), password)
        }
    }

    @Test fun rejectsTruncatedTerminalRecord() {
        val encrypted = ByteArrayOutputStream().also {
            ChunkedBackupCrypto.encrypt(ByteArrayInputStream(ByteArray(90_000) { 7 }), it, password, 16 * 1024)
        }.toByteArray()
        assertThrows(Exception::class.java) {
            ChunkedBackupCrypto.decrypt(ByteArrayInputStream(encrypted.copyOf(encrypted.size - 8)), ByteArrayOutputStream(), password)
        }
    }
}
