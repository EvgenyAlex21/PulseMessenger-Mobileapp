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


suspend fun SupabaseGateway.loadNotificationsMasterEnabled(session: SupabaseSession): GatewayResult<NotificationMasterSettingUi> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/get_my_notifications_enabled", session = session, body = JSONObject())
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val setting = runCatching {
        val json = JSONObject(response.second)
        NotificationMasterSettingUi(
            enabled = json.optBoolean("enabled", true),
            updatedAtEpochMs = json.optLong("updated_at_epoch_ms", 0L).coerceAtLeast(0L)
        )
    }.getOrElse {
        val legacy = response.second.trim().equals("true", ignoreCase = true)
        NotificationMasterSettingUi(legacy, 0L)
    }
    GatewayResult(value = setting)
}


suspend fun SupabaseGateway.setNotificationsMasterEnabled(session: SupabaseSession, enabled: Boolean): GatewayResult<NotificationMasterSettingUi> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/set_my_notifications_enabled", session = session, body = JSONObject().put("p_enabled", enabled))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val setting = runCatching {
        val json = JSONObject(response.second)
        NotificationMasterSettingUi(
            enabled = json.optBoolean("enabled", enabled),
            updatedAtEpochMs = json.optLong("updated_at_epoch_ms", System.currentTimeMillis()).coerceAtLeast(0L)
        )
    }.getOrElse { NotificationMasterSettingUi(enabled, System.currentTimeMillis()) }
    GatewayResult(value = setting)
}


suspend fun SupabaseGateway.loadNotificationPreferences(session: SupabaseSession): GatewayResult<List<NotificationPreferenceUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_notification_preferences", session = session, body = JSONObject())
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось загрузить настройки уведомлений.") }
    GatewayResult(value = (0 until array.length()).mapNotNull { i ->
        val row = array.optJSONObject(i) ?: return@mapNotNull null
        NotificationPreferenceUi(
            eventType = row.optString("event_type"),
            enabled = row.optBoolean("enabled", true),
            soundEnabled = row.optBoolean("sound_enabled", true),
            vibrationEnabled = row.optBoolean("vibration_enabled", true),
            importance = row.optInt("importance", 3).coerceIn(1, 3)
        )
    })
}


suspend fun SupabaseGateway.setNotificationDeliveryPreference(
    session: SupabaseSession,
    eventType: String,
    soundEnabled: Boolean,
    vibrationEnabled: Boolean,
    importance: Int
): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    if (importance !in 1..3) return@withContext GatewayResult(error = "Недопустимый уровень важности уведомления.")
    val response = request("POST", "rest/v1/rpc/set_notification_delivery_preference", session = session, body = JSONObject()
        .put("p_event_type", eventType)
        .put("p_sound_enabled", soundEnabled)
        .put("p_vibration_enabled", vibrationEnabled)
        .put("p_importance", importance))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.loadNotificationQuietHours(session: SupabaseSession): GatewayResult<NotificationQuietHoursUi> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/get_my_notification_quiet_hours", session = session, body = JSONObject())
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать расписание «Не беспокоить».") }
    val row = rows.optJSONObject(0) ?: return@withContext GatewayResult(value = NotificationQuietHoursUi())
    GatewayResult(value = NotificationQuietHoursUi(
        enabled = row.optBoolean("enabled", false),
        startTime = row.optString("start_time", "22:00").take(5),
        endTime = row.optString("end_time", "07:00").take(5),
        daysMask = row.optInt("days_mask", 127).coerceIn(1, 127),
        allowCalls = row.optBoolean("allow_calls", true),
        allowHighPriority = row.optBoolean("allow_high_priority", false),
        timeZone = row.optString("time_zone", "UTC").ifBlank { "UTC" }
    ))
}


suspend fun SupabaseGateway.setNotificationQuietHours(
    session: SupabaseSession,
    schedule: NotificationQuietHoursUi
): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    if (!schedule.startTime.matches(Regex("^([01]\\d|2[0-3]):[0-5]\\d$")) ||
        !schedule.endTime.matches(Regex("^([01]\\d|2[0-3]):[0-5]\\d$"))) {
        return@withContext GatewayResult(error = "Укажите время в формате ЧЧ:ММ.")
    }
    if (schedule.startTime == schedule.endTime) return@withContext GatewayResult(error = "Время начала и окончания не должно совпадать.")
    if (schedule.daysMask !in 1..127) return@withContext GatewayResult(error = "Выберите хотя бы один день недели.")
    val response = request("POST", "rest/v1/rpc/set_my_notification_quiet_hours", session = session, body = JSONObject()
        .put("p_enabled", schedule.enabled)
        .put("p_start_time", schedule.startTime)
        .put("p_end_time", schedule.endTime)
        .put("p_days_mask", schedule.daysMask)
        .put("p_allow_calls", schedule.allowCalls)
        .put("p_allow_high_priority", schedule.allowHighPriority)
        .put("p_time_zone", schedule.timeZone))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.setNotificationPreference(session: SupabaseSession, eventType: String, enabled: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/set_notification_preference", session = session, body = JSONObject()
        .put("p_event_type", eventType).put("p_enabled", enabled))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.loadNotifications(session: SupabaseSession): GatewayResult<List<AppNotificationUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_my_notifications", session = session, body = JSONObject().put("p_limit", 100))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать уведомления.") }
    GatewayResult(value = (0 until array.length()).mapNotNull { i ->
        val row = array.optJSONObject(i) ?: return@mapNotNull null
        AppNotificationUi(
            row.optString("notification_id"), row.optString("event_type"), row.optString("title"),
            row.optString("body"), row.optString("target_id").takeIf { it.isNotBlank() && it != "null" },
            row.optBoolean("is_read"), row.optString("created_at")
        )
    })
}


suspend fun SupabaseGateway.markNotificationRead(session: SupabaseSession, notificationId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/mark_notification_read", session = session, body = JSONObject().put("p_notification_id", notificationId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.markAllNotificationsRead(session: SupabaseSession): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/mark_all_notifications_read", session = session, body = JSONObject())
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.deleteNotification(session: SupabaseSession, notificationId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/delete_my_notification", session = session, body = JSONObject().put("p_notification_id", notificationId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.loadFriends(session: SupabaseSession): GatewayResult<List<FriendUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_friends", session = session, body = JSONObject())
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось загрузить друзей.") }
    GatewayResult(value = (0 until array.length()).mapNotNull { i ->
        val row = array.optJSONObject(i) ?: return@mapNotNull null
        FriendUi(row.optString("user_id"), row.optString("display_name", "Пользователь"), row.optString("username").takeIf { it.isNotBlank() && it != "null" }, row.optString("avatar_url").takeIf { it.isNotBlank() && it != "null" })
    })
}


