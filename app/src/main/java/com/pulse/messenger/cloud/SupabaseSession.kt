package com.pulse.messenger.cloud

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Tokens are encrypted with an AES key held by Android Keystore. */
data class SupabaseSession(
    val accessToken: String,
    val refreshToken: String,
    val userId: String,
    val email: String,
    val expiresAtEpochSeconds: Long,
    val sessionId: String? = null,
    val phone: String? = null
)

class SecureSessionStore(context: Context) {
    private val preferences = context.getSharedPreferences("pulse_secure_session", Context.MODE_PRIVATE)
    private val alias = "pulse_messenger_session_key"

    @Synchronized
    fun read(): SupabaseSession? {
        val packed = preferences.getString("payload", null) ?: return null
        return runCatching {
            val parts = packed.split(":", limit = 2)
            require(parts.size == 2)
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val encrypted = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            val json = JSONObject(String(cipher.doFinal(encrypted), Charsets.UTF_8))
            SupabaseSession(
                accessToken = json.getString("access_token"),
                refreshToken = json.getString("refresh_token"),
                userId = json.getString("user_id"),
                email = json.optString("email"),
                expiresAtEpochSeconds = json.optLong("expires_at", 0L),
                sessionId = json.optString("session_id").takeIf { it.isNotBlank() && it != "null" }
                    ?: extractJwtClaim(json.getString("access_token"), "session_id"),
                phone = json.optString("phone").takeIf { it.isNotBlank() && it != "null" }
            )
        }.getOrElse {
            // Corrupt ciphertext or an invalidated Keystore key cannot be recovered. Remove both
            // so that a later sign-in can create a fresh key instead of remaining permanently stuck.
            clear(deleteKey = true)
            null
        }
    }

    @Synchronized
    fun write(session: SupabaseSession): Boolean = runCatching {
        val json = JSONObject()
            .put("access_token", session.accessToken)
            .put("refresh_token", session.refreshToken)
            .put("user_id", session.userId)
            .put("email", session.email)
            .put("expires_at", session.expiresAtEpochSeconds)
            .put("session_id", session.sessionId)
            .put("phone", session.phone)
        fun encrypt(): String {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val encrypted = cipher.doFinal(json.toString().toByteArray(Charsets.UTF_8))
            return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(encrypted, Base64.NO_WRAP)
        }
        val packed = try {
            encrypt()
        } catch (first: Exception) {
            // Keystore invalidation can leave a stale alias behind. Recreate it once.
            deleteKey()
            encrypt()
        }
        preferences.edit().putString("payload", packed).commit()
    }.getOrDefault(false)

    @Synchronized
    fun clear(deleteKey: Boolean = false) {
        preferences.edit().clear().commit()
        if (deleteKey) deleteKey()
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = keyStore.getKey(alias, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun deleteKey() {
        runCatching {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
        }
    }

    private fun extractJwtClaim(token: String, claim: String): String? = runCatching {
        val encoded = token.split('.').getOrNull(1) ?: return null
        val payload = String(Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING), Charsets.UTF_8)
        JSONObject(payload).optString(claim).takeIf { it.isNotBlank() && it != "null" }
    }.getOrNull()
}
