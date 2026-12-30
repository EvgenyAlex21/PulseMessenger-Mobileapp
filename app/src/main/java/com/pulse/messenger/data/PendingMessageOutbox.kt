package com.pulse.messenger.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class PendingAlbumUploadState(val uploadUrl: String, val confirmedOffset: Long)

/** Idempotent chat mutation waiting for connectivity. */
data class PendingChatMutation(
    val operationId: String,
    val kind: String, // edit, delete, reaction, pin, chat_settings, read_chat, delivered_chat
    val chatId: String,
    val messageId: String? = null,
    val text: String? = null,
    val emoji: String? = null,
    val desiredReactionState: Boolean? = null,
    val archived: Boolean? = null,
    val favorite: Boolean? = null,
    val folderName: String? = null,
    val pinned: Boolean? = null,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val attempts: Int = 0,
    val nextAttemptAtEpochMs: Long = 0L,
    val lastError: String? = null,
    val baseRevision: Long? = null,
    val payloadJson: String? = null,
    val serverRevision: Long? = null
)

/** Encrypted, account-scoped durable outbox for text and file messages. */
data class PendingTextMessage(
    val clientMessageId: String,
    val chatId: String,
    val text: String,
    val replyToServerId: String?,
    val createdAtEpochMs: Long,
    val topicId: String? = null,
    val threadRootId: String? = null,
    val attachmentName: String? = null,
    val attachmentMimeType: String? = null,
    val attachmentMessageType: String? = null,
    val attachmentSizeBytes: Long = 0L,
    /** Supabase TUS upload resource URL and last confirmed byte offset. */
    val resumableUploadUrl: String? = null,
    val resumableUploadOffset: Long = 0L,
    val albumUploadStates: Map<String, PendingAlbumUploadState> = emptyMap(),
    val viewOnce: Boolean = false,
    val attempts: Int = 0,
    val nextAttemptAtEpochMs: Long = 0L,
    val lastError: String? = null
)

/** Deterministic last-intent-wins coalescing for offline mutations. */
internal fun coalesceChatMutations(current: List<PendingChatMutation>, mutation: PendingChatMutation): List<PendingChatMutation> {
    require(mutation.kind in setOf("edit", "delete", "reaction", "pin", "chat_settings", "read_chat", "delivered_chat", "group_member_role", "group_member_remove", "group_rename", "group_permissions", "group_invite_revoke", "retention_policy"))
    if (mutation.kind == "chat_settings") return current.filterNot { it.kind == "chat_settings" && it.chatId == mutation.chatId } + mutation
    if (mutation.kind in setOf("read_chat", "delivered_chat")) return current.filterNot { it.kind == mutation.kind && it.chatId == mutation.chatId } + mutation
    if (mutation.kind == "pin") return current.filterNot { it.kind == "pin" && it.chatId == mutation.chatId && it.messageId == mutation.messageId } + mutation
    if (mutation.kind in setOf("group_member_role", "group_member_remove", "group_rename", "group_permissions", "group_invite_revoke", "retention_policy")) {
        fun operationTarget(item: PendingChatMutation): String = runCatching {
            val payload = org.json.JSONObject(item.payloadJson ?: "{}")
            when (item.kind) {
                "group_member_role", "group_member_remove" -> payload.optString("target_user_id")
                "group_invite_revoke" -> payload.optString("invite_id")
                "retention_policy" -> payload.optString("category", "all")
                else -> ""
            }
        }.getOrDefault("")
        val target = operationTarget(mutation)
        return current.filterNot { old ->
            if (old.chatId != mutation.chatId) false
            else if (old.kind == mutation.kind) operationTarget(old) == target
            else mutation.kind == "group_member_remove" && old.kind == "group_member_role" && operationTarget(old) == target
        } + mutation
    }
    require(!mutation.messageId.isNullOrBlank()) { "Для изменения сообщения нужен messageId." }
    if (mutation.kind == "delete") return current.filterNot { it.messageId == mutation.messageId } + mutation
    if (current.any { it.messageId == mutation.messageId && it.kind == "delete" }) return current
    val filtered = current.filterNot { it.messageId == mutation.messageId && it.kind == mutation.kind &&
        (mutation.kind != "reaction" || it.emoji == mutation.emoji) }
    return filtered + mutation
}