suspend fun SupabaseGateway.loadFriendRequests(session: SupabaseSession): GatewayResult<List<FriendRequestUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_friend_requests", session = session, body = JSONObject())
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось загрузить заявки.") }
    GatewayResult(value = (0 until array.length()).mapNotNull { i ->
        val row = array.optJSONObject(i) ?: return@mapNotNull null
        FriendRequestUi(row.optString("request_id"), FriendUi(row.optString("user_id"), row.optString("display_name", "Пользователь"), row.optString("username").takeIf { it.isNotBlank() && it != "null" }), row.optString("direction") == "incoming")
    })
}

/** Stores OCR/transcription text in a private per-user index, never in the message body. */

suspend fun SupabaseGateway.saveAttachmentSearchText(
    session: SupabaseSession,
    storagePath: String,
    searchText: String,
    source: String
): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val clean = searchText.trim()
    if (clean.isBlank()) return@withContext GatewayResult(error = "Текст для индексации не найден.")
    if (clean.length > 50_000) return@withContext GatewayResult(error = "Распознанный текст превышает лимит 50 000 символов.")
    if (source !in setOf("ocr", "transcription")) return@withContext GatewayResult(error = "Неизвестный тип индексации.")
    val response = request("POST", "rest/v1/rpc/save_attachment_search_text", session = session,
        body = JSONObject().put("p_storage_path", storagePath).put("p_search_text", clean).put("p_source", source))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}

/** Calls the authenticated Edge Function; OPENAI_API_KEY remains server-side. */

suspend fun SupabaseGateway.transcribeAttachment(session: SupabaseSession, storagePath: String): GatewayResult<String> = withContext(Dispatchers.IO) {
    val response = request("POST", "functions/v1/transcribe-attachment", session = session,
        body = JSONObject().put("storage_path", storagePath))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val transcript = runCatching { JSONObject(response.second).optString("text") }.getOrNull().orEmpty().trim()
    if (transcript.isBlank()) return@withContext GatewayResult(error = "Сервис транскрибации не вернул текст.")
    GatewayResult(value = transcript)
}


suspend fun SupabaseGateway.loadMessagingPrivacy(session: SupabaseSession): GatewayResult<MessagingPrivacyUi> = withContext(Dispatchers.IO) {
    val response = request("GET", "rest/v1/profiles?select=who_can_message_first,allow_phone_discovery&id=eq.${enc(session.userId)}&limit=1", session = session)
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Настройки приватности не найдены. Примените миграции.")
    GatewayResult(value = MessagingPrivacyUi(row.optString("who_can_message_first", "everyone"), row.optBoolean("allow_phone_discovery", false)))
}


suspend fun SupabaseGateway.updateMessagingPrivacy(session: SupabaseSession, privacy: MessagingPrivacyUi): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    if (privacy.whoCanMessageFirst !in setOf("everyone", "friends", "nobody")) return@withContext GatewayResult(error = "Выберите корректное правило первых сообщений.")
    val response = request("POST", "rest/v1/rpc/update_my_message_privacy", session = session,
        body = JSONObject().put("p_who_can_message_first", privacy.whoCanMessageFirst).put("p_allow_phone_discovery", privacy.allowPhoneDiscovery))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.findUsersByPhone(session: SupabaseSession, phoneNumbers: List<String>): GatewayResult<List<FriendUi>> = withContext(Dispatchers.IO) {
    val normalized = phoneNumbers.map { it.filter(Char::isDigit) }.filter { it.length in 8..15 }.distinct().take(100)
    if (normalized.isEmpty()) return@withContext GatewayResult(value = emptyList())
    val payload = JSONArray().apply { normalized.forEach { put(it) } }
    val response = request("POST", "rest/v1/rpc/find_users_by_phone", session = session,
        body = JSONObject().put("p_phone_numbers", payload))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать совпадения телефонной книги.") }
    GatewayResult(value = (0 until rows.length()).mapNotNull { index ->
        val row = rows.optJSONObject(index) ?: return@mapNotNull null
        FriendUi(row.optString("user_id"), row.optString("display_name", "Пользователь"),
            row.optString("username").takeIf { it.isNotBlank() && it != "null" },
            row.optString("avatar_url").takeIf { it.isNotBlank() && it != "null" })
    })
}


suspend fun SupabaseGateway.setUserBlock(session: SupabaseSession, userId: String, blocked: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/set_user_block", session = session,
        body = JSONObject().put("p_user_id", userId).put("p_blocked", blocked))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.loadBlockedUsers(session: SupabaseSession): GatewayResult<List<BlockedUserUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_blocked_users", session = session, body = JSONObject())
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось загрузить список блокировок.") }
    GatewayResult(value = (0 until rows.length()).mapNotNull { index ->
        val row = rows.optJSONObject(index) ?: return@mapNotNull null
        BlockedUserUi(row.optString("user_id"), row.optString("display_name", "Пользователь"),
            row.optString("username").takeIf { it.isNotBlank() && it != "null" },
            row.optString("avatar_url").takeIf { it.isNotBlank() && it != "null" }, row.optString("created_at"))
    })
}


suspend fun SupabaseGateway.reportUser(
    session: SupabaseSession,
    userId: String,
    reason: String,
    details: String = "",
    messageId: String? = null
): GatewayResult<String> = withContext(Dispatchers.IO) {
    val allowed = setOf("spam", "harassment", "impersonation", "scam", "inappropriate_content", "other")
    if (reason !in allowed) return@withContext GatewayResult(error = "Выберите причину жалобы.")
    val body = JSONObject().put("p_user_id", userId).put("p_reason", reason).put("p_details", details.take(1000))
        .put("p_message_id", messageId ?: JSONObject.NULL)
    val response = request("POST", "rest/v1/rpc/report_user", session = session, body = body)
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
}


suspend fun SupabaseGateway.sendFriendRequestByUserId(session: SupabaseSession, userId: String): GatewayResult<String> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/send_friend_request_by_id", session = session, body = JSONObject().put("p_user_id", userId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
}


suspend fun SupabaseGateway.sendFriendRequest(session: SupabaseSession, username: String): GatewayResult<String> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/send_friend_request", session = session, body = JSONObject().put("p_username", username.trim().removePrefix("@")))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
}


