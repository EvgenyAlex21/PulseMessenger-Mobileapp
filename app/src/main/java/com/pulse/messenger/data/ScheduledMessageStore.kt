package com.pulse.messenger.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypted, account-scoped local schedule queue. WorkManager receives only the UUID. */
data class LocalScheduledMessage(
    val id: String,
    val userId: String,
    val chatId: String,
    val text: String,
    val scheduledAtEpochMs: Long,
    val status: String = "pending",
    val lastError: String? = null,
    val createdAtEpochMs: Long = System.currentTimeMillis()
)

class ScheduledMessageStore(context: Context) {
    private val app = context.applicationContext
    private val file = File(app.noBackupFilesDir, "pulse-scheduled-v1.bin")
    private val alias = "pulse_scheduled_messages_aes_v1"
    @Volatile private var corrupt = false

    @Synchronized fun isCorrupt(): Boolean = corrupt

    @Synchronized fun list(userId: String): List<LocalScheduledMessage> = readAll().filter { it.userId == userId }
    @Synchronized fun get(id: String): LocalScheduledMessage? = readAll().firstOrNull { it.id == id }

    @Synchronized fun put(item: LocalScheduledMessage): Boolean {
        if (item.id.isBlank() || item.userId.isBlank() || item.chatId.isBlank() || item.text.isBlank()) return false
        val rows = readAll().filterNot { it.id == item.id }.toMutableList().apply { add(item) }
        if (rows.size > MAX_ITEMS) return false
        return writeAll(rows)
    }

    @Synchronized fun update(id: String, transform: (LocalScheduledMessage) -> LocalScheduledMessage): Boolean {
        val rows = readAll().toMutableList()
        val index = rows.indexOfFirst { it.id == id }
        if (index < 0) return false
        rows[index] = transform(rows[index])
        return writeAll(rows)
    }

    @Synchronized fun remove(id: String): Boolean = writeAll(readAll().filterNot { it.id == id })

    private fun readAll(): List<LocalScheduledMessage> {
        if (!file.exists()) { corrupt = false; return emptyList() }
        return runCatching {
            val packed = file.readBytes()
            require(packed.size in 29..(8 * 1024 * 1024))
            val iv = packed.copyOfRange(0, 12)
            val ciphertext = packed.copyOfRange(12, packed.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            val root = JSONObject(String(cipher.doFinal(ciphertext), Charsets.UTF_8))
            val array = root.optJSONArray("items") ?: error("Missing scheduled items array")
            require(array.length() <= MAX_ITEMS)
            val items = (0 until array.length()).map { i ->
                val row = array.optJSONObject(i) ?: error("Invalid scheduled item")
                val id = row.optString("id")
                val user = row.optString("user_id")
                val chat = row.optString("chat_id")
                val body = row.optString("text")
                val at = row.optLong("scheduled_at")
                val status = row.optString("status", "pending")
                require(id.matches(UUID_PATTERN) && user.matches(UUID_PATTERN) && chat.matches(UUID_PATTERN))
                require(body.isNotBlank() && body.length <= MAX_TEXT_LENGTH && at > 0L)
                require(status in ALLOWED_STATUSES)
                LocalScheduledMessage(id, user, chat, body, at, status, row.optString("last_error").takeIf { it.isNotBlank() && it != "null" }, row.optLong("created_at"))
            }
            require(items.map { it.id }.distinct().size == items.size)
            items
        }.onSuccess { corrupt = false }.getOrElse { corrupt = true; emptyList() }
    }

    private fun writeAll(items: List<LocalScheduledMessage>): Boolean {
        if (items.size > MAX_ITEMS || items.any { !it.id.matches(UUID_PATTERN) || !it.userId.matches(UUID_PATTERN) || !it.chatId.matches(UUID_PATTERN) || it.text.isBlank() || it.text.length > MAX_TEXT_LENGTH || it.status !in ALLOWED_STATUSES }) return false
        if (corrupt || (file.exists() && readAll().let { corrupt })) return false
        return runCatching {
        val array = JSONArray()
        items.take(500).forEach { item ->
            array.put(JSONObject().put("id", item.id).put("user_id", item.userId).put("chat_id", item.chatId)
                .put("text", item.text).put("scheduled_at", item.scheduledAtEpochMs).put("status", item.status)
                .put("last_error", item.lastError).put("created_at", item.createdAtEpochMs))
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(JSONObject().put("items", array).toString().toByteArray(Charsets.UTF_8))
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeBytes(cipher.iv + encrypted)
        if (file.exists() && !file.delete()) error("Cannot replace schedule store")
        if (!tmp.renameTo(file)) error("Cannot commit schedule store")
        corrupt = false
        true
        }.getOrDefault(false)
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }

    companion object {
        private const val MAX_ITEMS = 500
        private const val MAX_TEXT_LENGTH = 20_000
        private val UUID_PATTERN = Regex("[0-9a-fA-F-]{36}")
        private val ALLOWED_STATUSES = setOf("pending", "sent", "failed")
    }
}
