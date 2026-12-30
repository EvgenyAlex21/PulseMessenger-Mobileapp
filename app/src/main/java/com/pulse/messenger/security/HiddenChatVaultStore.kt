package com.pulse.messenger.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

/**
 * Device-local per-conversation vault gate. Each hidden conversation gets its own PIN verifier
 * and lockout state. The verifier/config is encrypted with Android Keystore and bound to the
 * account + chat through AEAD AAD. This is a local access-control layer, not E2E encryption.
 */
object HiddenChatVaultStore {
    private const val LEGACY_MASTER_ALIAS = "pulse_hidden_chat_vault_config_v1"
    private const val KEY_ALIAS_PREFIX = "pulse_hidden_chat_cfg_v2_"
    private const val ITERATIONS = 310_000
    private const val KEY_BITS = 256
    private const val MAX_ATTEMPTS = 5

    data class Status(
        val configured: Boolean,
        val lockedUntilEpochMs: Long = 0L,
        val biometricAllowed: Boolean = false,
        val corrupt: Boolean = false
    )

    private fun root(context: Context) = File(context.noBackupFilesDir, "pulse_hidden_chat_vault").apply { mkdirs() }
    private fun safe(value: String) = Base64.encodeToString(
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)),
        Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
    ).take(40)
    private fun file(context: Context, userId: String, chatId: String) = File(root(context), "${safe(userId)}_${safe(chatId)}.bin")
    private fun aad(userId: String, chatId: String) = "pulse-hidden-chat-vault-v1|$userId|$chatId".toByteArray(Charsets.UTF_8)

    @Synchronized fun status(context: Context, userId: String, chatId: String): Status {
        val target = file(context, userId, chatId)
        val config = read(context, userId, chatId)
        if (config == null) return Status(configured = target.exists(), corrupt = target.exists())
        return Status(true, config.optLong("locked_until", 0L), config.optBoolean("biometric", false))
    }

    @Synchronized fun configure(context: Context, userId: String, chatId: String, pin: String, allowBiometric: Boolean = false): Boolean {
        if (!validIds(userId, chatId) || !pin.matches(Regex("[0-9]{6,12}")) || file(context, userId, chatId).exists()) return false
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        val payload = JSONObject()
            .put("version", 1)
            .put("user_id", userId)
            .put("chat_id", chatId)
            .put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .put("pin_hash", hash(pin, salt))
            .put("failed_attempts", 0)
            .put("locked_until", 0L)
            .put("biometric", allowBiometric)
            .put("updated_at", System.currentTimeMillis())
        salt.fill(0)
        return write(context, userId, chatId, payload)
    }

    @Synchronized fun verify(context: Context, userId: String, chatId: String, pin: String): Boolean {
        if (!validIds(userId, chatId) || !pin.matches(Regex("[0-9]{6,12}"))) return false
        val cfg = read(context, userId, chatId) ?: return false
        if (cfg.optString("user_id") != userId || cfg.optString("chat_id") != chatId) return false
        val now = System.currentTimeMillis()
        if (now < cfg.optLong("locked_until", 0L)) return false
        val salt = runCatching { Base64.decode(cfg.getString("salt"), Base64.NO_WRAP) }.getOrNull() ?: return false
        val expected = cfg.optString("pin_hash")
        val actual = hash(pin, salt)
        salt.fill(0)
        val valid = constantTimeEquals(actual, expected)
        if (valid) {
            // Fail closed: do not expose the chat if lockout reset cannot be persisted.
            return write(context, userId, chatId, cfg.put("failed_attempts", 0).put("locked_until", 0L))
        }
        val failed = (cfg.optInt("failed_attempts") + 1).coerceAtMost(32)
        val delay = if (failed < MAX_ATTEMPTS) 0L else (30_000L * (1L shl (failed - MAX_ATTEMPTS).coerceAtMost(5))).coerceAtMost(15 * 60_000L)
        write(context, userId, chatId, cfg.put("failed_attempts", failed).put("locked_until", if (delay == 0L) 0L else now + delay))
        return false
    }

    @Synchronized fun remove(context: Context, userId: String, chatId: String): Boolean {
        val target = file(context, userId, chatId)
        val deleted = !target.exists() || runCatching { AtomicFile(target).delete(); !target.exists() }.getOrDefault(false)
        if (deleted) deleteKey(keyAlias(userId, chatId))
        return deleted
    }

    private fun validIds(userId: String, chatId: String) =
        userId.matches(Regex("[0-9a-fA-F-]{36}")) && chatId.matches(Regex("[0-9a-fA-F-]{36}"))

    private fun hash(pin: String, salt: ByteArray): String {
        val spec = PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, KEY_BITS)
        return try { Base64.encodeToString(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, Base64.NO_WRAP) }
        finally { spec.clearPassword() }
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        val aa = a.toByteArray(); val bb = b.toByteArray()
        var diff = aa.size xor bb.size
        for (i in 0 until maxOf(aa.size, bb.size)) diff = diff or ((aa.getOrElse(i) { 0 }).toInt() xor (bb.getOrElse(i) { 0 }).toInt())
        aa.fill(0); bb.fill(0)
        return diff == 0
    }

    private fun read(context: Context, userId: String, chatId: String): JSONObject? {
        val target = file(context, userId, chatId)
        if (!target.exists()) return null
        return runCatching {
            val packed = AtomicFile(target).openRead().use { it.readBytes() }
            require(packed.size in 29..4096 && packed[0].toInt() == 1)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val nonce = packed.copyOfRange(1, 13)
            val ciphertext = packed.copyOfRange(13, packed.size)
            val plaintext = try {
                try {
                    decrypt(userId, chatId, nonce, ciphertext, keyAlias(userId, chatId))
                } catch (_: Exception) {
                    // Migrate old per-chat configuration encrypted with the single v1 key.
                    val legacy = decrypt(userId, chatId, nonce, ciphertext, LEGACY_MASTER_ALIAS)
                    try {
                        val parsed = validateConfig(JSONObject(String(legacy, Charsets.UTF_8)), userId, chatId)
                        check(write(context, userId, chatId, parsed)) { "hidden_chat_config_migration_failed" }
                        parsed.toString().toByteArray(Charsets.UTF_8)
                    } finally { legacy.fill(0) }
                }
            } finally { nonce.fill(0); ciphertext.fill(0) }
            try { validateConfig(JSONObject(String(plaintext, Charsets.UTF_8)), userId, chatId) } finally { plaintext.fill(0); packed.fill(0) }
        }.getOrNull()
    }

    private fun validateConfig(payload: JSONObject, userId: String, chatId: String): JSONObject {
        require(payload.optInt("version", 0) == 1)
        require(payload.optString("user_id") == userId && payload.optString("chat_id") == chatId)
        val salt = Base64.decode(payload.getString("salt"), Base64.NO_WRAP)
        val hash = Base64.decode(payload.getString("pin_hash"), Base64.NO_WRAP)
        try {
            require(salt.size == 16 && hash.size == 32)
        } finally { salt.fill(0); hash.fill(0) }
        require(payload.optInt("failed_attempts", 0) in 0..32)
        require(payload.optLong("locked_until", 0L) >= 0L)
        return payload
    }

    private fun write(context: Context, userId: String, chatId: String, payload: JSONObject): Boolean = runCatching {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(userId, chatId))
        cipher.updateAAD(aad(userId, chatId))
        val encrypted = cipher.doFinal(payload.toString().toByteArray(Charsets.UTF_8))
        val packed = byteArrayOf(1) + cipher.iv + encrypted
        val target = file(context, userId, chatId)
        val atomic = AtomicFile(target)
        var stream: java.io.FileOutputStream? = null
        try {
            stream = atomic.startWrite(); stream.write(packed); stream.fd.sync(); atomic.finishWrite(stream)
        } catch (e: Exception) { stream?.let(atomic::failWrite); throw e }
        finally { encrypted.fill(0); packed.fill(0) }
        true
    }.getOrDefault(false)

    private fun keyAlias(userId: String, chatId: String): String = KEY_ALIAS_PREFIX + safe(userId).take(16) + "_" + safe(chatId).take(16)

    private fun decrypt(userId: String, chatId: String, nonce: ByteArray, ciphertext: ByteArray, alias: String): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keyByAlias(alias), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad(userId, chatId))
        return cipher.doFinal(ciphertext)
    }

    private fun key(userId: String, chatId: String): SecretKey = keyByAlias(keyAlias(userId, chatId))

    private fun deleteKey(alias: String) {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (store.containsAlias(alias)) store.deleteEntry(alias)
    }

    private fun keyByAlias(alias: String): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).setRandomizedEncryptionRequired(true).build())
            generateKey()
        }
    }
}