suspend fun SupabaseGateway.respondFriendRequest(session: SupabaseSession, requestId: String, accept: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/respond_friend_request", session = session, body = JSONObject().put("p_request_id", requestId).put("p_accept", accept))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}

/** Creates a privacy-aware feed post, clip or quote/repost with private media objects. */

suspend fun SupabaseGateway.createSocialPostV2(
    session: SupabaseSession,
    body: String,
    audience: String,
    excludedUserIds: List<String>,
    postKind: String,
    media: List<SocialMediaUpload>,
    repostOfId: String? = null
): GatewayResult<String> = withContext(Dispatchers.IO) {
    val clean = body.trim()
    if (clean.length > SocialFeedPolicies.MAX_POST_CHARS || (clean.isBlank() && media.isEmpty() && repostOfId == null)) {
        return@withContext GatewayResult(error = "Добавьте текст, медиафайл или исходную публикацию для репоста.")
    }
    if (audience !in setOf("public", "friends", "only_me")) return@withContext GatewayResult(error = "Выберите доступную аудиторию публикации.")
    if (postKind !in setOf("post", "clip")) return@withContext GatewayResult(error = "Неизвестный тип публикации.")
    if (media.size > SocialFeedPolicies.MAX_MEDIA_ITEMS) return@withContext GatewayResult(error = "Можно прикрепить не более ${SocialFeedPolicies.MAX_MEDIA_ITEMS} файлов.")
    if (media.sumOf { it.file.length() } > 100L * 1024L * 1024L) return@withContext GatewayResult(error = "Общий размер вложений превышает 100 МБ.")
    val videos = media.filter { it.mimeType.startsWith("video/") }
    if (videos.size > 1 || (videos.isNotEmpty() && media.size != 1)) return@withContext GatewayResult(error = "Видео публикуется отдельно от фотографий.")
    if (postKind == "clip" && (videos.size != 1 || !SocialFeedPolicies.isValidClip(videos.firstOrNull()?.mimeType.orEmpty(), videos.firstOrNull()?.durationMs ?: 0L, media.size))) {
        return@withContext GatewayResult(error = "Клип должен содержать одно MP4-видео длительностью от 1 до 90 секунд.")
    }
    val postId = java.util.UUID.randomUUID().toString()
    val uploadedPaths = mutableListOf<String>()
    val mediaJson = JSONArray()
    try {
        media.forEachIndexed { index, item ->
            val allowed = item.mimeType in setOf("image/jpeg", "image/png", "image/webp", "video/mp4")
            if (!allowed) error("Формат ${item.mimeType} не поддерживается.")
            if (!item.file.isFile || item.file.length() <= 0L) error("Файл ${item.fileName} пустой или недоступен.")
            val sizeLimit = if (item.mimeType.startsWith("video/")) SocialFeedPolicies.MAX_VIDEO_BYTES else SocialFeedPolicies.MAX_IMAGE_BYTES
            if (item.file.length() > sizeLimit) error("Файл ${item.fileName} превышает допустимый размер.")
            val extension = when (item.mimeType) {
                "image/jpeg" -> "jpg"
                "image/png" -> "png"
                "image/webp" -> "webp"
                "video/mp4" -> "mp4"
                else -> error("Формат файла не поддерживается.")
            }
            val path = "${session.userId}/$postId/${index}-${java.util.UUID.randomUUID()}.$extension"
            val encodedPath = path.split('/').joinToString("/") { enc(it) }
            val uploadRequest = Request.Builder()
                .url(projectUrl.trimEnd('/') + "/storage/v1/object/pulse-social-media-v2/$encodedPath")
                .header("apikey", publishableKey)
                .header("Authorization", "Bearer ${session.accessToken}")
                .header("Content-Type", item.mimeType)
                .header("x-upsert", "false")
                .post(item.file.asRequestBody(item.mimeType.toMediaType()))
                .build()
            val upload = try { mediaUploadClient.newCall(uploadRequest).execute().use { it.code to (it.body?.string().orEmpty()) } }
                catch (e: Exception) { 0 to (e.message ?: "Ошибка загрузки медиа") }
            if (upload.first !in 200..299) error(errorMessage(upload.second))
            uploadedPaths += path
            mediaJson.put(JSONObject()
                .put("storage_path", path)
                .put("mime_type", item.mimeType)
                .put("position", index)
                .put("duration_ms", item.durationMs)
                .put("width", item.width ?: JSONObject.NULL)
                .put("height", item.height ?: JSONObject.NULL))
        }
        val response = request("POST", "rest/v1/rpc/create_social_post_v2", session = session,
            body = JSONObject()
                .put("p_post_id", postId)
                .put("p_body", clean)
                .put("p_audience", audience)
                .put("p_excluded_user_ids", JSONArray(excludedUserIds))
                .put("p_post_kind", postKind)
                .put("p_repost_of", repostOfId ?: JSONObject.NULL)
                .put("p_media", mediaJson))
        if (response.first !in 200..299) error(errorMessage(response.second))
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() } ?: postId)
    } catch (e: Exception) {
        uploadedPaths.forEach { path ->
            val encodedPath = path.split('/').joinToString("/") { enc(it) }
            val delete = Request.Builder().url(projectUrl.trimEnd('/') + "/storage/v1/object/pulse-social-media-v2/$encodedPath")
                .header("apikey", publishableKey).header("Authorization", "Bearer ${session.accessToken}").delete().build()
            runCatching { client.newCall(delete).execute().close() }
        }
        GatewayResult(error = e.message ?: "Не удалось создать публикацию.")
    }
}

/** Returns signed, short-lived media URLs only after the server has filtered the feed by audience. */

