package com.pulse.messenger.cloud

import com.pulse.messenger.data.AttachmentUi
import com.pulse.messenger.data.PendingAlbumUploadState
import com.pulse.messenger.data.ChatKind
import com.pulse.messenger.data.ChatUi
import com.pulse.messenger.data.MessageUi
import com.pulse.messenger.data.MessageReaction
import com.pulse.messenger.data.DeliveryStatus
import com.pulse.messenger.data.EncryptedDraftSnapshot
import com.pulse.messenger.data.ScheduledMessagePolicy
import com.pulse.messenger.calls.WebRtcQualitySnapshot
import android.net.Uri
import android.content.Context
import android.util.Base64
import java.security.SecureRandom
import com.pulse.messenger.data.CallHistoryItem
import com.pulse.messenger.data.ProfileRules
import com.pulse.messenger.data.SocialFeedPolicies
import com.pulse.messenger.data.StoryMediaPolicy
import com.pulse.messenger.data.StickerAssetPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.io.File
import java.text.SimpleDateFormat
import java.text.ParsePosition
import java.util.Date
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.security.MessageDigest


internal fun JSONObject.toCloudUserProfile() = CloudUserProfile(
    id = optString("id"),
    displayName = optString("display_name").ifBlank { "Пользователь" },
    username = optString("username").takeIf { it.isNotBlank() && it != "null" },
    bio = optString("bio").takeIf { it.isNotBlank() && it != "null" },
    avatarUrl = optString("avatar_url").takeIf { it.isNotBlank() && it != "null" }
)

internal fun parseCloudEpoch(value: String): Long {
    val patterns = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd'T'HH:mm:ss.SSSX",
        "yyyy-MM-dd'T'HH:mm:ssX"
    )
    for (pattern in patterns) {
        val parsed = runCatching {
            SimpleDateFormat(pattern, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                .parse(value)?.time
        }.getOrNull()
        if (parsed != null) return parsed
    }
    return 0L
}

internal fun formatRelativePresence(epoch: Long): String {
    val minutes = ((System.currentTimeMillis() - epoch).coerceAtLeast(0L) / 60_000L)
    return when {
        minutes < 1 -> "только что"
        minutes < 60 -> "$minutes мин. назад"
        minutes < 1440 -> "${minutes / 60} ч. назад"
        else -> "${minutes / 1440} дн. назад"
    }
}

internal fun formatCloudTime(value: String): String = runCatching {
    val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
    val date = parser.parse(value.substringBefore('.').removeSuffix("Z")) ?: Date()
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(date)
}.getOrDefault("сейчас")

