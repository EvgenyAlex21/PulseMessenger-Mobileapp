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
            val parts = packed.split(":", limit = 3)
            val isV2 = parts.size == 3 && parts[0] == "v2"
            require((isV2 && parts[1].isNotBlank() && parts[2].isNotBlank()) || (!isV2 && parts.size == 2))
            val ivPart = if (isV2) parts[1] else parts[0]
            val encryptedPart = if (isV2) parts[2] else parts[1]
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, Base64.decode(ivPart, Base64.NO_WRAP)))
            if (isV2) cipher.updateAAD(SESSION_AAD)
            val json = JSONObject(String(cipher.doFinal(Base64.decode(encryptedPart, Base64.NO_WRAP)), Charsets.UTF_8))
            val accessToken = json.getString("access_token")
            val refreshToken = json.getString("refresh_token")
            val userId = json.getString("user_id")
            require(refreshToken.isNotBlank())
            val claims = jwtClaims(accessToken) ?: throw IllegalArgumentException("Stored access token is not a JWT.")
            require(AuthSessionTokenPolicy.identityMatches(userId, claims.optString("sub")))
            val jwtExpiry = claims.optLong("exp", 0L)
            require(jwtExpiry > 0L)
            val savedExpiry = json.optLong("expires_at", jwtExpiry)
            val session = SupabaseSession(
                accessToken = accessToken,
                refreshToken = refreshToken,
                userId = userId,
                email = json.optString("email"),
                // Never let a locally stored metadata field extend a signed token's exp.
                expiresAtEpochSeconds = AuthSessionTokenPolicy.effectiveExpiry(jwtExpiry, savedExpiry),
                sessionId = json.optString("session_id").takeIf { it.isNotBlank() && it != "null" }
                    ?: claims.optString("session_id").takeIf { it.isNotBlank() && it != "null" },
                phone = json.optString("phone").takeIf { it.isNotBlank() && it != "null" }
            )
            if (!isV2) write(session) // transparent migration from the earlier encrypted envelope
            session
        }.getOrElse {
            // Corrupt ciphertext or an invalidated Keystore key cannot be recovered. Remove both
            // so that a later sign-in can create a fresh key instead of remaining permanently stuck.
            clear(deleteKey = true)
            null
        }
    }

    @Synchronized
    fun write(session: SupabaseSession): Boolean = runCatching {
        require(session.refreshToken.isNotBlank())
        val claims = jwtClaims(session.accessToken) ?: throw IllegalArgumentException("Access token is not a JWT.")
        require(AuthSessionTokenPolicy.identityMatches(session.userId, claims.optString("sub")))
        val jwtExpiry = claims.optLong("exp", 0L)
        require(jwtExpiry > 0L)
        val json = JSONObject()
            .put("access_token", session.accessToken)
            .put("refresh_token", session.refreshToken)
            .put("user_id", session.userId)
            .put("email", session.email)
            .put("expires_at", AuthSessionTokenPolicy.effectiveExpiry(jwtExpiry, session.expiresAtEpochSeconds))
            .put("session_id", session.sessionId)
            .put("phone", session.phone)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        cipher.updateAAD(SESSION_AAD)
        val encrypted = cipher.doFinal(json.toString().toByteArray(Charsets.UTF_8))
        val packed = "v2:" + Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(encrypted, Base64.NO_WRAP)
        encrypted.fill(0)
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

    private fun jwtClaims(token: String): JSONObject? = runCatching {
        val encoded = token.split('.').getOrNull(1) ?: return null
        JSONObject(String(Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING), Charsets.UTF_8))
    }.getOrNull()

    private companion object {
        val SESSION_AAD = "pulse-secure-session-v2".toByteArray(Charsets.UTF_8)
    }
}