suspend fun SupabaseGateway.loadSocialFeedV2(
    session: SupabaseSession,
    sort: String = "latest",
    hashtag: String? = null,
    clipsOnly: Boolean = false
): GatewayResult<List<SocialPostUi>> = withContext(Dispatchers.IO) {
    val feedRpc = if (clipsOnly && sort == "recommended" && hashtag.isNullOrBlank())
        "list_social_recommended_clips_v3" else "list_social_feed_v2"
    val response = request("POST", "rest/v1/rpc/$feedRpc", session = session,
        body = if (feedRpc == "list_social_recommended_clips_v3") JSONObject().put("p_limit", 40)
        else JSONObject().put("p_sort", sort).put("p_hashtag", hashtag ?: JSONObject.NULL)
            .put("p_clips_only", clipsOnly).put("p_limit", 40).put("p_before", JSONObject.NULL))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать социальную ленту.") }
    data class PendingSocialPost(val row: JSONObject, val media: List<JSONObject>)
    val pending = mutableListOf<PendingSocialPost>()
    val pathsByBucket = linkedMapOf<String, MutableList<String>>()
    for (i in 0 until array.length()) {
        val row = array.optJSONObject(i) ?: continue
        val mediaArray = row.optJSONArray("media_items") ?: JSONArray()
        val mediaRows = (0 until mediaArray.length()).mapNotNull { mediaArray.optJSONObject(it) }
        pending += PendingSocialPost(row, mediaRows)
        mediaRows.forEach { item ->
            val path = item.optString("storage_path").takeIf { it.isNotBlank() && it != "null" } ?: return@forEach
            val bucket = if (path.count { it == '/' } >= 2) "pulse-social-media-v2" else "pulse-social-media"
            pathsByBucket.getOrPut(bucket) { mutableListOf() }.add(path)
        }
    }
    // Batch-sign each bucket: one Storage request instead of a request per attachment.
    val signedByBucket = pathsByBucket.mapValues { (bucket, paths) ->
        createSocialMediaSignedUrls(session, bucket, paths.distinct())
    }
    val authorIds = pending.map { it.row.optString("author_id") }.filter { it.matches(Regex("[0-9a-fA-F-]{36}")) && it != session.userId }.distinct()
    val following = if (authorIds.isEmpty()) emptySet() else {
        val filter = authorIds.joinToString(",", "(", ")")
        val followResponse = request("GET", "rest/v1/social_creator_follows?select=creator_id&follower_id=eq.${enc(session.userId)}&creator_id=in.$filter", session)
        if (followResponse.first in 200..299) runCatching { JSONArray(followResponse.second) }.getOrNull()?.let { rows ->
            (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.optString("creator_id") }.toSet()
        }.orEmpty() else emptySet()
    }
    val posts = pending.map { pendingPost ->
        val row = pendingPost.row
        val media = pendingPost.media.mapNotNull { item ->
            val path = item.optString("storage_path").takeIf { it.isNotBlank() && it != "null" } ?: return@mapNotNull null
            val mime = item.optString("mime_type", "application/octet-stream")
            val bucket = if (path.count { it == '/' } >= 2) "pulse-social-media-v2" else "pulse-social-media"
            val signedUrl = signedByBucket[bucket]?.get(path) ?: return@mapNotNull null
            SocialMediaUi(signedUrl, mime, item.optInt("position"), item.optLong("duration_ms"),
                item.optInt("width").takeIf { it > 0 }, item.optInt("height").takeIf { it > 0 })
        }
        val hashtagArray = row.optJSONArray("hashtags") ?: JSONArray()
        SocialPostUi(
            id = row.optString("post_id"), authorId = row.optString("author_id"),
            authorName = row.optString("author_name", "Пользователь"),
            username = row.optString("username").takeIf { it.isNotBlank() && it != "null" },
            body = row.optString("body"), createdAt = row.optString("created_at"),
            likes = row.optInt("likes_count"), likedByMe = row.optBoolean("liked_by_me"),
            mediaItems = media, audience = row.optString("audience", "public"),
            postKind = row.optString("post_kind", "post"),
            repostOfId = row.optString("repost_of").takeIf { it.isNotBlank() && it != "null" },
            originalAuthorName = row.optString("original_author_name").takeIf { it.isNotBlank() && it != "null" },
            originalBody = row.optString("original_body").takeIf { it.isNotBlank() && it != "null" },
            comments = row.optInt("comments_count"), shares = row.optInt("shares_count"),
            views = row.optInt("views_count"),
            hashtags = (0 until hashtagArray.length()).mapNotNull { hashtagArray.optString(it).takeIf(String::isNotBlank) },
            isFollowing = row.optString("author_id") in following
        )
    }
    GatewayResult(value = posts)
}

/** Privacy-filtered creator page: the server applies the same audience gate as the main feed. */

suspend fun SupabaseGateway.loadSocialAuthorClips(
    session: SupabaseSession, authorId: String, before: String? = null, beforeId: String? = null, limit: Int = 100
): GatewayResult<List<SocialPostUi>> = withContext(Dispatchers.IO) {
    if (!authorId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный автор.")
    val response = request("POST", "rest/v1/rpc/list_social_author_clips_v2", session = session,
        body = JSONObject().put("p_author_id", authorId).put("p_limit", limit.coerceIn(1, 100)).put("p_before", before ?: JSONObject.NULL).put("p_before_id", beforeId ?: JSONObject.NULL))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать страницу автора.") }
    val pending = (0 until array.length()).mapNotNull { i ->
        val row = array.optJSONObject(i) ?: return@mapNotNull null
        val media = row.optJSONArray("media_items") ?: JSONArray()
        row to (0 until media.length()).mapNotNull { media.optJSONObject(it) }
    }
    val pathsByBucket = linkedMapOf<String, MutableList<String>>()
    pending.forEach { (_, media) -> media.forEach { item ->
        val path = item.optString("storage_path").takeIf { it.isNotBlank() && it != "null" } ?: return@forEach
        val bucket = if (path.count { it == '/' } >= 2) "pulse-social-media-v2" else "pulse-social-media"
        pathsByBucket.getOrPut(bucket) { mutableListOf() }.add(path)
    } }
    val signed = pathsByBucket.mapValues { (bucket, paths) -> createSocialMediaSignedUrls(session, bucket, paths.distinct()) }
    GatewayResult(value = pending.map { (row, mediaRows) ->
        val media = mediaRows.mapNotNull { item ->
            val path = item.optString("storage_path").takeIf { it.isNotBlank() && it != "null" } ?: return@mapNotNull null
            val bucket = if (path.count { it == '/' } >= 2) "pulse-social-media-v2" else "pulse-social-media"
            val url = signed[bucket]?.get(path) ?: return@mapNotNull null
            SocialMediaUi(url, item.optString("mime_type", "application/octet-stream"), item.optInt("position"),
                item.optLong("duration_ms"), item.optInt("width").takeIf { it > 0 }, item.optInt("height").takeIf { it > 0 })
        }
        val hashtags = row.optJSONArray("hashtags") ?: JSONArray()
        SocialPostUi(
            id = row.optString("post_id"), authorId = row.optString("author_id"),
            authorName = row.optString("author_name", "Пользователь"),
            username = row.optString("username").takeIf { it.isNotBlank() && it != "null" },
            body = row.optString("body"), createdAt = row.optString("created_at"),
            likes = row.optInt("likes_count"), likedByMe = row.optBoolean("liked_by_me"),
            mediaItems = media, audience = row.optString("audience", "public"), postKind = row.optString("post_kind", "clip"),
            repostOfId = row.optString("repost_of").takeIf { it.isNotBlank() && it != "null" },
            originalAuthorName = row.optString("original_author_name").takeIf { it.isNotBlank() && it != "null" },
            originalBody = row.optString("original_body").takeIf { it.isNotBlank() && it != "null" },
            comments = row.optInt("comments_count"), shares = row.optInt("shares_count"), views = row.optInt("views_count"),
            hashtags = (0 until hashtags.length()).mapNotNull { hashtags.optString(it).takeIf(String::isNotBlank) }
        )
    })
}


suspend fun SupabaseGateway.loadSocialTrendingHashtags(session: SupabaseSession): GatewayResult<List<SocialHashtagUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_social_trending_hashtags", session = session,
        body = JSONObject().put("p_limit", 16))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось загрузить хэштеги.") }
    GatewayResult(value = (0 until array.length()).mapNotNull { i ->
        val row = array.optJSONObject(i) ?: return@mapNotNull null
        SocialHashtagUi(row.optString("tag"), row.optInt("posts_count"))
    })
}


