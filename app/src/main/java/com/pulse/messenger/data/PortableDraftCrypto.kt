package com.pulse.messenger.data

import android.content.Context
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Cross-device draft encryption. A passphrase is entered independently on each device;
 * no Android Keystore key, refresh token, or device secret is exported to the cloud.
 */
object PortableDraftCrypto {
    data class Envelope(val ciphertext: String, val sha256: String)
    private const val ITERATIONS = 310_000
    private const val KEY_BITS = 256

    fun encrypt(userId: String, chatId: String, plainText: String, passphrase: CharArray): Envelope {
        require(userId.isNotBlank() && chatId.isNotBlank())
        require(plainText.length <= 20_000 && passphrase.size >= 12)
        val plain = plainText.toByteArray(Charsets.UTF_8)
        val salt = salt(userId, chatId)
        val key = derive(passphrase, salt)
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            cipher.updateAAD(aad(userId, chatId))
            val encrypted = cipher.doFinal(plain)
            val packed = nonce + encrypted
            val encoded = Base64.encodeToString(packed, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            val hash = MessageDigest.getInstance("SHA-256").digest(plain).joinToString("") { "%02x".format(it) }
            packed.fill(0); encrypted.fill(0)
            Envelope(encoded, hash)
        } finally { key.fill(0); plain.fill(0); passphrase.fill('\u0000') }
    }

    fun decrypt(userId: String, chatId: String, envelope: String, expectedSha256: String, passphrase: CharArray): String {
        require(envelope.length in 29..65_536 && expectedSha256.matches(Regex("[a-fA-F0-9]{64}")) && passphrase.size >= 12)
        val packed = Base64.decode(envelope, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        require(packed.size >= 29)
        val nonce = packed.copyOfRange(0, 12)
        val cipherText = packed.copyOfRange(12, packed.size)
        val key = derive(passphrase, salt(userId, chatId))
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            cipher.updateAAD(aad(userId, chatId))
            val plain = cipher.doFinal(cipherText)
            try {
                val actual = MessageDigest.getInstance("SHA-256").digest(plain).joinToString("") { "%02x".format(it) }
                require(actual.equals(expectedSha256, ignoreCase = true)) { "Контрольная сумма черновика не совпадает." }
                String(plain, Charsets.UTF_8)
            } finally { plain.fill(0) }
        } finally { passphrase.fill('\u0000'); key.fill(0); packed.fill(0); nonce.fill(0); cipherText.fill(0) }
    }

    fun deviceId(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences("pulse_device_metadata", Context.MODE_PRIVATE)
        val existing = prefs.getString("draft_device_id", null)
        if (!existing.isNullOrBlank()) return existing
        val created = java.util.UUID.randomUUID().toString()
        check(prefs.edit().putString("draft_device_id", created).commit())
        return created
    }

    private fun derive(passphrase: CharArray, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, ITERATIONS, KEY_BITS)
        return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
        finally { spec.clearPassword() }
    }

    private fun salt(userId: String, chatId: String): ByteArray = MessageDigest.getInstance("SHA-256")
        .digest("pulse-portable-draft-v1|$userId|$chatId".toByteArray(Charsets.UTF_8))
    private fun aad(userId: String, chatId: String): ByteArray = "pulse-portable-draft-v1|$userId|$chatId".toByteArray(Charsets.UTF_8)
}
