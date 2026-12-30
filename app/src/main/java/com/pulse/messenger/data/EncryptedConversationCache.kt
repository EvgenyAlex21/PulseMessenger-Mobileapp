package com.pulse.messenger.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Device-local encrypted cache for the inbox and message history. The AES key is generated in
 * Android Keystore and is intentionally device-bound: it is NOT reused as a cross-device key.
 * Only cached metadata/text is stored here; media stays in the independently managed media cache.
 */
class EncryptedConversationCache(context: Context) {
    private val app = context.applicationContext
    private val root = File(app.noBackupFilesDir, "pulse_conversation_cache").apply { mkdirs() }
    private val alias = "pulse_conversation_cache_v1"

    @Synchronized fun saveInbox(userId: String, chats: List<ChatUi>) {
        require(userId.isNotBlank())
        val json = JSONArray()
        chats.take(MAX_CHATS).forEach { chat ->
            json.put(JSONObject()
                .put("id", chat.id).put("title", chat.title).put("initials", chat.initials)
                .put("subtitle", chat.subtitle).put("lastMessage", chat.lastMessage).put("time", chat.time)
                .put("unread", chat.unread).put("online", chat.online).put("pinned", chat.pinned)
                .put("muted", chat.muted).put("archived", chat.archived).put("favorite", chat.favorite)
                .put("folderName", chat.folderName ?: JSONObject.NULL).put("kind", chat.kind.name)
                .put("otherUserId", chat.otherUserId ?: JSONObject.NULL)
                .put("isBackupArchive", chat.isBackupArchive).put("syncRevision", chat.syncRevision))
        }
        write("inbox_${safe(userId)}", aad(userId, "inbox"), json.toString())
    }