suspend fun SupabaseGateway.recordSocialPostImpression(session: SupabaseSession, postId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/record_social_post_impression", session = session,
        body = JSONObject().put("p_post_id", postId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = response.second.trim().equals("true", true))
}


suspend fun SupabaseGateway.recordSocialPostShare(session: SupabaseSession, postId: String, target: String = "external"): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/record_social_post_share", session = session,
        body = JSONObject().put("p_post_id", postId).put("p_target", target))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = response.second.trim().equals("true", true))
}


suspend fun SupabaseGateway.setSocialFeedFeedback(session: SupabaseSession, postId: String, feedbackType: String, enabled: Boolean = true): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    if (!postId.matches(Regex("[0-9a-fA-F-]{36}")) || feedbackType !in setOf("not_interested", "hide_author"))
        return@withContext GatewayResult(error = "Некорректная настройка ленты.")
    val response = request("POST", "rest/v1/rpc/set_social_feed_feedback", session,
        JSONObject().put("p_post_id", postId).put("p_feedback_type", feedbackType).put("p_enabled", enabled))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    GatewayResult(value = response.second.trim().equals("true", true))
}


suspend fun SupabaseGateway.reportSocialPost(session: SupabaseSession, postId: String, reason: String, details: String = ""): GatewayResult<String> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/report_social_post", session = session,
        body = JSONObject().put("p_post_id", postId).put("p_reason", reason).put("p_details", details.take(1000)))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
}


suspend fun SupabaseGateway.loadMySocialAnalytics(session: SupabaseSession, days: Int = 30): GatewayResult<SocialAnalyticsUi> = withContext(Dispatchers.IO) {
    val period = days.coerceIn(7, 365)
    val response = request("POST", "rest/v1/rpc/get_my_social_analytics_period", session = session, body = JSONObject().put("p_days", period))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val json = runCatching { JSONObject(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать аналитику.") }
    val dailyJson = json.optJSONArray("daily") ?: JSONArray()
    val topJson = json.optJSONArray("top_posts") ?: JSONArray()
    val daily = (0 until dailyJson.length()).mapNotNull { i -> dailyJson.optJSONObject(i)?.let { SocialDailyAnalyticsUi(it.optString("day"),it.optInt("views"),it.optInt("reach")) } }
    val top = (0 until topJson.length()).mapNotNull { i -> topJson.optJSONObject(i)?.let { SocialTopPostAnalyticsUi(it.optString("id"),it.optString("body"),it.optInt("views"),it.optInt("likes")) } }
    val creatorRaw = request("POST", "rest/v1/rpc/get_creator_funnel_analytics", session = session, body = JSONObject().put("p_days", period))
    val creator = if (creatorRaw.first in 200..299) runCatching { JSONObject(creatorRaw.second) }.getOrNull() else null
    val sourceRows = creator?.optJSONArray("follower_sources") ?: JSONArray()
    val sourceValues = (0 until sourceRows.length()).mapNotNull { i -> sourceRows.optJSONObject(i)?.let { it.optString("source") to it.optInt("count") } }
    GatewayResult(value = SocialAnalyticsUi(json.optInt("posts_count"),json.optInt("views_count"),json.optInt("reach_count"),
        json.optInt("likes_count"),json.optInt("comments_count"),json.optInt("shares_count"),daily,top,
        creator?.optInt("followers_total") ?: 0, creator?.optInt("paid_subscribers") ?: 0,
        creator?.optLong("tip_revenue_minor") ?: 0L, creator?.optString("tip_currency", "EUR") ?: "EUR", sourceValues,
        creator?.optDouble("engagement_rate") ?: 0.0, creator?.optDouble("clip_avg_watch_ratio") ?: 0.0,
        creator?.optDouble("clip_completion_rate") ?: 0.0, creator?.optLong("clip_watch_time_ms") ?: 0L,
        ((creator?.optInt("follows_period") ?: 0) - (creator?.optInt("unfollows_period") ?: 0)), period))
}


suspend fun SupabaseGateway.loadSocialModerationQueue(session: SupabaseSession): GatewayResult<List<SocialModerationReportUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_social_moderation_queue", session = session, body = JSONObject().put("p_limit", 50))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать очередь жалоб.") }
    GatewayResult(value = (0 until array.length()).mapNotNull { i -> array.optJSONObject(i)?.let { row ->
        SocialModerationReportUi(row.optString("report_id"),row.optString("post_id"),row.optString("post_body"),
            row.optString("author_name"),row.optString("reason"),row.optString("details"),row.optString("reporter_name"),
            row.optString("created_at"),row.optString("status"))
    } })
}


suspend fun SupabaseGateway.reviewSocialReport(session: SupabaseSession, reportId: String, action: String, note: String = ""): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/review_social_report", session = session,
        body = JSONObject().put("p_report_id", reportId).put("p_action", action).put("p_note", note.take(1000)))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = response.second.trim().equals("true", true))
}


suspend fun SupabaseGateway.loadActiveStories(session: SupabaseSession): GatewayResult<List<StoryUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_active_stories", session = session, body = JSONObject())
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать истории.") }
    val pending = (0 until array.length()).mapNotNull { i ->
        val row = array.optJSONObject(i) ?: return@mapNotNull null
        val path = row.optString("media_path").takeIf { it.isNotBlank() && it != "null" } ?: return@mapNotNull null
        row to path
    }
    val signed = createSocialMediaSignedUrls(session, "pulse-stories", pending.map { it.second }.distinct())
    GatewayResult(value = pending.mapNotNull { (row, path) ->
        val signedUrl = signed[path] ?: return@mapNotNull null
        StoryUi(
            id = row.optString("story_id"), authorId = row.optString("author_id"),
            authorName = row.optString("author_name", "Пользователь"),
            username = row.optString("username").takeIf { it.isNotBlank() && it != "null" },
            mediaUrl = signedUrl, mediaType = row.optString("media_type"),
            createdAt = row.optString("created_at"), expiresAt = row.optString("expires_at"),
            viewedByMe = row.optBoolean("viewed_by_me"), viewsCount = row.optInt("views_count"),
            caption = row.optString("caption"), audience = row.optString("audience", "friends"),
            isMine = row.optBoolean("is_mine"), overlayData = row.optJSONObject("overlay_data") ?: JSONObject(),
            reactionsCount = row.optInt("reactions_count"),
            myReaction = row.optString("my_reaction").takeIf { it.isNotBlank() && it!="null" }
        )
    })
}