class PendingMessageOutbox(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("pulse_secure_outbox", Context.MODE_PRIVATE)
    private val alias = "pulse_messenger_outbox_key"

    @Synchronized
    fun enqueueMutation(userId: String, mutation: PendingChatMutation) {
        require(mutation.kind in setOf("edit", "delete", "reaction", "pin", "chat_settings", "read_chat", "delivered_chat", "group_member_role", "group_member_remove", "group_rename", "group_permissions", "group_invite_revoke", "retention_policy"))
        require(mutation.chatId.isNotBlank())
        if (mutation.kind in setOf("edit", "delete", "reaction", "pin")) require(!mutation.messageId.isNullOrBlank())
        val current = readMutations(userId)
        val next = coalesceChatMutations(current, mutation)
        if (next.size == current.size && next == current) return
        require(next.size <= 300) { "Очередь изменений переполнена." }
        writeMutations(userId, next)
    }

    /** Persist a per-account, per-chat draft encrypted at rest with Android Keystore AES-GCM. */
    @Synchronized
    fun saveDraft(userId: String, chatId: String, text: String) {
        require(userId.isNotBlank() && chatId.isNotBlank())
        val storageKey = draftStorageKey(userId, chatId)
        if (text.isBlank()) {
            check(prefs.edit().remove(storageKey).commit()) { "Не удалось очистить локальный черновик." }
            return
        }
        require(text.length <= 20_000) { "Черновик слишком большой." }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(draftAad(userId, chatId))
        val encrypted = cipher.doFinal(text.toByteArray(Charsets.UTF_8))
        val packed = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(encrypted, Base64.NO_WRAP)
        check(prefs.edit().putString(storageKey, packed).commit()) { "Не удалось сохранить локальный черновик." }
    }

    /** Returns null for a missing or undecryptable draft; never returns ciphertext as text. */
    @Synchronized
    fun loadDraft(userId: String, chatId: String): String? = runCatching {
        require(userId.isNotBlank() && chatId.isNotBlank())
        val packed = prefs.getString(draftStorageKey(userId, chatId), null) ?: return null
        val parts = packed.split(":", limit = 2)
        require(parts.size == 2)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)))
        cipher.updateAAD(draftAad(userId, chatId))
        String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), Charsets.UTF_8)
    }.getOrNull()

    @Synchronized
    fun deleteDraft(userId: String, chatId: String) {
        check(prefs.edit().remove(draftStorageKey(userId, chatId)).commit()) { "Не удалось удалить локальный черновик." }
    }

    @Synchronized
    fun pendingMutations(userId: String): List<PendingChatMutation> = readMutations(userId).sortedBy { it.createdAtEpochMs }

    @Synchronized
    fun removeMutation(userId: String, operationId: String) {
        writeMutations(userId, readMutations(userId).filterNot { it.operationId == operationId })
    }

    @Synchronized
    fun updateMutationBaseRevision(userId: String, operationId: String, revision: Long) {
        writeMutations(userId, readMutations(userId).map { item ->
            if (item.operationId == operationId && item.lastError?.startsWith("CONFLICT:") != true) item.copy(baseRevision = revision) else item
        })
    }

    @Synchronized
    fun markMutationConflict(userId: String, operationId: String, error: String) {
        val serverRevision = Regex("revision=(\\d+)").find(error)?.groupValues?.getOrNull(1)?.toLongOrNull()
        val frozen = readMutations(userId).map { item ->
            if (item.operationId == operationId) item.copy(lastError = error.take(1000), nextAttemptAtEpochMs = Long.MAX_VALUE, serverRevision = serverRevision) else item
        }
        writeMutations(userId, frozen)
    }

    @Synchronized
    fun mutationConflicts(userId: String): List<PendingChatMutation> =
        readMutations(userId).filter { it.lastError?.startsWith("CONFLICT:") == true }

    @Synchronized
    fun deferMutation(userId: String, operationId: String, error: String?) {
        val now = System.currentTimeMillis()
        writeMutations(userId, readMutations(userId).map { item ->
            if (item.operationId != operationId) item else {
                val attempts = item.attempts + 1
                val delay = (5_000L * (1L shl attempts.coerceAtMost(8))).coerceAtMost(15 * 60_000L)
                item.copy(attempts = attempts, nextAttemptAtEpochMs = now + delay, lastError = error?.take(240))
            }
        })
    }

    @Synchronized
    fun enqueue(userId: String, item: PendingTextMessage) {
        val items = read(userId).toMutableList()
        if (items.none { it.clientMessageId == item.clientMessageId }) {
            require(items.size < 100) { "Очередь отправки переполнена (максимум 100 сообщений)." }
            items += item
        }
        write(userId, items)
    }

    /** Copies an attachment into app-private storage and encrypts it with an Android Keystore AES-GCM key. */
    @Synchronized
    fun enqueueAttachment(userId: String, item: PendingTextMessage, bytes: ByteArray) {
        require(bytes.isNotEmpty()) { "Файл пустой." }
        require(bytes.size <= 30 * 1024 * 1024) { "Максимальный размер файла — 30 МБ." }
        val current = read(userId)
        val existing = current.firstOrNull { it.clientMessageId == item.clientMessageId }
        val target = attachmentFile(userId, item.clientMessageId)
        // Re-enqueueing the same operation must be harmless, including at the queue limit.
        if (existing != null && target.isFile && target.length() > 12L) return
        require(existing != null || current.size < 100) { "Очередь отправки переполнена (максимум 100 сообщений)." }
        val queuedBytes = current.sumOf { it.attachmentSizeBytes }
        val previousBytes = existing?.attachmentSizeBytes ?: 0L
        require(queuedBytes - previousBytes + bytes.size <= 100L * 1024L * 1024L) { "В очереди может находиться не более 100 МБ вложений." }
        val temporary = java.io.File(target.parentFile ?: appContext.filesDir, target.name + ".tmp")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(bytes)
        temporary.writeBytes(cipher.iv + encrypted)
        if (target.exists() && !target.delete()) {
            temporary.delete()
            throw IllegalStateException("Не удалось заменить локальную копию вложения.")
        }
        if (!temporary.renameTo(target)) {
            temporary.delete()
            throw IllegalStateException("Не удалось сохранить локальную копию вложения.")
        }
        try {
            enqueue(userId, item.copy(attachmentSizeBytes = bytes.size.toLong()))
        } catch (error: Exception) {
            target.delete()
            throw error
        }
    }

    @Synchronized
    fun readAttachment(userId: String, item: PendingTextMessage): ByteArray? = runCatching {
        val packed = attachmentFile(userId, item.clientMessageId).readBytes()
        require(packed.size > 12) { "Локальный файл очереди повреждён." }
        val iv = packed.copyOfRange(0, 12)
        val encrypted = packed.copyOfRange(12, packed.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        cipher.doFinal(encrypted)
    }.getOrNull()

    @Synchronized
    fun saveUploadState(userId: String, clientMessageId: String, uploadUrl: String?, offset: Long) {
        val next = read(userId).map { item ->
            if (item.clientMessageId == clientMessageId) item.copy(
                resumableUploadUrl = uploadUrl,
                resumableUploadOffset = offset.coerceAtLeast(0L)
            ) else item
        }
        write(userId, next)
    }

    @Synchronized
    fun saveAlbumUploadState(userId: String, clientMessageId: String, storagePath: String, uploadUrl: String?, offset: Long) {
        val next = read(userId).map { item ->
            if (item.clientMessageId != clientMessageId) item else {
                val states = item.albumUploadStates.toMutableMap()
                if (uploadUrl.isNullOrBlank()) states.remove(storagePath)
                else states[storagePath] = PendingAlbumUploadState(uploadUrl, offset.coerceAtLeast(0L))
                item.copy(albumUploadStates = states)
            }
        }
        write(userId, next)
    }

    @Synchronized
    fun pending(userId: String): List<PendingTextMessage> = read(userId)
        .sortedBy { it.createdAtEpochMs }

    @Synchronized
    fun remove(userId: String, clientMessageId: String) {
        write(userId, read(userId).filterNot { it.clientMessageId == clientMessageId })
        attachmentFile(userId, clientMessageId).delete()
    }

    @Synchronized
    fun defer(userId: String, clientMessageId: String, error: String?) {
        val now = System.currentTimeMillis()
        val next = read(userId).map { item ->
            if (item.clientMessageId != clientMessageId) item else {
                val attempts = item.attempts + 1
                val delayMs = (5_000L * (1L shl attempts.coerceAtMost(8))).coerceAtMost(15 * 60_000L)
                item.copy(attempts = attempts, nextAttemptAtEpochMs = now + delayMs, lastError = error?.take(240))
            }
        }
        write(userId, next)
    }

    @Synchronized
    fun clearUser(userId: String) {
        prefs.edit().remove(storageKey(userId)).remove(mutationStorageKey(userId)).apply()
        appContext.filesDir.listFiles()?.filter { it.name.startsWith("pulse_outbox_${safe(userId)}_") }?.forEach { it.delete() }
    }

    private fun read(userId: String): List<PendingTextMessage> = runCatching {
        val packed = prefs.getString(storageKey(userId), null) ?: return emptyList()
        val parts = packed.split(":", limit = 2)
        require(parts.size == 2)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)))
        val plain = cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP))
        val array = JSONArray(String(plain, Charsets.UTF_8))
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val albumStateJson = item.optJSONObject("albumUploadStates") ?: JSONObject()
            val albumStates = buildMap {
                val keys = albumStateJson.keys()
                while (keys.hasNext()) {
                    val path = keys.next()
                    val state = albumStateJson.optJSONObject(path) ?: continue
                    val url = state.optString("uploadUrl").takeIf { it.isNotBlank() && it != "null" } ?: continue
                    put(path, PendingAlbumUploadState(url, state.optLong("confirmedOffset").coerceAtLeast(0L)))
                }
            }
            PendingTextMessage(
                clientMessageId = item.optString("clientMessageId"),
                chatId = item.optString("chatId"),
                text = item.optString("text"),
                replyToServerId = item.optString("replyToServerId").takeIf { it.isNotBlank() && it != "null" },
                createdAtEpochMs = item.optLong("createdAtEpochMs"),
                topicId = item.optString("topicId").takeIf { it.isNotBlank() && it != "null" },
                threadRootId = item.optString("threadRootId").takeIf { it.isNotBlank() && it != "null" },
                attachmentName = item.optString("attachmentName").takeIf { it.isNotBlank() && it != "null" },
                attachmentMimeType = item.optString("attachmentMimeType").takeIf { it.isNotBlank() && it != "null" },
                attachmentMessageType = item.optString("attachmentMessageType").takeIf { it.isNotBlank() && it != "null" },
                attachmentSizeBytes = item.optLong("attachmentSizeBytes"),
                resumableUploadUrl = item.optString("resumableUploadUrl").takeIf { it.isNotBlank() && it != "null" },
                resumableUploadOffset = item.optLong("resumableUploadOffset"),
                viewOnce = item.optBoolean("viewOnce", false),
                albumUploadStates = albumStates,
                attempts = item.optInt("attempts"),
                nextAttemptAtEpochMs = item.optLong("nextAttemptAtEpochMs"),
                lastError = item.optString("lastError").takeIf { it.isNotBlank() && it != "null" }
            ).takeIf { it.clientMessageId.isNotBlank() && it.chatId.isNotBlank() }
        }
    }.getOrDefault(emptyList())

    private fun write(userId: String, items: List<PendingTextMessage>) {
        if (items.isEmpty()) {
            prefs.edit().remove(storageKey(userId)).apply()
            return
        }
        val array = JSONArray()
        items.forEach { item ->
            array.put(JSONObject()
                .put("clientMessageId", item.clientMessageId)
                .put("chatId", item.chatId)
                .put("text", item.text)
                .put("replyToServerId", item.replyToServerId)
                .put("createdAtEpochMs", item.createdAtEpochMs)
                .put("topicId", item.topicId)
                .put("threadRootId", item.threadRootId)
                .put("attachmentName", item.attachmentName)
                .put("attachmentMimeType", item.attachmentMimeType)
                .put("attachmentMessageType", item.attachmentMessageType)
                .put("attachmentSizeBytes", item.attachmentSizeBytes)
                .put("resumableUploadUrl", item.resumableUploadUrl)
                .put("resumableUploadOffset", item.resumableUploadOffset)
                .put("viewOnce", item.viewOnce)
                .put("albumUploadStates", JSONObject().apply {
                    item.albumUploadStates.forEach { (path, state) ->
                        put(path, JSONObject().put("uploadUrl", state.uploadUrl).put("confirmedOffset", state.confirmedOffset))
                    }
                })
                .put("attempts", item.attempts)
                .put("nextAttemptAtEpochMs", item.nextAttemptAtEpochMs)
                .put("lastError", item.lastError))
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(array.toString().toByteArray(Charsets.UTF_8))
        val packed = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(encrypted, Base64.NO_WRAP)
        check(prefs.edit().putString(storageKey(userId), packed).commit()) {
            "Не удалось сохранить очередь исходящих сообщений."
        }
    }


    private fun readMutations(userId: String): List<PendingChatMutation> = runCatching {
        val packed = prefs.getString(mutationStorageKey(userId), null) ?: return emptyList()
        val parts = packed.split(":", limit = 2)
        require(parts.size == 2)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)))
        val plain = cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP))
        val array = JSONArray(String(plain, Charsets.UTF_8))
        (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            PendingChatMutation(
                operationId = row.optString("operationId"), kind = row.optString("kind"),
                chatId = row.optString("chatId"), messageId = row.optString("messageId"),
                text = row.optString("text").takeUnless { it == "null" || it.isBlank() },
                emoji = row.optString("emoji").takeUnless { it == "null" || it.isBlank() },
                desiredReactionState = if (row.has("desiredReactionState") && !row.isNull("desiredReactionState")) row.optBoolean("desiredReactionState") else null,
                archived = if (row.has("archived") && !row.isNull("archived")) row.optBoolean("archived") else null,
                favorite = if (row.has("favorite") && !row.isNull("favorite")) row.optBoolean("favorite") else null,
                folderName = row.optString("folderName").takeUnless { it.isBlank() || it == "null" },
                pinned = if (row.has("pinned") && !row.isNull("pinned")) row.optBoolean("pinned") else null,
                createdAtEpochMs = row.optLong("createdAtEpochMs"), attempts = row.optInt("attempts"),
                nextAttemptAtEpochMs = row.optLong("nextAttemptAtEpochMs"),
                lastError = row.optString("lastError").takeUnless { it == "null" || it.isBlank() },
                baseRevision = if (row.isNull("baseRevision")) null else row.optLong("baseRevision"),
                payloadJson = row.optString("payloadJson").takeUnless { it.isBlank() || it == "null" },
                serverRevision = if (row.isNull("serverRevision")) null else row.optLong("serverRevision")
            ).takeIf { it.operationId.isNotBlank() && it.kind in setOf("edit", "delete", "reaction", "pin", "chat_settings", "read_chat", "delivered_chat", "group_member_role", "group_member_remove", "group_rename", "group_permissions", "group_invite_revoke", "retention_policy") && it.chatId.isNotBlank() && (it.kind in setOf("chat_settings", "read_chat", "delivered_chat", "group_member_role", "group_member_remove", "group_rename", "group_permissions", "group_invite_revoke", "retention_policy") || !it.messageId.isNullOrBlank()) }
        }
    }.getOrDefault(emptyList())

    private fun writeMutations(userId: String, items: List<PendingChatMutation>) {
        if (items.isEmpty()) { prefs.edit().remove(mutationStorageKey(userId)).commit(); return }
        val array = JSONArray()
        items.forEach { item -> array.put(JSONObject()
            .put("operationId", item.operationId).put("kind", item.kind)
            .put("chatId", item.chatId).put("messageId", item.messageId)
            .put("text", item.text).put("emoji", item.emoji)
            .put("desiredReactionState", item.desiredReactionState)
            .put("archived", item.archived).put("favorite", item.favorite).put("folderName", item.folderName).put("pinned", item.pinned)
            .put("createdAtEpochMs", item.createdAtEpochMs).put("attempts", item.attempts)
            .put("nextAttemptAtEpochMs", item.nextAttemptAtEpochMs).put("lastError", item.lastError)
            .put("baseRevision", item.baseRevision ?: JSONObject.NULL).put("payloadJson", item.payloadJson ?: JSONObject.NULL)
            .put("serverRevision", item.serverRevision ?: JSONObject.NULL)) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val packed = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(cipher.doFinal(array.toString().toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        check(prefs.edit().putString(mutationStorageKey(userId), packed).commit()) { "Не удалось сохранить очередь изменений." }
    }

    private fun storageKey(userId: String) = "pending_${userId}"
    private fun mutationStorageKey(userId: String) = "mutations_${userId}"
    private fun draftStorageKey(userId: String, chatId: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest("$userId|$chatId".toByteArray(Charsets.UTF_8))
        return "draft_" + Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }
    private fun draftAad(userId: String, chatId: String) = "pulse-draft-v1|$userId|$chatId".toByteArray(Charsets.UTF_8)
    private fun safe(value: String) = value.replace(Regex("[^A-Za-z0-9_-]"), "_")
    private fun attachmentFile(userId: String, clientMessageId: String) =
        java.io.File(appContext.filesDir, "pulse_outbox_${safe(userId)}_${safe(clientMessageId)}.bin")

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
}