    @Synchronized fun loadInbox(userId: String): List<ChatUi> = runCatching {
        val raw = read("inbox_${safe(userId)}", aad(userId, "inbox")) ?: return emptyList()
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            val id = row.optString("id")
            if (id.isBlank()) return@mapNotNull null
            ChatUi(
                id = id, title = row.optString("title"), initials = row.optString("initials"),
                subtitle = row.optString("subtitle"), lastMessage = row.optString("lastMessage"),
                time = row.optString("time"), unread = row.optInt("unread"), online = row.optBoolean("online"),
                pinned = row.optBoolean("pinned"), muted = row.optBoolean("muted"), archived = row.optBoolean("archived"),
                favorite = row.optBoolean("favorite"), folderName = row.optString("folderName").takeUnless { it.isBlank() || it == "null" },
                kind = runCatching { ChatKind.valueOf(row.optString("kind")) }.getOrDefault(ChatKind.PERSONAL),
                otherUserId = row.optString("otherUserId").takeUnless { it.isBlank() || it == "null" },
                isBackupArchive = row.optBoolean("isBackupArchive"), syncRevision = row.optLong("syncRevision"),
                messages = loadMessages(userId, id)
            )
        }
    }.getOrDefault(emptyList())

    @Synchronized fun loadMessages(userId: String, chatId: String): List<MessageUi> = runCatching {
        val raw = read(messageFileKey(userId, chatId), aad(userId, chatId)) ?: return emptyList()
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { i -> array.optJSONObject(i)?.toMessageUi() }
    }.getOrDefault(emptyList())

    /** Merge by stable server/client identity. Confirmed server state wins over queued local state. */
    @Synchronized fun mergeMessages(userId: String, chatId: String, incoming: List<MessageUi>): List<MessageUi> {
        val current = loadMessages(userId, chatId)
        val map = LinkedHashMap<String, MessageUi>()
        (current + incoming).forEach { candidate ->
            val key = candidate.serverId?.let { "s:$it" }
                ?: candidate.clientMessageId?.let { "c:$it" }
                ?: "l:${candidate.id}"
            val prior = map[key]
            map[key] = when {
                prior == null -> candidate
                candidate.serverId != null && prior.serverId == null -> candidate
                candidate.serverId == null && prior.serverId != null -> prior
                candidate.revision > prior.revision -> candidate
                candidate.revision < prior.revision -> prior
                candidate.edited && !prior.edited -> candidate
                candidate.deleted && !prior.deleted -> candidate
                candidate.createdAt.orEmpty() >= prior.createdAt.orEmpty() -> candidate
                else -> prior
            }
        }
        val merged = map.values.sortedWith(compareBy<MessageUi> { it.createdAt ?: "" }.thenBy { it.id }).takeLast(MAX_MESSAGES)
        write(messageFileKey(userId, chatId), aad(userId, chatId), JSONArray().apply {
            merged.forEach { put(it.toJson()) }
        }.toString())
        return merged
    }

    @Synchronized fun hydrateChats(userId: String, chats: List<ChatUi>): List<ChatUi> = chats.map { chat ->
        val cached = loadMessages(userId, chat.id)
        chat.copy(messages = mergeForDisplay(cached, chat.messages))
    }

    @Synchronized fun clearUser(userId: String) {
        root.listFiles()?.filter { it.name.startsWith("${safe(userId)}_") || it.name == "inbox_${safe(userId)}.bin" }?.forEach { it.delete() }
    }

    private fun mergeForDisplay(cached: List<MessageUi>, remote: List<MessageUi>): List<MessageUi> {
        if (cached.isEmpty()) return remote
        val byKey = LinkedHashMap<String, MessageUi>()
        (cached + remote).forEach { m ->
            val key = m.serverId?.let { "s:$it" } ?: m.clientMessageId?.let { "c:$it" } ?: "l:${m.id}"
            val old = byKey[key]
            byKey[key] = when {
                old == null -> m
                m.serverId != null && old.serverId == null -> m
                m.revision > old.revision -> m
                m.revision < old.revision -> old
                m.edited && !old.edited -> m
                m.deleted && !old.deleted -> m
                else -> m
            }
        }
        return byKey.values.sortedWith(compareBy<MessageUi> { it.createdAt ?: "" }.thenBy { it.id }).takeLast(MAX_MESSAGES)
    }

    private fun write(name: String, aad: ByteArray, plaintext: String) {
        require(plaintext.toByteArray(Charsets.UTF_8).size <= MAX_FILE_BYTES) { "Локальная история превышает лимит кэша." }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(aad)
        val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val packed = ByteArray(1 + cipher.iv.size + encrypted.size)
        packed[0] = 1
        System.arraycopy(cipher.iv, 0, packed, 1, cipher.iv.size)
        System.arraycopy(encrypted, 0, packed, 1 + cipher.iv.size, encrypted.size)
        val atomic = AtomicFile(file(name))
        var stream: java.io.FileOutputStream? = null
        try {
            stream = atomic.startWrite()
            stream.write(packed)
            stream.fd.sync()
            atomic.finishWrite(stream)
        } catch (error: Exception) {
            stream?.let { atomic.failWrite(it) }
            throw error
        } finally { packed.fill(0); encrypted.fill(0) }
    }

    private fun read(name: String, aad: ByteArray): String? {
        val target = file(name)
        if (!target.exists()) return null
        val packed = AtomicFile(target).openRead().use { it.readBytes() }
        require(packed.size in (1 + 12 + 16)..MAX_FILE_BYTES && packed[0].toInt() == 1) { "Повреждён локальный кэш истории." }
        val nonce = packed.copyOfRange(1, 13)
        val ciphertext = packed.copyOfRange(13, packed.size)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, nonce))
            cipher.updateAAD(aad)
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } finally { packed.fill(0); ciphertext.fill(0); nonce.fill(0) }
    }

    private fun file(name: String) = File(root, "${name}.bin")
    private fun safe(value: String) = Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(value.toByteArray()), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING).take(32)
    private fun messageFileKey(userId: String, chatId: String) = "${safe(userId)}_chat_${safe(chatId)}"
    private fun aad(userId: String, scope: String) = "pulse-local-history-v1|$userId|$scope".toByteArray(Charsets.UTF_8)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build())
            generateKey()
        }
    }

    private fun MessageUi.toJson() = JSONObject().apply {
        put("id", id); put("text", text); put("time", time); put("isMine", isMine); put("read", read)
        put("deliveryStatus", deliveryStatus.name); put("messageType", messageType)
        put("serverId", serverId ?: JSONObject.NULL); put("clientMessageId", clientMessageId ?: JSONObject.NULL)
        put("viewOnce", viewOnce); put("revision", revision); put("archivedSenderName", archivedSenderName ?: JSONObject.NULL)
        put("topicId", topicId ?: JSONObject.NULL); put("threadRootId", threadRootId ?: JSONObject.NULL)
        put("replyToServerId", replyToServerId ?: JSONObject.NULL); put("replyPreview", replyPreview ?: JSONObject.NULL)
        put("replyAuthorName", replyAuthorName ?: JSONObject.NULL); put("edited", edited); put("deleted", deleted); put("pinned", pinned)
        put("createdAt", createdAt ?: JSONObject.NULL); put("locationLatitude", locationLatitude ?: JSONObject.NULL)
        put("locationLongitude", locationLongitude ?: JSONObject.NULL); put("locationAccuracyMeters", locationAccuracyMeters ?: JSONObject.NULL)
        put("locationLabel", locationLabel ?: JSONObject.NULL); put("stickerId", stickerId ?: JSONObject.NULL)
        put("reactions", JSONArray().apply { reactions.forEach { r -> put(JSONObject().put("emoji", r.emoji).put("count", r.count).put("reactedByMe", r.reactedByMe)) } })
        val media = if (attachments.isNotEmpty()) attachments else listOfNotNull(attachment)
        put("attachments", JSONArray().apply { media.forEach { a -> put(JSONObject().put("id", a.id).put("storagePath", a.storagePath).put("fileName", a.fileName).put("mimeType", a.mimeType).put("sizeBytes", a.sizeBytes)) } })
    }

    private fun JSONObject.toMessageUi(): MessageUi? {
        val mediaArray = optJSONArray("attachments") ?: JSONArray()
        val media = (0 until mediaArray.length()).mapNotNull { i ->
            val a = mediaArray.optJSONObject(i) ?: return@mapNotNull null
            AttachmentUi(a.optString("id"), a.optString("storagePath"), a.optString("fileName"), a.optString("mimeType"), a.optLong("sizeBytes"))
        }
        val reactionArray = optJSONArray("reactions") ?: JSONArray()
        val reactions = (0 until reactionArray.length()).mapNotNull { i ->
            val r = reactionArray.optJSONObject(i) ?: return@mapNotNull null
            MessageReaction(r.optString("emoji"), r.optInt("count"), r.optBoolean("reactedByMe"))
        }
        return MessageUi(
            id = optLong("id"), text = optString("text"), time = optString("time"), isMine = optBoolean("isMine"),
            read = optBoolean("read"), deliveryStatus = runCatching { DeliveryStatus.valueOf(optString("deliveryStatus")) }.getOrDefault(DeliveryStatus.SENT),
            messageType = optString("messageType", "text"), attachment = media.firstOrNull(), attachments = media,
            serverId = optString("serverId").takeUnless { it.isBlank() || it == "null" },
            clientMessageId = optString("clientMessageId").takeUnless { it.isBlank() || it == "null" },
            topicId = optString("topicId").takeUnless { it.isBlank() || it == "null" },
            threadRootId = optString("threadRootId").takeUnless { it.isBlank() || it == "null" },
            replyToServerId = optString("replyToServerId").takeUnless { it.isBlank() || it == "null" },
            replyPreview = optString("replyPreview").takeUnless { it.isBlank() || it == "null" },
            replyAuthorName = optString("replyAuthorName").takeUnless { it.isBlank() || it == "null" },
            edited = optBoolean("edited"), deleted = optBoolean("deleted"), pinned = optBoolean("pinned"),
            reactions = reactions, createdAt = optString("createdAt").takeUnless { it.isBlank() || it == "null" },
            locationLatitude = if (isNull("locationLatitude")) null else optDouble("locationLatitude"),
            locationLongitude = if (isNull("locationLongitude")) null else optDouble("locationLongitude"),
            locationAccuracyMeters = if (isNull("locationAccuracyMeters")) null else optDouble("locationAccuracyMeters"),
            locationLabel = optString("locationLabel").takeUnless { it.isBlank() || it == "null" },
            stickerId = optString("stickerId").takeUnless { it.isBlank() || it == "null" },
            viewOnce = optBoolean("viewOnce"), revision = optLong("revision"),
            archivedSenderName = optString("archivedSenderName").takeUnless { it.isBlank() || it == "null" }
        )
    }

    fun getSyncChatOffset(userId: String): Int = app.getSharedPreferences("pulse_history_sync", Context.MODE_PRIVATE).getInt("offset_${safe(userId)}", 0).coerceAtLeast(0)
    fun setSyncChatOffset(userId: String, offset: Int) {
        app.getSharedPreferences("pulse_history_sync", Context.MODE_PRIVATE).edit().putInt("offset_${safe(userId)}", offset.coerceAtLeast(0)).apply()
    }

    companion object {
        const val MAX_MESSAGES = 10_000
        private const val MAX_CHATS = 500
        private const val MAX_FILE_BYTES = 16 * 1024 * 1024
    }
}