internal fun JSONObject.toCloudMessage(currentUserId: String, fallbackId: Long): MessageUi {
    val senderId = optString("sender_id")
    val archivedSenderName = optString("archived_sender_name").takeIf { it.isNotBlank() && it != "null" }
    val body = optString("body").takeUnless { it == "null" }
    val created = optString("created_at")
    val nestedAttachments = optJSONArray("message_attachments")
    val attachments = if (nestedAttachments == null) emptyList() else (0 until nestedAttachments.length()).mapNotNull { index ->
        val row = nestedAttachments.optJSONObject(index) ?: return@mapNotNull null
        AttachmentUi(
            id = row.optString("id"), storagePath = row.optString("storage_path"),
            fileName = row.optString("file_name").ifBlank { "Вложение" },
            mimeType = row.optString("mime_type").ifBlank { "application/octet-stream" },
            sizeBytes = row.optLong("size_bytes")
        )
    }
    val attachment = attachments.firstOrNull()
    val type = optString("message_type").ifBlank { "text" }
    val locationRow = optJSONArray("message_locations")?.optJSONObject(0)
    val isDeleted = !isNull("deleted_at") && optString("deleted_at").isNotBlank()
    val displayText = if (isDeleted) "Сообщение удалено" else body?.takeIf { it.isNotBlank() } ?: when (type) {
        "image" -> "Фотография"
        "video" -> "Видео"
        "voice" -> "Голосовое сообщение"
        "audio" -> "Аудио"
        "file" -> "Файл"
        "album" -> "Альбом"
        "location" -> locationRow?.optString("label")?.takeIf { it.isNotBlank() && it != "null" } ?: "Местоположение"
        "sticker" -> if (body?.startsWith("pulse-sticker:") == true) "Стикер" else body?.takeIf { it.isNotBlank() } ?: "Стикер"
        else -> ""
    }
    val receipts = optJSONArray("message_receipts")
    val recipientReceipts = if (receipts == null) emptyList() else (0 until receipts.length()).mapNotNull { index ->
        receipts.optJSONObject(index)?.takeIf { it.optString("user_id") != senderId }
    }
    val deliveryStatus = when {
        recipientReceipts.isNotEmpty() && recipientReceipts.all { !it.isNull("read_at") } -> DeliveryStatus.READ
        recipientReceipts.isNotEmpty() && recipientReceipts.all { !it.isNull("delivered_at") } -> DeliveryStatus.DELIVERED
        else -> DeliveryStatus.SENT
    }
    val reactionRows = optJSONArray("message_reactions")
    val groupedReactions = linkedMapOf<String, MutableList<String>>()
    if (reactionRows != null) {
        for (index in 0 until reactionRows.length()) {
            val reaction = reactionRows.optJSONObject(index) ?: continue
            val emoji = reaction.optString("reaction")
            val userId = reaction.optString("user_id")
            if (emoji.isNotBlank()) groupedReactions.getOrPut(emoji) { mutableListOf() }.add(userId)
        }
    }
    val reactions = groupedReactions.map { (emoji, users) ->
        MessageReaction(emoji, users.size, currentUserId in users)
    }.toMutableList().apply {
        val archived = optJSONArray("archived_reactions")
        if (archived != null) for (i in 0 until archived.length()) {
            val row = archived.optJSONObject(i) ?: continue
            val emoji = row.optString("emoji")
            if (emoji.isNotBlank() && none { it.emoji == emoji }) add(MessageReaction(emoji, row.optInt("count").coerceAtLeast(0), false))
        }
    }
    val pinned = optJSONArray("pinned_messages")?.length()?.let { it > 0 } ?: false
    val markupRows = optJSONArray("pulse_bot_message_markup")
    val markup = markupRows?.optJSONObject(0)?.optJSONObject("reply_markup")
    val inlineKeyboard = markup?.optJSONArray("inline_keyboard")?.let { rows ->
        (0 until rows.length()).mapNotNull { rowIndex -> rows.optJSONArray(rowIndex)?.let { buttons ->
            (0 until buttons.length()).mapNotNull { buttonIndex -> buttons.optJSONObject(buttonIndex)?.let { button ->
                val text = button.optString("text").take(64)
                val callback = button.optString("callback_data").takeIf { it.isNotBlank() && it.length <= 64 && it != "null" }
                val url = button.optString("url").takeIf { value ->
                    value.length <= 2048 && value.startsWith("https://", true) && runCatching { java.net.URI(value).let { it.scheme == "https" && !it.host.isNullOrBlank() && it.userInfo == null } }.getOrDefault(false)
                }
                if (text.isBlank() || (callback == null) == (url == null)) null else com.pulse.messenger.data.BotInlineButtonUi(text, callback, url)
            } }
        } }.filter { it.isNotEmpty() }
    }.orEmpty()
    return MessageUi(
        id = runCatching { java.util.UUID.fromString(optString("id")).mostSignificantBits }
            .getOrElse { fallbackId },
        text = displayText,
        time = formatCloudTime(created),
        isMine = senderId == currentUserId && archivedSenderName == null,
        read = deliveryStatus == DeliveryStatus.READ,
        deliveryStatus = deliveryStatus,
        messageType = type,
        attachment = if (isDeleted) null else attachment,
        attachments = if (isDeleted) emptyList() else attachments,
        serverId = optString("id").takeIf { it.isNotBlank() },
        clientMessageId = optString("client_message_id").takeIf { it.isNotBlank() && it != "null" },
        topicId = optString("topic_id").takeIf { it.isNotBlank() && it != "null" },
        threadRootId = optString("thread_root_id").takeIf { it.isNotBlank() && it != "null" },
        replyToServerId = optString("reply_to").takeIf { it.isNotBlank() && it != "null" },
        edited = !isNull("edited_at") && optString("edited_at").isNotBlank(),
        deleted = isDeleted,
        pinned = pinned,
        reactions = reactions,
        createdAt = created,
        locationLatitude = locationRow?.takeUnless { it.isNull("latitude") }?.optDouble("latitude"),
        locationLongitude = locationRow?.takeUnless { it.isNull("longitude") }?.optDouble("longitude"),
        locationAccuracyMeters = locationRow?.takeUnless { it.isNull("accuracy_m") }?.optDouble("accuracy_m"),
        locationLabel = locationRow?.optString("label")?.takeUnless { it == "null" },
        stickerId = body?.removePrefix("pulse-sticker:")?.takeIf { type == "sticker" && it != body && runCatching { java.util.UUID.fromString(it) }.isSuccess },
        viewOnce = optBoolean("view_once", false),
        revision = optLong("revision", 1L),
        replyAuthorName = archivedSenderName,
        archivedSenderName = archivedSenderName,
        botInlineKeyboard = inlineKeyboard
    )
}