suspend fun SupabaseGateway.createStoryMedia(
    session: SupabaseSession, fileName: String, mimeType: String, bytes: ByteArray,
    audience: String, selectedUserIds: Set<String>, excludedUserIds: Set<String>,
    caption: String, overlayData: JSONObject
): GatewayResult<String> = withContext(Dispatchers.IO) {
    val policyError = StoryMediaPolicy.validate(mimeType, bytes.size.toLong(), audience,
        selectedUserIds.size, caption.length, overlayData.toString().toByteArray(Charsets.UTF_8).size)
    if (policyError != null) return@withContext GatewayResult(error = policyError)
    val cleanName = fileName.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifBlank { "story" }
    val extension = when (mimeType) {
        "image/jpeg" -> "jpg"; "image/png" -> "png"; "image/webp" -> "webp"; "image/gif" -> "gif"
        "video/mp4" -> "mp4"; "video/webm" -> "webm"; "audio/mp4" -> "m4a"; "audio/aac" -> "aac"
        "audio/mpeg" -> "mp3"; "audio/ogg" -> "ogg"; "audio/wav" -> "wav"; else -> "3gp"
    }
    val path = "${session.userId}/${java.util.UUID.randomUUID()}_${cleanName.substringBeforeLast('.', cleanName).take(30)}.$extension"
    val uploadRequest = Request.Builder()
        .url(projectUrl.trimEnd('/') + "/storage/v1/object/pulse-stories/" + path.split('/').joinToString("/") { enc(it) })
        .header("apikey", publishableKey).header("Authorization", "Bearer ${session.accessToken}")
        .header("Content-Type", mimeType).header("x-upsert", "false")
        .post(bytes.toRequestBody(mimeType.toMediaType())).build()
    val upload = try { mediaUploadClient.newCall(uploadRequest).execute().use { it.code to (it.body?.string().orEmpty()) } }
        catch (e: Exception) { 0 to (e.message ?: "Ошибка загрузки истории") }
    if (upload.first !in 200..299) return@withContext GatewayResult(error = errorMessage(upload.second))
    val body = JSONObject().put("p_media_path", path).put("p_media_type", mimeType)
        .put("p_audience", audience).put("p_selected_user_ids", JSONArray(selectedUserIds.toList()))
        .put("p_excluded_user_ids", JSONArray(excludedUserIds.toList()))
        .put("p_caption", caption.take(1000)).put("p_overlay_data", overlayData)
    val response = request("POST", "rest/v1/rpc/create_story_v2", session = session, body = body)
    if (response.first !in 200..299) {
        val encodedPath = path.split('/').joinToString("/") { enc(it) }
        request("DELETE", "storage/v1/object/pulse-stories/$encodedPath", session = session)
        return@withContext GatewayResult(error = "Медиа загружено, но история не создана: ${errorMessage(response.second)}")
    }
    GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
}


suspend fun SupabaseGateway.createStoryWithImage(session: SupabaseSession, fileName: String, mimeType: String, bytes: ByteArray): GatewayResult<String> =
    createStoryMedia(session, fileName, mimeType, bytes, "friends", emptySet(), emptySet(), "", JSONObject())


suspend fun SupabaseGateway.markStoryViewed(session: SupabaseSession, storyId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/mark_story_viewed", session = session, body = JSONObject().put("p_story_id", storyId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.replyToStory(session: SupabaseSession, storyId: String, body: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/reply_to_story", session = session,
        body = JSONObject().put("p_story_id", storyId).put("p_body", body.take(1000)))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.toggleStoryReaction(session: SupabaseSession, storyId: String, reaction: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/toggle_story_reaction", session = session,
        body = JSONObject().put("p_story_id", storyId).put("p_reaction", reaction))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = response.second.trim().equals("true", true))
}


suspend fun SupabaseGateway.loadStoryReplies(session: SupabaseSession, storyId: String): GatewayResult<List<StoryReplyUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_story_replies", session = session, body = JSONObject().put("p_story_id", storyId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось загрузить ответы.") }
    GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { StoryReplyUi(
        it.optString("reply_id"), it.optString("author_id"), it.optString("author_name"),
        it.optString("username").takeIf { u -> u.isNotBlank() && u != "null" }, it.optString("body"), it.optString("created_at")
    ) } })
}


suspend fun SupabaseGateway.loadStoryViewers(session: SupabaseSession, storyId: String): GatewayResult<List<StoryViewerUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_story_viewers", session = session, body = JSONObject().put("p_story_id", storyId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось загрузить зрителей.") }
    GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { StoryViewerUi(
        it.optString("viewer_id"), it.optString("display_name"), it.optString("username").takeIf { u -> u.isNotBlank() && u != "null" }, it.optString("viewed_at")
    ) } })
}


suspend fun SupabaseGateway.loadStoryArchive(session: SupabaseSession): GatewayResult<List<StoryArchiveUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_my_story_archive", session = session, body = JSONObject())
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось загрузить архив историй.") }
    val pending = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { it to it.optString("media_path") } }
    val signed = createSocialMediaSignedUrls(session, "pulse-stories", pending.map { it.second }.filter(String::isNotBlank).distinct())
    GatewayResult(value = pending.mapNotNull { (row,path) -> signed[path]?.let { url -> StoryArchiveUi(
        row.optString("story_id"),url,row.optString("media_type"),row.optString("created_at"),row.optString("expires_at"),
        row.optString("caption"),row.optString("audience"),row.optInt("views_count")
    ) } })
}


suspend fun SupabaseGateway.archiveStory(session: SupabaseSession, storyId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val r=request("POST","rest/v1/rpc/archive_my_story",session=session,body=JSONObject().put("p_story_id",storyId))
    if(r.first !in 200..299) GatewayResult(error=errorMessage(r.second)) else GatewayResult(value=true)
}


suspend fun SupabaseGateway.republishArchivedStory(session: SupabaseSession, storyId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val r=request("POST","rest/v1/rpc/republish_archived_story",session=session,body=JSONObject().put("p_story_id",storyId))
    if(r.first !in 200..299) GatewayResult(error=errorMessage(r.second)) else GatewayResult(value=true)
}


suspend fun SupabaseGateway.loadStoryCloseFriends(session: SupabaseSession): GatewayResult<Set<String>> = withContext(Dispatchers.IO) {
    val r=request("POST","rest/v1/rpc/list_story_close_friends",session=session,body=JSONObject())
    if(r.first !in 200..299) return@withContext GatewayResult(error=errorMessage(r.second))
    val rows=runCatching { JSONArray(r.second) }.getOrElse { return@withContext GatewayResult(error="Не удалось загрузить близких друзей.") }
    GatewayResult(value=(0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.optString("user_id") }.toSet())
}


