package com.pulse.messenger.data

import android.content.Context
import android.util.AtomicFile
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

data class DeviceDraftSyncItem(val chatId: String, val text: String)
data class DeviceDraftSyncMergeResult(val imported: Int, val unchanged: Int, val conflicts: Int)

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
    val hidden: Boolean? = null,
    val hideNotificationContent: Boolean? = null,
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
    private val ATTACHMENT_MAGIC = byteArrayOf(0x50, 0x42, 0x4f, 0x32) // PBO2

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
            check(prefs.edit().remove(storageKey).remove(legacyDraftStorageKey(userId, chatId)).commit()) { "Не удалось очистить локальный черновик." }
            updateDraftIndex(userId, chatId, add = false)
            return
        }
        require(text.length <= 20_000) { "Черновик слишком большой." }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(draftAad(userId, chatId))
        val plaintext = text.toByteArray(Charsets.UTF_8)
        var encrypted: ByteArray? = null
        try {
            encrypted = cipher.doFinal(plaintext)
            val packed = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
                Base64.encodeToString(encrypted, Base64.NO_WRAP)
            check(prefs.edit().putString(storageKey, packed).commit()) { "Не удалось сохранить локальный черновик." }
            updateDraftIndex(userId, chatId, add = true)
        } finally {
            plaintext.fill(0)
            encrypted?.fill(0)
        }
    }

    /** Returns null for a missing or undecryptable draft; never returns ciphertext as text. */
    @Synchronized
    fun loadDraft(userId: String, chatId: String): String? = runCatching {
        require(userId.isNotBlank() && chatId.isNotBlank())
        val currentKey = draftStorageKey(userId, chatId)
        val currentPacked = prefs.getString(currentKey, null)
        val usedLegacyKey = currentPacked == null
        val packed = currentPacked ?: prefs.getString(legacyDraftStorageKey(userId, chatId), null) ?: return null
        val parts = packed.split(":", limit = 2)
        require(parts.size == 2)
        val ivBytes = Base64.decode(parts[0], Base64.NO_WRAP)
        val encryptedBytes = Base64.decode(parts[1], Base64.NO_WRAP)
        var plaintext: ByteArray? = null
        try {
            require(ivBytes.size == 12 && encryptedBytes.size >= 16)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, ivBytes))
            cipher.updateAAD(draftAad(userId, chatId))
            val clearBytes = cipher.doFinal(encryptedBytes)
            plaintext = clearBytes
            val draft = String(clearBytes, Charsets.UTF_8)
            if (usedLegacyKey) {
                saveDraft(userId, chatId, draft)
                check(prefs.edit().remove(legacyDraftStorageKey(userId, chatId)).commit()) { "Не удалось обновить локальный черновик." }
            }
            draft
        } finally {
            ivBytes.fill(0)
            encryptedBytes.fill(0)
            plaintext?.fill(0)
        }
    }.getOrNull()

    @Synchronized
    fun deleteDraft(userId: String, chatId: String) {
        check(prefs.edit().remove(draftStorageKey(userId, chatId)).remove(legacyDraftStorageKey(userId, chatId)).commit()) { "Не удалось удалить локальный черновик." }
        updateDraftIndex(userId, chatId, add = false)
    }

    /** Export only decryptable drafts. The caller must encrypt the returned snapshot for its target device. */
    @Synchronized
    fun exportDraftsForDeviceSync(userId: String): List<DeviceDraftSyncItem> {
        val ids = prefs.getStringSet(draftIndexKey(userId), emptySet()).orEmpty().toList().take(500)
        return ids.mapNotNull { chatId ->
            val text = loadDraft(userId, chatId) ?: return@mapNotNull null
            if (text.isBlank()) null else DeviceDraftSyncItem(chatId, text)
        }
    }

    /** Merge is intentionally non-destructive: an existing different local draft is a conflict, not overwritten. */
    @Synchronized
    fun mergeDeviceDrafts(userId: String, incoming: List<DeviceDraftSyncItem>): DeviceDraftSyncMergeResult {
        require(incoming.size <= 500) { "Слишком много черновиков в пакете синхронизации." }
        var imported = 0
        var unchanged = 0
        var conflicts = 0
        incoming.forEach { item ->
            require(item.chatId.matches(Regex("^[0-9a-fA-F-]{36}$")) && item.text.length <= 20_000) { "Некорректный черновик в пакете синхронизации." }
            val current = loadDraft(userId, item.chatId)
            when {
                current == null || current.isBlank() -> { saveDraft(userId, item.chatId, item.text); imported++ }
                current == item.text -> unchanged++
                else -> conflicts++
            }
        }
        return DeviceDraftSyncMergeResult(imported, unchanged, conflicts)
    }

    /** True when ciphertext/metadata failed authentication or could not be decoded. Data is retained. */
    @Synchronized
    fun hasCorruptStorage(userId: String): Boolean =
        prefs.getBoolean(corruptStorageKey(userId, "pending"), false) ||
            prefs.getBoolean(corruptStorageKey(userId, "mutations"), false) ||
            prefs.getBoolean(corruptStorageKey(userId, "attachments"), false)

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
        check(!prefs.getBoolean(corruptStorageKey(userId, "attachments"), false)) {
            "Зашифрованные вложения очереди повреждены. Новые файлы не будут сохранять поверх них."
        }
        val current = read(userId)
        val existing = current.firstOrNull { it.clientMessageId == item.clientMessageId }
        val target = attachmentFile(userId, item.clientMessageId)
        // Re-enqueueing the same operation must be harmless, including at the queue limit.
        if (existing != null && target.isFile && target.length() > 12L) return
        require(existing != null || current.size < 100) { "Очередь отправки переполнена (максимум 100 сообщений)." }
        val queuedBytes = current.sumOf { it.attachmentSizeBytes }
        val previousBytes = existing?.attachmentSizeBytes ?: 0L
        require(queuedBytes - previousBytes + bytes.size <= 100L * 1024L * 1024L) { "В очереди может находиться не более 100 МБ вложений." }
        persistAttachment(userId, item.clientMessageId, bytes)
        try {
            enqueue(userId, item.copy(attachmentSizeBytes = bytes.size.toLong()))
        } catch (error: Exception) {
            target.delete()
            throw error
        }
    }

    @Synchronized
    fun readAttachment(userId: String, item: PendingTextMessage): ByteArray? {
        var packedToClear: ByteArray? = null
        var ivToClear: ByteArray? = null
        var encryptedToClear: ByteArray? = null
        var plaintextToClear: ByteArray? = null
        return try {
            check(!prefs.getBoolean(corruptStorageKey(userId, "attachments"), false)) { "Зашифрованные вложения очереди повреждены." }
            val packed = AtomicFile(attachmentFile(userId, item.clientMessageId)).openRead().use { it.readBytes() }
            packedToClear = packed
            val hasMagic = packed.size > ATTACHMENT_MAGIC.size + 12 &&
                ATTACHMENT_MAGIC.indices.all { packed[it] == ATTACHMENT_MAGIC[it] }
            val ivOffset = if (hasMagic) ATTACHMENT_MAGIC.size else 0
            require(packed.size > ivOffset + 12 + 16) { "Локальный файл очереди повреждён." }
            val iv = packed.copyOfRange(ivOffset, ivOffset + 12)
            ivToClear = iv
            val encrypted = packed.copyOfRange(ivOffset + 12, packed.size)
            encryptedToClear = encrypted
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            if (hasMagic) cipher.updateAAD(attachmentAad(userId, item.clientMessageId))
            val plain = cipher.doFinal(encrypted)
            plaintextToClear = plain
            require(item.attachmentSizeBytes <= 0L || plain.size.toLong() == item.attachmentSizeBytes) {
                "Размер локального вложения не совпадает с записью очереди."
            }
            // Legacy files are rewritten only after GCM authentication and size validation.
            if (!hasMagic) persistAttachment(userId, item.clientMessageId, plain)
            plaintextToClear = null // ownership of returned bytes transfers to the caller
            plain
        } catch (_: Exception) {
            markCorrupt(userId, "attachments")
            null
        } finally {
            packedToClear?.fill(0)
            ivToClear?.fill(0)
            encryptedToClear?.fill(0)
            plaintextToClear?.fill(0)
        }
    }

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
        AtomicFile(attachmentFile(userId, clientMessageId)).delete()
    }

    @Synchronized
    fun blockForE2E(userId: String, clientMessageId: String) {
        write(userId, read(userId).map { item ->
            if (item.clientMessageId == clientMessageId) item.copy(
                nextAttemptAtEpochMs = Long.MAX_VALUE,
                lastError = "E2E_BLOCKED: отправка приостановлена: чат использует MLS, а этот клиент не умеет шифровать сообщения."
            ) else item
        })
    }

    /** Explicit user-consented downgrade only. Never called automatically by a worker. */
    @Synchronized
    fun releaseE2EBlock(userId: String, clientMessageId: String) {
        write(userId, read(userId).map { item ->
            if (item.clientMessageId == clientMessageId && item.lastError?.startsWith("E2E_BLOCKED:") == true) item.copy(
                nextAttemptAtEpochMs = 0L,
                lastError = null
            ) else item
        })
    }

    @Synchronized
    fun blockMutationForE2E(userId: String, operationId: String) {
        writeMutations(userId, readMutations(userId).map { item ->
            if (item.operationId == operationId) item.copy(
                nextAttemptAtEpochMs = Long.MAX_VALUE,
                lastError = "E2E_BLOCKED: изменение сообщения приостановлено до поддержки MLS-клиента."
            ) else item
        })
    }

    /** Explicit user-consented downgrade only. Never called automatically by a worker. */
    @Synchronized
    fun releaseMutationE2EBlock(userId: String, operationId: String) {
        writeMutations(userId, readMutations(userId).map { item ->
            if (item.operationId == operationId && item.lastError?.startsWith("E2E_BLOCKED:") == true) item.copy(
                nextAttemptAtEpochMs = 0L,
                lastError = null
            ) else item
        })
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
        val editor = prefs.edit()
            .remove(storageKey(userId))
            .remove(mutationStorageKey(userId))
            .remove(corruptStorageKey(userId, "pending"))
            .remove(corruptStorageKey(userId, "mutations"))
            .remove(corruptStorageKey(userId, "attachments"))
        prefs.all.keys.filter { it.startsWith("draft_${safeDigest(userId)}_") }.forEach(editor::remove)
        check(editor.commit()) { "Не удалось очистить локальную очередь аккаунта." }
        appContext.filesDir.listFiles()?.filter { it.name.startsWith("pulse_outbox_${safe(userId)}_") }?.forEach { file ->
            if (file.extension == "bin") AtomicFile(file).delete() else file.delete()
        }
    }

    private fun read(userId: String): List<PendingTextMessage> {
        val packed = prefs.getString(storageKey(userId), null) ?: return emptyList()
        return runCatching {
        check(!prefs.getBoolean(corruptStorageKey(userId, "pending"), false)) { "Очередь сообщений повреждена и сохранена для диагностики." }
        val decrypted = decryptEnvelope(userId, "pending", packed)
        try {
        val array = JSONArray(String(decrypted.first, Charsets.UTF_8))
        val parsed = (0 until array.length()).mapNotNull { index ->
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
        if (decrypted.second) write(userId, parsed)
        parsed
        } finally {
            decrypted.first.fill(0)
        }
        }.getOrElse {
            markCorrupt(userId, "pending")
            emptyList()
        }
    }

    private fun write(userId: String, items: List<PendingTextMessage>) {
        check(!prefs.getBoolean(corruptStorageKey(userId, "pending"), false)) {
            "Очередь сообщений повреждена. Новые записи не будут сохранять поверх неё. Очистите локальные данные очереди после проверки."
        }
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
        val packed = encryptEnvelope(userId, "pending", array.toString().toByteArray(Charsets.UTF_8))
        check(prefs.edit().putString(storageKey(userId), packed).commit()) {
            "Не удалось сохранить очередь исходящих сообщений."
        }
    }


    private fun readMutations(userId: String): List<PendingChatMutation> {
        val packed = prefs.getString(mutationStorageKey(userId), null) ?: return emptyList()
        return runCatching {
        check(!prefs.getBoolean(corruptStorageKey(userId, "mutations"), false)) { "Очередь изменений повреждена." }
        val decrypted = decryptEnvelope(userId, "mutations", packed)
        try {
        val array = JSONArray(String(decrypted.first, Charsets.UTF_8))
        val parsed = (0 until array.length()).mapNotNull { i ->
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
                hidden = if (row.has("hidden") && !row.isNull("hidden")) row.optBoolean("hidden") else null,
                hideNotificationContent = if (row.has("hideNotificationContent") && !row.isNull("hideNotificationContent")) row.optBoolean("hideNotificationContent") else null,
                createdAtEpochMs = row.optLong("createdAtEpochMs"), attempts = row.optInt("attempts"),
                nextAttemptAtEpochMs = row.optLong("nextAttemptAtEpochMs"),
                lastError = row.optString("lastError").takeUnless { it == "null" || it.isBlank() },
                baseRevision = if (row.isNull("baseRevision")) null else row.optLong("baseRevision"),
                payloadJson = row.optString("payloadJson").takeUnless { it.isBlank() || it == "null" },
                serverRevision = if (row.isNull("serverRevision")) null else row.optLong("serverRevision")
            ).takeIf { it.operationId.isNotBlank() && it.kind in setOf("edit", "delete", "reaction", "pin", "chat_settings", "read_chat", "delivered_chat", "group_member_role", "group_member_remove", "group_rename", "group_permissions", "group_invite_revoke", "retention_policy") && it.chatId.isNotBlank() && (it.kind in setOf("chat_settings", "read_chat", "delivered_chat", "group_member_role", "group_member_remove", "group_rename", "group_permissions", "group_invite_revoke", "retention_policy") || !it.messageId.isNullOrBlank()) }
        }
        if (decrypted.second) writeMutations(userId, parsed)
        parsed
        } finally {
            decrypted.first.fill(0)
        }
        }.getOrElse {
            markCorrupt(userId, "mutations")
            emptyList()
        }
    }

    private fun writeMutations(userId: String, items: List<PendingChatMutation>) {
        check(!prefs.getBoolean(corruptStorageKey(userId, "mutations"), false)) {
            "Очередь изменений повреждена. Новые записи не будут сохранять поверх неё."
        }
        if (items.isEmpty()) { prefs.edit().remove(mutationStorageKey(userId)).commit(); return }
        val array = JSONArray()
        items.forEach { item -> array.put(JSONObject()
            .put("operationId", item.operationId).put("kind", item.kind)
            .put("chatId", item.chatId).put("messageId", item.messageId)
            .put("text", item.text).put("emoji", item.emoji)
            .put("desiredReactionState", item.desiredReactionState)
            .put("archived", item.archived).put("favorite", item.favorite).put("folderName", item.folderName).put("pinned", item.pinned)
            .put("hidden", item.hidden).put("hideNotificationContent", item.hideNotificationContent)
            .put("createdAtEpochMs", item.createdAtEpochMs).put("attempts", item.attempts)
            .put("nextAttemptAtEpochMs", item.nextAttemptAtEpochMs).put("lastError", item.lastError)
            .put("baseRevision", item.baseRevision ?: JSONObject.NULL).put("payloadJson", item.payloadJson ?: JSONObject.NULL)
            .put("serverRevision", item.serverRevision ?: JSONObject.NULL)) }
        val packed = encryptEnvelope(userId, "mutations", array.toString().toByteArray(Charsets.UTF_8))
        check(prefs.edit().putString(mutationStorageKey(userId), packed).commit()) { "Не удалось сохранить очередь изменений." }
    }

    /** Versioned account/purpose-bound AES-GCM envelope. Legacy v1 is read once and migrated. */
    private fun encryptEnvelope(userId: String, purpose: String, plaintext: ByteArray): String {
        require(userId.isNotBlank())
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(envelopeAad(userId, purpose))
        val encrypted = cipher.doFinal(plaintext)
        return try {
            "v2:" + Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
                Base64.encodeToString(encrypted, Base64.NO_WRAP)
        } finally {
            encrypted.fill(0)
            plaintext.fill(0)
        }
    }

    /** Pair is plaintext and a flag indicating that the legacy no-AAD format was decoded. */
    private fun decryptEnvelope(userId: String, purpose: String, packed: String): Pair<ByteArray, Boolean> {
        val parts = packed.split(":", limit = 3)
        val isV2 = parts.size == 3 && parts[0] == "v2"
        require((isV2 && parts[1].isNotBlank() && parts[2].isNotBlank()) || (!isV2 && parts.size == 2))
        val ivPart = if (isV2) parts[1] else parts[0]
        val encryptedPart = if (isV2) parts[2] else parts[1]
        val iv = Base64.decode(ivPart, Base64.NO_WRAP)
        val encrypted = Base64.decode(encryptedPart, Base64.NO_WRAP)
        return try {
            require(iv.size == 12 && encrypted.size >= 16) { "Неверная длина зашифрованного конверта." }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            if (isV2) cipher.updateAAD(envelopeAad(userId, purpose))
            cipher.doFinal(encrypted) to !isV2
        } finally {
            iv.fill(0)
            encrypted.fill(0)
        }
    }

    private fun envelopeAad(userId: String, purpose: String) =
        "pulse-outbox-v2|$userId|$purpose".toByteArray(Charsets.UTF_8)

    private fun attachmentAad(userId: String, clientMessageId: String) =
        "pulse-outbox-attachment-v2|$userId|$clientMessageId".toByteArray(Charsets.UTF_8)

    private fun persistAttachment(userId: String, clientMessageId: String, plaintext: ByteArray) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(attachmentAad(userId, clientMessageId))
        val encrypted = cipher.doFinal(plaintext)
        val packed = ATTACHMENT_MAGIC + cipher.iv + encrypted
        val target = attachmentFile(userId, clientMessageId)
        val atomic = AtomicFile(target)
        var stream: java.io.FileOutputStream? = null
        try {
            stream = atomic.startWrite()
            stream.write(packed)
            stream.fd.sync()
            atomic.finishWrite(stream)
        } catch (error: Exception) {
            stream?.let { atomic.failWrite(it) }
            throw error
        } finally {
            packed.fill(0)
            encrypted.fill(0)
        }
    }

    private fun markCorrupt(userId: String, purpose: String) {
        prefs.edit().putBoolean(corruptStorageKey(userId, purpose), true).commit()
    }

    private fun corruptStorageKey(userId: String, purpose: String) = "corrupt_${purpose}_${safe(userId)}"
    private fun storageKey(userId: String) = "pending_${userId}"
    private fun mutationStorageKey(userId: String) = "mutations_${userId}"
    private fun draftStorageKey(userId: String, chatId: String) = "draft_${safeDigest(userId)}_${safeDigest(chatId)}"
    private fun draftIndexKey(userId: String) = "draft_index_${safeDigest(userId)}"
    private fun updateDraftIndex(userId: String, chatId: String, add: Boolean) {
        val key = draftIndexKey(userId)
        val values = prefs.getStringSet(key, emptySet()).orEmpty().toMutableSet()
        if (add) values.add(chatId) else values.remove(chatId)
        check(prefs.edit().putStringSet(key, values).commit()) { "Не удалось обновить индекс локальных черновиков." }
    }
    private fun legacyDraftStorageKey(userId: String, chatId: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest("$userId|$chatId".toByteArray(Charsets.UTF_8))
        return "draft_" + Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }
    private fun draftAad(userId: String, chatId: String) = "pulse-draft-v1|$userId|$chatId".toByteArray(Charsets.UTF_8)
    private fun safeDigest(value: String) = Base64.encodeToString(
        java.security.MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)),
        Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
    ).take(32)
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
