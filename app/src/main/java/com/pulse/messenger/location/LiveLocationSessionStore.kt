package com.pulse.messenger.location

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

/** Encrypted recovery record for an explicitly started live-location foreground service. */
class LiveLocationSessionStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("pulse_live_location_state", Context.MODE_PRIVATE)
    private val alias = "pulse_live_location_state_aes_v1"

    @Synchronized fun write(sessionId: String, expiresAtEpochMs: Long, recordRoute: Boolean): Boolean {
        if (!sessionId.matches(UUID_PATTERN) || expiresAtEpochMs <= System.currentTimeMillis()) return false
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            cipher.updateAAD(AAD.toByteArray(Charsets.UTF_8))
            val clear = JSONObject().put("session_id", sessionId)
                .put("expires_at", expiresAtEpochMs).put("record_route", recordRoute)
                .toString().toByteArray(Charsets.UTF_8)
            val encrypted = cipher.doFinal(clear)
            val packed = cipher.iv + encrypted
            check(prefs.edit().putString(KEY, Base64.encodeToString(packed, Base64.NO_WRAP)).commit())
            true
        }.getOrDefault(false)
    }

    @Synchronized fun read(): State? {
        val encoded = prefs.getString(KEY, null) ?: return null
        return runCatching {
            val packed = Base64.decode(encoded, Base64.NO_WRAP)
            require(packed.size in 29..4096)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, packed.copyOfRange(0, 12)))
            cipher.updateAAD(AAD.toByteArray(Charsets.UTF_8))
            val root = JSONObject(String(cipher.doFinal(packed.copyOfRange(12, packed.size)), Charsets.UTF_8))
            val id = root.getString("session_id")
            val expiry = root.getLong("expires_at")
            require(id.matches(UUID_PATTERN) && expiry > System.currentTimeMillis())
            State(id, expiry, root.optBoolean("record_route", false))
        }.getOrElse { clear(); null }
    }

    @Synchronized fun clear() { prefs.edit().remove(KEY).commit() }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }

    data class State(val sessionId: String, val expiresAtEpochMs: Long, val recordRoute: Boolean)

    companion object {
        private const val KEY = "active_session_v1"
        private const val AAD = "pulse-live-location-session-v1"
        private val UUID_PATTERN = Regex("[0-9a-fA-F-]{36}")
    }
}