suspend fun SupabaseGateway.setStoryCloseFriend(session: SupabaseSession,userId:String,enabled:Boolean):GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val r=request("POST","rest/v1/rpc/set_story_close_friend",session=session,body=JSONObject().put("p_user_id",userId).put("p_enabled",enabled))
    if(r.first !in 200..299) GatewayResult(error=errorMessage(r.second)) else GatewayResult(value=true)
}


suspend fun SupabaseGateway.toggleSocialPostLike(session: SupabaseSession, postId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/toggle_social_post_like", session = session, body = JSONObject().put("p_post_id", postId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = response.second.trim().equals("true", ignoreCase = true))
}


suspend fun SupabaseGateway.loadSocialComments(session: SupabaseSession, postId: String): GatewayResult<List<SocialCommentUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_social_comments", session = session, body = JSONObject().put("p_post_id", postId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать комментарии.") }
    GatewayResult(value = (0 until array.length()).mapNotNull { i ->
        val row = array.optJSONObject(i) ?: return@mapNotNull null
        SocialCommentUi(row.optString("comment_id"), row.optString("author_name", "Пользователь"), row.optString("username").takeIf { it.isNotBlank() && it != "null" }, row.optString("body"), row.optString("created_at"))
    })
}


suspend fun SupabaseGateway.createSocialComment(session: SupabaseSession, postId: String, body: String): GatewayResult<String> = withContext(Dispatchers.IO) {
    val clean = body.trim()
    if (clean.isBlank()) return@withContext GatewayResult(error = "Введите комментарий.")
    if (clean.length > 1000) return@withContext GatewayResult(error = "Комментарий не должен превышать 1000 символов.")
    val response = request("POST", "rest/v1/rpc/create_social_comment", session = session, body = JSONObject().put("p_post_id", postId).put("p_body", clean))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
}


suspend fun SupabaseGateway.loadChannels(session: SupabaseSession): GatewayResult<List<ChannelUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_public_channels", session = session, body = JSONObject())
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать список каналов.") }
    GatewayResult(value = (0 until array.length()).mapNotNull { i ->
        val row = array.optJSONObject(i) ?: return@mapNotNull null
        ChannelUi(row.optString("channel_id"), row.optString("title"), row.optString("description"), row.optString("owner_name", "Автор"), row.optBoolean("is_member"), row.optInt("members_count"), row.optBoolean("can_post"), subscriptionRequired = row.optBoolean("subscription_required"))
    })
}


suspend fun SupabaseGateway.loadMyChannels(session: SupabaseSession): GatewayResult<List<ChannelUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_my_channels", session = session, body = JSONObject())
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать ваши каналы.") }
    GatewayResult(value = (0 until array.length()).mapNotNull { i ->
        val row = array.optJSONObject(i) ?: return@mapNotNull null
        ChannelUi(row.optString("channel_id"), row.optString("title"), row.optString("description"), row.optString("owner_name", "Автор"), row.optBoolean("is_member", true), row.optInt("members_count"), row.optBoolean("can_post"), row.optBoolean("is_private"), row.optBoolean("subscription_required"))
    })
}


suspend fun SupabaseGateway.createPrivateChannel(session: SupabaseSession, title: String, description: String): GatewayResult<String> = withContext(Dispatchers.IO) {
    val cleanTitle = title.trim(); val cleanDescription = description.trim()
    if (cleanTitle.length !in 3..60) return@withContext GatewayResult(error = "Название должно содержать от 3 до 60 символов.")
    if (cleanDescription.length > 280) return@withContext GatewayResult(error = "Описание не должно превышать 280 символов.")
    val response = request("POST", "rest/v1/rpc/create_private_channel", session = session, body = JSONObject().put("p_title", cleanTitle).put("p_description", cleanDescription))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
}


suspend fun SupabaseGateway.createChannelInvite(session: SupabaseSession, channelId: String): GatewayResult<String> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/create_channel_invite", session = session, body = JSONObject().put("p_channel_id", channelId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
}



suspend fun SupabaseGateway.resolveChannelInvite(session: SupabaseSession, code: String): GatewayResult<ChannelInviteResolutionUi> = withContext(Dispatchers.IO) {
    val clean = code.trim().uppercase(Locale.ROOT)
    if (clean.length !in 8..20) return@withContext GatewayResult(error = "Введите корректный код приглашения.")
    val response = request("POST", "rest/v1/rpc/resolve_channel_invite", session, JSONObject().put("p_code", clean))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Приглашение не вернуло данные канала.")
    GatewayResult(value = ChannelInviteResolutionUi(row.optString("channel_id"), row.optString("title"), row.optString("description"), row.optBoolean("subscription_required"), row.optBoolean("is_member")))
}


suspend fun SupabaseGateway.joinChannelByInvite(session: SupabaseSession, code: String): GatewayResult<String> = withContext(Dispatchers.IO) {
    val clean = code.trim().uppercase()
    if (clean.length !in 8..20) return@withContext GatewayResult(error = "Введите корректный код приглашения.")
    val response = request("POST", "rest/v1/rpc/join_channel_by_invite", session = session, body = JSONObject().put("p_code", clean))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
}




suspend fun SupabaseGateway.setChannelSubscriptionRequired(session: SupabaseSession, channelId: String, required: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    if (!channelId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный канал.")
    val response = request("POST", "rest/v1/rpc/set_channel_subscription_required", session,
        JSONObject().put("p_channel_id", channelId).put("p_required", required))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    GatewayResult(value = response.second.trim().equals("true", true))
}


suspend fun SupabaseGateway.loadChannelSubscriptionTiers(session: SupabaseSession, channelId: String): GatewayResult<List<ChannelSubscriptionTierUi>> = withContext(Dispatchers.IO) {
    if (!channelId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный канал.")
    val response = request("GET", "rest/v1/channel_subscription_tiers?select=id,channel_id,title,description,amount_minor,currency,billing_interval,is_active&channel_id=eq.${enc(channelId)}&is_active=eq.true&order=amount_minor.asc", session)
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Не удалось прочитать тарифы канала.")
    GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { ChannelSubscriptionTierUi(
        it.optString("id"), it.optString("channel_id"), it.optString("title"), it.optString("description"),
        it.optLong("amount_minor"), it.optString("currency"), it.optString("billing_interval"), it.optBoolean("is_active")) } })
}


suspend fun SupabaseGateway.createChannelSubscriptionTier(session: SupabaseSession, channelId: String, title: String, description: String, amountMinor: Long, currency: String, interval: String): GatewayResult<String> = withContext(Dispatchers.IO) {
    if (!channelId.matches(Regex("[0-9a-fA-F-]{36}")) || title.trim().length !in 1..80 || description.length > 500 ||
        amountMinor !in 100..100_000_000L || currency !in setOf("EUR", "USD", "GBP", "RUB") || interval !in setOf("month", "year"))
        return@withContext GatewayResult(error = "Проверьте название, сумму, валюту и период тарифа.")
    val response = request("POST", "rest/v1/channel_subscription_tiers", session,
        JSONObject().put("channel_id", channelId).put("title", title.trim()).put("description", description.take(500))
            .put("amount_minor", amountMinor).put("currency", currency).put("billing_interval", interval).put("is_active", true), "return=representation")
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val id = runCatching { JSONArray(response.second).optJSONObject(0)?.optString("id") }.getOrNull()
        ?.takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) }
        ?: return@withContext GatewayResult(error = "Не удалось получить ID тарифа.")
    GatewayResult(value = id)
}


