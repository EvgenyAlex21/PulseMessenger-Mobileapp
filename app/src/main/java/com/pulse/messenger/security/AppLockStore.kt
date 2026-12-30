package com.pulse.messenger.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

 data class AppLockConfig(val userId: String, val salt: String, val pinHash: String, val biometricEnabled: Boolean, val failedAttempts: Int, val lockedUntilEpochMs: Long)

/** App-lock verifier is encrypted at rest with a non-exportable Android Keystore AES key. */
object AppLockStore {
    private const val ALIAS = "pulse_app_lock_aes_v1"
    private const val ITERATIONS = 310_000
    private const val KEY_BITS = 256

    private fun configFile(context: Context) = File(context.noBackupFilesDir, "pulse-app-lock.bin")

    @Synchronized fun config(context: Context, userId: String): AppLockConfig? = read(context)?.takeIf { it.userId == userId }

    /** A corrupt encrypted config must never silently disable the lock. */
    @Synchronized fun isRecoveryRequired(context: Context): Boolean = configFile(context).exists() && read(context) == null

    @Synchronized fun isEnabled(context: Context, userId: String): Boolean =
        config(context, userId) != null || isRecoveryRequired(context)

    @Synchronized fun configure(context: Context, userId: String, pin: String, biometric: Boolean): Boolean {
        if (!userId.matches(Regex("[0-9a-fA-F-]{36}")) || !pin.matches(Regex("[0-9]{6,12}"))) return false
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        return try {
            val config = AppLockConfig(userId, Base64.encodeToString(salt, Base64.NO_WRAP), hash(pin, salt), biometric, 0, 0L)
            write(context, config)
        } finally { salt.fill(0) }
    }

    @Synchronized fun verifyPin(context: Context, userId: String, pin: String): Boolean {
        if (!userId.matches(Regex("[0-9a-fA-F-]{36}")) || !pin.matches(Regex("[0-9]{6,12}"))) return false
        val current = config(context, userId) ?: return false
        val now = System.currentTimeMillis()
        if (now < current.lockedUntilEpochMs) return false
        val salt = runCatching { Base64.decode(current.salt, Base64.NO_WRAP) }.getOrNull() ?: return false
        val valid = constantTimeEquals(hash(pin, salt), current.pinHash)
        if (valid) return write(context, current.copy(failedAttempts = 0, lockedUntilEpochMs = 0L))
        val next = (current.failedAttempts + 1).coerceAtMost(32)
        val delayMs = if (next < 5) 0L else (30_000L * (1L shl (next - 5).coerceAtMost(5))).coerceAtMost(15 * 60_000L)
        write(context, current.copy(failedAttempts = next, lockedUntilEpochMs = if (delayMs == 0L) 0L else now + delayMs))
        return false
    }

    @Synchronized fun recoverAfterSignOut(context: Context): Boolean {
        // Recovery is deliberately explicit: require account sign-out before deleting
        // a lock record that can no longer be decrypted (e.g. Keystore key invalidated).
        val file = configFile(context)
        val temp = File(context.noBackupFilesDir, "pulse-app-lock.tmp")
        val ok = runCatching { if (file.exists() && !file.delete()) error("Cannot remove corrupted lock"); temp.delete(); true }.getOrDefault(false)
        if (ok) runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(ALIAS) } }
        return ok
    }

    @Synchronized fun disable(context: Context, userId: String, currentPin: String): Boolean {
        if (!verifyPin(context, userId, currentPin)) return false
        return File(context.noBackupFilesDir, "pulse-app-lock.bin").delete() || !File(context.noBackupFilesDir, "pulse-app-lock.bin").exists()
    }

    private fun hash(pin: String, salt: ByteArray): String {
        val spec = PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, KEY_BITS)
        return try { Base64.encodeToString(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, Base64.NO_WRAP) }
        finally { spec.clearPassword() }
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        val aa = a.toByteArray(); val bb = b.toByteArray()
        if (aa.size != bb.size) return false
        var diff = 0
        for (i in aa.indices) diff = diff or (aa[i].toInt() xor bb[i].toInt())
        return diff == 0
    }

    private fun read(context: Context): AppLockConfig? {
        val file = configFile(context)
        if (!file.exists()) return null
        return runCatching {
            val data = file.readBytes(); require(data.size in 29..4096)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data.copyOfRange(0, 12)))
            val plaintext = cipher.doFinal(data.copyOfRange(12, data.size))
            try {
                val json = JSONObject(String(plaintext, Charsets.UTF_8))
                val config = AppLockConfig(json.getString("user_id"), json.getString("salt"), json.getString("pin_hash"), json.optBoolean("biometric"), json.optInt("failed"), json.optLong("locked_until"))
                require(config.userId.matches(Regex("[0-9a-fA-F-]{36}")))
                val salt = Base64.decode(config.salt, Base64.NO_WRAP)
                val hash = Base64.decode(config.pinHash, Base64.NO_WRAP)
                try { require(salt.size == 16 && hash.size == 32) } finally { salt.fill(0); hash.fill(0) }
                require(config.failedAttempts in 0..32 && config.lockedUntilEpochMs >= 0L)
                config
            } finally { plaintext.fill(0); data.fill(0) }
        }.getOrNull()
    }

    private fun write(context: Context, cfg: AppLockConfig): Boolean = runCatching {
        require(cfg.userId.matches(Regex("[0-9a-fA-F-]{36}")) && cfg.failedAttempts in 0..32 && cfg.lockedUntilEpochMs >= 0L)
        val json = JSONObject().put("user_id", cfg.userId).put("salt", cfg.salt).put("pin_hash", cfg.pinHash)
            .put("biometric", cfg.biometricEnabled).put("failed", cfg.failedAttempts).put("locked_until", cfg.lockedUntilEpochMs)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE, key())
        val plaintext = json.toString().toByteArray(Charsets.UTF_8)
        val encrypted = cipher.doFinal(plaintext)
        val bytes = cipher.iv + encrypted
        val atomic = AtomicFile(configFile(context))
        var stream: java.io.FileOutputStream? = null
        try {
            stream = atomic.startWrite(); stream.write(bytes); stream.fd.sync(); atomic.finishWrite(stream)
        } catch (error: Exception) { stream?.let(atomic::failWrite); throw error }
        finally { plaintext.fill(0); encrypted.fill(0); bytes.fill(0) }
        true
    }.getOrDefault(false)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        return generator.generateKey()
    }
}
