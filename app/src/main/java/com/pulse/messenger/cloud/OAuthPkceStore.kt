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

/** One-time PKCE verifier. OAuth state/CSRF is managed by Supabase Auth itself. */
data class OAuthPkceState(
    val verifier: String,
    val createdAtEpochMillis: Long,
    val provider: String
)

/** Stores one-time OAuth PKCE material encrypted with a key kept in Android Keystore. */
class OAuthPkceStore(context: Context) {
    private val preferences = context.getSharedPreferences("pulse_oauth_pkce", Context.MODE_PRIVATE)
    private val alias = "pulse_messenger_oauth_pkce_key"

    @Synchronized
    fun write(value: OAuthPkceState): Boolean {
        if (value.verifier.length !in 43..128 || value.provider !in setOf("google", "apple")) return false
        repeat(2) { attempt ->
            val written = runCatching {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, key())
                val encrypted = cipher.doFinal(JSONObject()
                    .put("verifier", value.verifier)
                    .put("created_at", value.createdAtEpochMillis)
                    .put("provider", value.provider)
                    .toString().toByteArray(Charsets.UTF_8))
                val packed = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
                    Base64.encodeToString(encrypted, Base64.NO_WRAP)
                preferences.edit().putString("pending", packed).commit()
            }.getOrDefault(false)
            if (written) return true
            if (attempt == 0) deleteKey()
        }
        return false
    }

    @Synchronized
    fun clear() {
        preferences.edit().remove("pending").commit()
    }

    @Synchronized
    fun consume(nowEpochMillis: Long = System.currentTimeMillis()): OAuthPkceState? {
        val packed = preferences.getString("pending", null) ?: return null
        // The verifier is strictly one-time, including malformed/expired attempts.
        if (!preferences.edit().remove("pending").commit()) return null
        return runCatching {
            val parts = packed.split(":", limit = 2)
            require(parts.size == 2)
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val encrypted = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            val json = JSONObject(String(cipher.doFinal(encrypted), Charsets.UTF_8))
            val createdAt = json.getLong("created_at")
            require(nowEpochMillis >= createdAt && nowEpochMillis - createdAt <= MAX_AGE_MILLIS)
            OAuthPkceState(
                verifier = json.getString("verifier"),
                createdAtEpochMillis = createdAt,
                provider = json.getString("provider")
            ).also { require(it.provider in setOf("google", "apple")) }
        }.getOrElse {
            deleteKey()
            null
        }
    }

    private fun deleteKey() {
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias) }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build())
            generateKey()
        }
    }

    private companion object {
        const val MAX_AGE_MILLIS = 5 * 60 * 1000L
    }
}