suspend fun SupabaseGateway.createChannelSubscriptionCheckout(session: SupabaseSession, tierId: String, currency: String, idempotencyKey: String): GatewayResult<String> = withContext(Dispatchers.IO) {
    if (!tierId.matches(Regex("[0-9a-fA-F-]{36}")) || !idempotencyKey.matches(Regex("[0-9a-fA-F-]{36}")) || currency !in setOf("EUR", "USD", "GBP", "RUB"))
        return@withContext GatewayResult(error = "Некорректный платный тариф канала.")
    val response = request("POST", "functions/v1/commerce-checkout", session,
        JSONObject().put("action", "channel_subscription").put("channel_tier_id", tierId).put("currency", currency).put("idempotency_key", idempotencyKey))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val link = runCatching { JSONObject(response.second).optString("checkout_url") }.getOrNull()
        ?.takeIf { it.startsWith("https://checkout.stripe.com/") }
        ?: return@withContext GatewayResult(error = "Stripe не вернул безопасную ссылку оплаты.")
    GatewayResult(value = link)
}


suspend fun SupabaseGateway.updateChannelDetails(session: SupabaseSession, channelId: String, title: String, description: String, isPrivate: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val cleanTitle = title.trim()
    val cleanDescription = description.trim()
    if (cleanTitle.length !in 3..60) return@withContext GatewayResult(error = "Название должно содержать от 3 до 60 символов.")
    if (cleanDescription.length > 280) return@withContext GatewayResult(error = "Описание не должно превышать 280 символов.")
    val response = request("POST", "rest/v1/rpc/update_channel_details", session = session, body = JSONObject()
        .put("p_channel_id", channelId).put("p_title", cleanTitle).put("p_description", cleanDescription)
        .put("p_visibility", if (isPrivate) "private" else "public"))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.transferChannelOwnership(session: SupabaseSession, channelId: String, username: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val cleanUsername = username.trim().removePrefix("@")
    if (cleanUsername.length !in 2..32) return@withContext GatewayResult(error = "Укажите корректный username участника.")
    val response = request("POST", "rest/v1/rpc/transfer_channel_ownership", session = session, body = JSONObject()
        .put("p_channel_id", channelId).put("p_new_owner_username", cleanUsername))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.deleteChannel(session: SupabaseSession, channelId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/delete_channel", session = session, body = JSONObject().put("p_channel_id", channelId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.createChannel(session: SupabaseSession, title: String, description: String): GatewayResult<String> = withContext(Dispatchers.IO) {
    val cleanTitle = title.trim(); val cleanDescription = description.trim()
    if (cleanTitle.length !in 3..60) return@withContext GatewayResult(error = "Название должно содержать от 3 до 60 символов.")
    if (cleanDescription.length > 280) return@withContext GatewayResult(error = "Описание не должно превышать 280 символов.")
    val response = request("POST", "rest/v1/rpc/create_public_channel", session = session, body = JSONObject().put("p_title", cleanTitle).put("p_description", cleanDescription))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
}


suspend fun SupabaseGateway.joinChannel(session: SupabaseSession, channelId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/join_public_channel", session = session, body = JSONObject().put("p_channel_id", channelId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.loadChannelMessages(session: SupabaseSession, channelId: String): GatewayResult<List<ChannelMessageUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_channel_messages", session = session, body = JSONObject().put("p_channel_id", channelId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать сообщения канала.") }
    val allMediaPaths: List<String> = buildList {
        for (rowIndex in 0 until array.length()) {
            val media = array.optJSONObject(rowIndex)?.optJSONArray("media_items") ?: continue
            for (mediaIndex in 0 until media.length()) {
                val path = media.optJSONObject(mediaIndex)?.optString("path")?.takeIf { it.isNotBlank() && it != "null" }
                if (path != null) add(path)
            }
        }
    }.distinct()
    val signedMediaUrls = if (allMediaPaths.isNotEmpty()) {
        val signed = createSignedChannelMediaUrls(session, allMediaPaths)
        signed.value ?: return@withContext GatewayResult(error = signed.error ?: "Не удалось открыть медиа канала.")
    } else emptyMap()
    GatewayResult(value = (0 until array.length()).mapNotNull messageLoop@ { i ->
        val row = array.optJSONObject(i) ?: return@messageLoop null
        val mediaJson = row.optJSONArray("media_items") ?: JSONArray()
        val media = (0 until mediaJson.length()).mapNotNull mediaLoop@ { mediaIndex ->
            val item = mediaJson.optJSONObject(mediaIndex) ?: return@mediaLoop null
            val path = item.optString("path").takeIf { it.isNotBlank() && it != "null" } ?: return@mediaLoop null
            val signedUrl = signedMediaUrls[path] ?: return@mediaLoop null
            val mime = item.optString("mime_type", "application/octet-stream")
            ChannelMediaUi(signedUrl, mime)
        }
        val pollId = row.optString("poll_id").takeIf { it.isNotBlank() && it != "null" }
        val poll = pollId?.let { id ->
            val optionsJson = row.optJSONArray("poll_options") ?: JSONArray()
            val options = (0 until optionsJson.length()).mapNotNull optionLoop@ { optionIndex ->
                val option = optionsJson.optJSONObject(optionIndex) ?: return@optionLoop null
                ChannelPollOptionUi(option.optString("option_id"), option.optString("text"), option.optInt("votes"), option.optBoolean("voted_by_me"))
            }
            ChannelPollUi(id, row.optString("poll_question", row.optString("body")), row.optBoolean("poll_closed"), options,
                row.optString("my_option_id").takeIf { it.isNotBlank() && it != "null" })
        }
        ChannelMessageUi(
            id = row.optString("message_id"), authorName = row.optString("author_name", "Автор"),
            body = row.optString("body"), createdAt = row.optString("created_at"), isPinned = row.optBoolean("is_pinned"),
            mediaItems = media, reactionsCount = row.optInt("likes_count"), likedByMe = row.optBoolean("liked_by_me"),
            commentsCount = row.optInt("comments_count"), viewsCount = row.optInt("views_count"),
            forwardsCount = row.optInt("forwards_count"), poll = poll
        )
    })
}

/** Creates short-lived authenticated URLs for channel media in the private Storage bucket. */
