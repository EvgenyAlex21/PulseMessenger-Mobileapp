package com.pulse.messenger.security

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Client-side cryptographic envelope for a future MLS identity/group-state export.
 *
 * This class encrypts bytes supplied by a caller; it does NOT export OpenMLS state, implement an
 * OpenMLS StorageProvider, or make identity recovery production-ready by itself. The native MLS
 * adapter must provide a versioned, complete and authenticated bundle before this is used for
 * device migration. The recovery secret should be generated randomly (at least 160 bits), not
 * chosen as a human password.
 */
object MlsRecoveryEnvelopeCrypto {
    const val KDF_ID = "PBKDF2-HMAC-SHA256-600000"
    private const val FORMAT_VERSION = 1
    private const val PBKDF2_ITERATIONS = 600_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private const val MAX_PLAINTEXT_BYTES = 3 * 1024 * 1024
    private const val MIN_RECOVERY_SECRET_CHARS = 32
    private const val MAX_RECOVERY_SECRET_CHARS = 128
    private const val DOMAIN = "PULSE-MLS-RECOVERY-ENVELOPE-v1"

    data class SealedEnvelope(
        val formatVersion: Int,
        val kdf: String,
        val saltBase64Url: String,
        val nonceBase64Url: String,
        val ciphertextBase64Url: String,
        val bundleSha256: String,
        val ciphertextSha256: String
    )

    fun seal(userId: String, generation: Long, recoverySecret: CharArray, plaintextBundle: ByteArray): SealedEnvelope {
        validateContext(userId, generation, recoverySecret, plaintextBundle.size)
        val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
        val nonce = ByteArray(NONCE_BYTES).also(SecureRandom()::nextBytes)
        val aad = associatedData(userId, generation)
        val key = deriveKey(recoverySecret, salt)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            cipher.updateAAD(aad)
            val ciphertext = cipher.doFinal(plaintextBundle)
            try {
                SealedEnvelope(
                    formatVersion = FORMAT_VERSION,
                    kdf = KDF_ID,
                    saltBase64Url = encode(salt),
                    nonceBase64Url = encode(nonce),
                    ciphertextBase64Url = encode(ciphertext),
                    bundleSha256 = sha256Hex(plaintextBundle),
                    ciphertextSha256 = sha256Hex(ciphertext)
                )
            } finally {
                ciphertext.fill(0)
            }
        } finally {
            key.fill(0)
            salt.fill(0)
            nonce.fill(0)
            aad.fill(0)
        }
    }

    @Throws(AEADBadTagException::class)
    fun open(userId: String, generation: Long, recoverySecret: CharArray, envelope: SealedEnvelope): ByteArray {
        require(envelope.formatVersion == FORMAT_VERSION && envelope.kdf == KDF_ID) {
            "Неподдерживаемый формат восстановления MLS."
        }
        validateContext(userId, generation, recoverySecret, 1)
        require(envelope.bundleSha256.matches(Regex("^[0-9a-f]{64}$"))) { "Некорректный SHA-256 архива." }
        require(envelope.ciphertextSha256.matches(Regex("^[0-9a-f]{64}$"))) { "Некорректный SHA-256 ciphertext." }
        val salt = decode(envelope.saltBase64Url, SALT_BYTES)
        val nonce = decode(envelope.nonceBase64Url, NONCE_BYTES)
        val ciphertext = decode(envelope.ciphertextBase64Url, (16 + 1)..(MAX_PLAINTEXT_BYTES + 16))
        require(MessageDigest.isEqual(sha256HexBytes(ciphertext), envelope.ciphertextSha256.toByteArray(StandardCharsets.US_ASCII))) {
            "Контрольная сумма зашифрованного архива не совпадает."
        }
        val aad = associatedData(userId, generation)
        val key = deriveKey(recoverySecret, salt)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            cipher.updateAAD(aad)
            val plaintext = cipher.doFinal(ciphertext)
            if (plaintext.size !in 1..MAX_PLAINTEXT_BYTES ||
                !MessageDigest.isEqual(sha256HexBytes(plaintext), envelope.bundleSha256.toByteArray(StandardCharsets.US_ASCII))) {
                plaintext.fill(0)
                throw SecurityException("Восстановленный архив не прошёл проверку целостности.")
            }
            return plaintext
        } finally {
            key.fill(0)
            salt.fill(0)
            nonce.fill(0)
            ciphertext.fill(0)
            aad.fill(0)
        }
    }

    private fun validateContext(userId: String, generation: Long, recoverySecret: CharArray, payloadSize: Int) {
        require(userId.matches(Regex("^[0-9a-fA-F-]{36}$"))) { "Некорректный идентификатор аккаунта." }
        require(generation > 0) { "Некорректное поколение архива восстановления." }
        require(recoverySecret.size in MIN_RECOVERY_SECRET_CHARS..MAX_RECOVERY_SECRET_CHARS) {
            "Используйте случайный код восстановления длиной от 32 до 128 символов."
        }
        require(recoverySecret.all { it.code in 33..126 }) { "Код восстановления должен содержать печатные ASCII-символы без пробелов." }
        require(payloadSize in 1..MAX_PLAINTEXT_BYTES) { "Архив MLS превышает лимит 3 МиБ или пуст." }
    }

    private fun deriveKey(secret: CharArray, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(secret, salt, PBKDF2_ITERATIONS, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun associatedData(userId: String, generation: Long): ByteArray =
        "$DOMAIN\n$FORMAT_VERSION\n${userId.lowercase()}\n$generation".toByteArray(StandardCharsets.UTF_8)

    private fun encode(value: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(value)

    private fun decode(value: String, expectedSize: Int): ByteArray {
        require(value.isNotBlank() && value.length <= 4_200_000 && value.matches(Regex("^[A-Za-z0-9_-]+$"))) {
            "Некорректное base64url-поле архива восстановления."
        }
        val decoded = Base64.getUrlDecoder().decode(value)
        require(decoded.size == expectedSize) { "Некорректный размер криптографического поля." }
        return decoded
    }

    private fun decode(value: String, allowedSizes: IntRange): ByteArray {
        require(value.isNotBlank() && value.length <= 4_200_000 && value.matches(Regex("^[A-Za-z0-9_-]+$"))) {
            "Некорректное base64url-поле архива восстановления."
        }
        return Base64.getUrlDecoder().decode(value).also {
            require(it.size in allowedSizes) { "Некорректный размер зашифрованного архива." }
        }
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun sha256HexBytes(bytes: ByteArray): ByteArray =
        sha256Hex(bytes).toByteArray(StandardCharsets.US_ASCII)
}
