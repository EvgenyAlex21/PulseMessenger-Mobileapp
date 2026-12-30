package com.pulse.messenger.account

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AccountBackupCryptoTest {
    @Test fun encryptDecryptRoundTrip() {
        val original = "Pulse account backup – тестовые данные".toByteArray(Charsets.UTF_8)
        val encrypted = AccountBackupCrypto.encrypt(original, "correct horse battery")
        assertArrayEquals(original, AccountBackupCrypto.decrypt(encrypted, "correct horse battery"))
    }

    @Test fun wrongPasswordIsRejected() {
        val encrypted = AccountBackupCrypto.encrypt(byteArrayOf(1, 2, 3), "correct horse battery")
        assertThrows(IllegalArgumentException::class.java) {
            AccountBackupCrypto.decrypt(encrypted, "incorrect horse battery")
        }
    }

    @Test fun tamperedBackupIsRejected() {
        val encrypted = AccountBackupCrypto.encrypt(byteArrayOf(4, 5, 6), "correct horse battery")
        encrypted[encrypted.lastIndex] = (encrypted.last().toInt() xor 0x7f).toByte()
        assertThrows(IllegalArgumentException::class.java) {
            AccountBackupCrypto.decrypt(encrypted, "correct horse battery")
        }
    }
    @Test fun unsupportedKdfIsRejected() {
        val encrypted = AccountBackupCrypto.encrypt(byteArrayOf(7, 8, 9), "correct horse battery")
        encrypted["PULSEBACKUP1".length] = 99
        assertThrows(IllegalArgumentException::class.java) {
            AccountBackupCrypto.decrypt(encrypted, "correct horse battery")
        }
    }

    @Test fun tooShortPasswordIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            AccountBackupCrypto.encrypt(byteArrayOf(1), "short")
        }
    }

}
