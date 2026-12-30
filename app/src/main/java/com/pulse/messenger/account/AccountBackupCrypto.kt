package com.pulse.messenger.account

import java.io.ByteArrayOutputStream
import java.security.NoSuchAlgorithmException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Password-encrypted export container. No password or derived key is persisted. */
object AccountBackupCrypto {
    private val magic = "PULSEBACKUP1".toByteArray(Charsets.US_ASCII)
    private const val KDF_PBKDF2_SHA256: Byte = 1
    private const val KDF_PBKDF2_SHA1: Byte = 2 // compatibility fallback for older Android providers
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val ITERATIONS = 240_000
    private const val KEY_BITS = 256

    fun encrypt(plainText: ByteArray, password: String): ByteArray {
        require(password.length >= 10) { "Пароль резервной копии должен содержать не менее 10 символов." }
        val kdf = preferredKdf()
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val aad = magic + byteArrayOf(kdf)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(password, salt, kdf), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(aad)
        val encrypted = cipher.doFinal(plainText)
        return ByteArrayOutputStream(magic.size + 1 + SALT_BYTES + IV_BYTES + encrypted.size).apply {
            write(magic)
            write(byteArrayOf(kdf))
            write(salt)
            write(iv)
            write(encrypted)
        }.toByteArray()
    }

    fun decrypt(container: ByteArray, password: String): ByteArray {
        require(container.size >= magic.size + 1 + SALT_BYTES + IV_BYTES + 16) {
            "Файл резервной копии повреждён или имеет неверный формат."
        }
        require(password.length >= 10) { "Введите пароль резервной копии (не менее 10 символов)." }
        require(container.copyOfRange(0, magic.size).contentEquals(magic)) {
            "Это не резервная копия Pulse Messenger."
        }
        val kdf = container[magic.size]
        require(kdf == KDF_PBKDF2_SHA256 || kdf == KDF_PBKDF2_SHA1) {
            "Версия алгоритма резервной копии не поддерживается."
        }
        val saltStart = magic.size + 1
        val ivStart = saltStart + SALT_BYTES
        val encryptedStart = ivStart + IV_BYTES
        val salt = container.copyOfRange(saltStart, ivStart)
        val iv = container.copyOfRange(ivStart, encryptedStart)
        val encrypted = container.copyOfRange(encryptedStart, container.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt, kdf), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(magic + byteArrayOf(kdf))
        return try {
            cipher.doFinal(encrypted)
        } catch (_: AEADBadTagException) {
            throw IllegalArgumentException("Неверный пароль или файл резервной копии повреждён.")
        }
    }

    private fun preferredKdf(): Byte = try {
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        KDF_PBKDF2_SHA256
    } catch (_: NoSuchAlgorithmException) {
        KDF_PBKDF2_SHA1
    }

    private fun deriveKey(password: String, salt: ByteArray, kdf: Byte): SecretKeySpec {
        val algorithm = when (kdf) {
            KDF_PBKDF2_SHA256 -> "PBKDF2WithHmacSHA256"
            KDF_PBKDF2_SHA1 -> "PBKDF2WithHmacSHA1"
            else -> throw IllegalArgumentException("Неизвестный алгоритм резервной копии.")
        }
        val chars = password.toCharArray()
        val spec = PBEKeySpec(chars, salt, ITERATIONS, KEY_BITS)
        chars.fill('\u0000')
        return try {
            val bytes = SecretKeyFactory.getInstance(algorithm).generateSecret(spec).encoded
            try {
                SecretKeySpec(bytes, "AES")
            } finally {
                bytes.fill(0)
            }
        } finally {
            spec.clearPassword()
        }
    }
}
