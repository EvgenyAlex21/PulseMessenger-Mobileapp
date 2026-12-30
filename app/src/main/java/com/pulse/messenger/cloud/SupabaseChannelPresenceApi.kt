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


suspend fun SupabaseGateway.sendChannelMessageWithMedia(session: SupabaseSession, channelId: String, body: String, files: List<ChannelUpload>): GatewayResult<String> = withContext(Dispatchers.IO) {
    if (files.isEmpty() || files.size > 10) return@withContext GatewayResult(error = "Выберите от 1 до 10 медиафайлов.")
    if (body.length > 2000) return@withContext GatewayResult(error = "Подпись не должна превышать 2000 символов.")
    val mediaItems = JSONArray()
    val uploadedPaths = mutableListOf<String>()
    for (file in files) {
        val mime = file.mimeType.lowercase(Locale.ROOT).substringBefore(';')
        val isImage = mime in setOf("image/jpeg", "image/png", "image/webp", "image/gif", "image/avif")
        val isVideo = mime in setOf("video/mp4", "video/webm", "video/quicktime")
        val maxBytes = if (isVideo) 60 * 1024 * 1024 else 15 * 1024 * 1024
        if (!isImage && !isVideo) return@withContext GatewayResult(error = "Формат ${file.fileName} не поддерживается.")
        if (file.bytes.isEmpty() || file.bytes.size > maxBytes) return@withContext GatewayResult(error = "Недопустимый размер файла ${file.fileName}.")
        val extension = when (mime) {
            "image/jpeg" -> "jpg"; "image/png" -> "png"; "image/webp" -> "webp"; "image/gif" -> "gif"
            "image/avif" -> "avif"; "video/mp4" -> "mp4"; "video/webm" -> "webm"; "video/quicktime" -> "mov"
            else -> "bin"
        }
        val path = "${session.userId}/$channelId/${java.util.UUID.randomUUID()}.$extension"
        val encodedPath = path.split('/').joinToString("/") { enc(it) }
        val uploadRequest = Request.Builder()
            .url(projectUrl.trimEnd('/') + "/storage/v1/object/pulse-channel-media/$encodedPath")
            .header("apikey", publishableKey).header("Authorization", "Bearer ${session.accessToken}")
            .header("Content-Type", mime).header("x-upsert", "false")
            .post(file.bytes.toRequestBody(mime.toMediaType())).build()
        val upload = try { client.newCall(uploadRequest).execute().use { it.code to (it.body?.string().orEmpty()) } }
            catch (e: Exception) { 0 to (e.message ?: "Ошибка загрузки медиа") }
        if (upload.first !in 200..299) {
            deleteChannelMediaObjects(session, uploadedPaths)
            return@withContext GatewayResult(error = "Не удалось загрузить ${file.fileName}: ${errorMessage(upload.second)}")
        }
        uploadedPaths += path
        mediaItems.put(JSONObject().put("path", path).put("mime_type", mime).put("file_name", file.fileName.take(120)))
    }
    val response = request("POST", "rest/v1/rpc/send_channel_message_with_media", session = session,
        body = JSONObject().put("p_channel_id", channelId).put("p_body", body.trim()).put("p_media_items", mediaItems))
    if (response.first !in 200..299) {
        deleteChannelMediaObjects(session, uploadedPaths)
        return@withContext GatewayResult(error = "Не удалось создать публикацию: ${errorMessage(response.second)}")
    }
    GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
}

/** Best-effort cleanup for files uploaded before a later file/RPC failed. */

suspend fun SupabaseGateway.toggleChannelPostReaction(session: SupabaseSession, channelId: String, messageId: String, reaction: String = "like"): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/toggle_channel_post_reaction", session = session,
        body = JSONObject().put("p_channel_id", channelId).put("p_message_id", messageId).put("p_reaction", reaction))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = response.second.trim().equals("true", true))
}


suspend fun SupabaseGateway.loadChannelPostComments(session: SupabaseSession, channelId: String, messageId: String): GatewayResult<List<ChannelCommentUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_channel_post_comments", session = session,
        body = JSONObject().put("p_channel_id", channelId).put("p_message_id", messageId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать комментарии.") }
    GatewayResult(value = (0 until rows.length()).mapNotNull { index ->
        val row = rows.optJSONObject(index) ?: return@mapNotNull null
        ChannelCommentUi(row.optString("comment_id"), row.optString("author_name", "Пользователь"),
            row.optString("username").takeIf { it.isNotBlank() && it != "null" }, row.optString("body"), row.optString("created_at"),
            row.optString("parent_comment_id").takeIf { it.isNotBlank() && it != "null" })
    })
}


suspend fun SupabaseGateway.createChannelPostComment(session: SupabaseSession, channelId: String, messageId: String, body: String): GatewayResult<String> = withContext(Dispatchers.IO) {
    val clean = body.trim()
    if (clean.isBlank() || clean.length > 1000) return@withContext GatewayResult(error = "Комментарий должен содержать от 1 до 1000 символов.")
    val response = request("POST", "rest/v1/rpc/create_channel_post_comment", session = session,
        body = JSONObject().put("p_channel_id", channelId).put("p_message_id", messageId).put("p_body", clean).put("p_parent_comment_id", JSONObject.NULL))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
}


suspend fun SupabaseGateway.createChannelPoll(session: SupabaseSession, channelId: String, question: String, options: List<String>): GatewayResult<String> = withContext(Dispatchers.IO) {
    val cleanOptions = options.map { it.trim() }.filter { it.isNotBlank() }
    if (question.trim().length !in 3..300 || cleanOptions.size !in 2..10) return@withContext GatewayResult(error = "Укажите вопрос и от 2 до 10 вариантов ответа.")
    val response = request("POST", "rest/v1/rpc/create_channel_poll", session = session,
        body = JSONObject().put("p_channel_id", channelId).put("p_question", question.trim()).put("p_options", JSONArray(cleanOptions)))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
}


suspend fun SupabaseGateway.voteChannelPoll(session: SupabaseSession, channelId: String, pollId: String, optionId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/vote_channel_poll", session = session,
        body = JSONObject().put("p_channel_id", channelId).put("p_poll_id", pollId).put("p_option_id", optionId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.closeChannelPoll(session: SupabaseSession, channelId: String, pollId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/close_channel_poll", session = session,
        body = JSONObject().put("p_channel_id", channelId).put("p_poll_id", pollId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.recordChannelPostViews(session: SupabaseSession, channelId: String, messageIds: List<String>): GatewayResult<Int> = withContext(Dispatchers.IO) {
    if (messageIds.isEmpty()) return@withContext GatewayResult(value = 0)
    val response = request("POST", "rest/v1/rpc/record_channel_post_views", session = session,
        body = JSONObject().put("p_channel_id", channelId).put("p_message_ids", JSONArray(messageIds)))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = response.second.trim().toIntOrNull() ?: 0)
}


suspend fun SupabaseGateway.recordChannelPostForward(session: SupabaseSession, channelId: String, messageId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/record_channel_post_forward", session = session,
        body = JSONObject().put("p_channel_id", channelId).put("p_message_id", messageId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.scheduleChannelMessage(session: SupabaseSession, channelId: String, body: String, scheduledAt: String): GatewayResult<String> = withContext(Dispatchers.IO) {
    val clean = body.trim()
    if (clean.isBlank() || clean.length > 2000) return@withContext GatewayResult(error = "Текст должен содержать от 1 до 2000 символов.")
    val response = request("POST", "rest/v1/rpc/schedule_channel_message", session = session,
        body = JSONObject().put("p_channel_id", channelId).put("p_body", clean).put("p_scheduled_at", scheduledAt))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
}


suspend fun SupabaseGateway.loadScheduledChannelMessages(session: SupabaseSession, channelId: String): GatewayResult<List<ChannelScheduledPostUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_scheduled_channel_messages", session = session, body = JSONObject().put("p_channel_id", channelId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать отложенные публикации.") }
    GatewayResult(value = (0 until rows.length()).mapNotNull { index ->
        val row = rows.optJSONObject(index) ?: return@mapNotNull null
        ChannelScheduledPostUi(row.optString("message_id"), row.optString("body"), row.optString("scheduled_at"), row.optString("author_name"))
    })
}


suspend fun SupabaseGateway.cancelScheduledChannelMessage(session: SupabaseSession, channelId: String, messageId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/cancel_scheduled_channel_message", session = session,
        body = JSONObject().put("p_channel_id", channelId).put("p_message_id", messageId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.loadChannelStatistics(session: SupabaseSession, channelId: String, days: Int = 30): GatewayResult<ChannelStatisticsUi> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/get_channel_analytics_detailed", session = session,
        body = JSONObject().put("p_channel_id", channelId).put("p_days", days))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val json = runCatching { JSONObject(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать статистику канала.") }
    val dailyJson = json.optJSONArray("daily") ?: JSONArray()
    val daily = (0 until dailyJson.length()).mapNotNull { index ->
        val row = dailyJson.optJSONObject(index) ?: return@mapNotNull null
        ChannelDailyStatUi(row.optString("day"), row.optInt("joins", row.optInt("followers")), row.optInt("views"), row.optInt("forwards"), row.optInt("joins"), row.optInt("leaves"))
    }
    val topJson = json.optJSONArray("top_posts") ?: JSONArray()
    val top = (0 until topJson.length()).mapNotNull { index ->
        val row = topJson.optJSONObject(index) ?: return@mapNotNull null
        ChannelTopPostStatUi(row.optString("message_id"), row.optString("body"), row.optInt("views"), row.optInt("forwards"))
    }
    val sourcesJson = json.optJSONArray("join_sources") ?: JSONArray()
    val sources = (0 until sourcesJson.length()).mapNotNull { i -> sourcesJson.optJSONObject(i)?.let { ChannelJoinSourceUi(it.optString("source"), it.optInt("count")) } }
    GatewayResult(value = ChannelStatisticsUi(json.optInt("followers_count"), json.optInt("posts_count"), json.optInt("views_total"), json.optInt("forwards_total"), daily, top,
        json.optInt("unique_reach"), json.optInt("active_members_7d"), json.optDouble("retention_7d"), sources))
}


fun SupabaseGateway.publicChannelUrl(channelId: String): String = projectUrl.trimEnd('/') + "/functions/v1/public-channel?id=" + enc(channelId)


suspend fun SupabaseGateway.loadChannelAdminActions(session: SupabaseSession, channelId: String): GatewayResult<List<ChannelAdminActionUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_channel_admin_actions", session = session,
        body = JSONObject().put("p_channel_id", channelId).put("p_limit", 50))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать журнал управления каналом.") }
    GatewayResult(value = (0 until rows.length()).mapNotNull { index ->
        val row = rows.optJSONObject(index) ?: return@mapNotNull null
        ChannelAdminActionUi(row.optString("actor_name"), row.optString("target_name"), row.optString("action"),
            row.optString("details").takeIf { it.isNotBlank() && it != "null" }, row.optString("created_at"))
    })
}


suspend fun SupabaseGateway.setChannelMemberRole(session: SupabaseSession, channelId: String, userId: String, role: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    if (role !in setOf("admin", "editor", "member")) return@withContext GatewayResult(error = "Недопустимая роль участника.")
    val response = request("POST", "rest/v1/rpc/set_channel_member_role", session = session,
        body = JSONObject().put("p_channel_id", channelId).put("p_user_id", userId).put("p_role", role))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.setChannelMessagePinned(session: SupabaseSession, channelId: String, messageId: String, pinned: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/set_channel_message_pinned", session = session, body = JSONObject().put("p_channel_id", channelId).put("p_message_id", messageId).put("p_pinned", pinned))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.deleteChannelMessage(session: SupabaseSession, channelId: String, messageId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/delete_channel_message", session = session, body = JSONObject().put("p_channel_id", channelId).put("p_message_id", messageId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.revokeChannelInvite(session: SupabaseSession, channelId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/revoke_channel_invite", session = session, body = JSONObject().put("p_channel_id", channelId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.sendChannelMessage(session: SupabaseSession, channelId: String, body: String): GatewayResult<String> = withContext(Dispatchers.IO) {
    val clean = body.trim()
    if (clean.isBlank()) return@withContext GatewayResult(error = "Введите текст публикации.")
    if (clean.length > 2000) return@withContext GatewayResult(error = "Сообщение не должно превышать 2000 символов.")
    val response = request("POST", "rest/v1/rpc/send_channel_message", session = session, body = JSONObject().put("p_channel_id", channelId).put("p_body", clean))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
}



suspend fun SupabaseGateway.loadChannelMembers(session: SupabaseSession, channelId: String): GatewayResult<List<ChannelMemberUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_channel_members", session = session, body = JSONObject().put("p_channel_id", channelId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать список участников.") }
    GatewayResult(value = (0 until array.length()).mapNotNull { i ->
        val row = array.optJSONObject(i) ?: return@mapNotNull null
        ChannelMemberUi(row.optString("member_id"), row.optString("display_name", "Пользователь"), row.optString("username").takeIf { it.isNotBlank() && it != "null" }, row.optString("role", "member"))
    })
}


suspend fun SupabaseGateway.setChannelMemberAdmin(session: SupabaseSession, channelId: String, userId: String, makeAdmin: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/set_channel_member_role", session = session, body = JSONObject()
        .put("p_channel_id", channelId).put("p_user_id", userId).put("p_role", if (makeAdmin) "admin" else "member"))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.removeChannelMember(session: SupabaseSession, channelId: String, userId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/remove_channel_member", session = session, body = JSONObject()
        .put("p_channel_id", channelId).put("p_user_id", userId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.leaveChannel(session: SupabaseSession, channelId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/leave_channel", session = session, body = JSONObject().put("p_channel_id", channelId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.createChat(session: SupabaseSession, type: String, title: String?, memberIds: List<String>): GatewayResult<String> = withContext(Dispatchers.IO) {
    val body = JSONObject()
        .put("p_type", type)
        .put("p_title", title ?: JSONObject.NULL)
        .put("p_member_ids", JSONArray(memberIds))
    val response = request("POST", "rest/v1/rpc/create_chat", session = session, body = body)
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val id = response.second.trim().trim('"')
    GatewayResult(value = id.takeIf { it.isNotBlank() })
}


suspend fun SupabaseGateway.loadPrivacySettings(session: SupabaseSession): GatewayResult<PresencePrivacy> = withContext(Dispatchers.IO) {
    val response = request(
        "GET", "rest/v1/user_presence?select=show_online_status,show_last_seen&user_id=eq.${enc(session.userId)}&limit=1",
        session = session
    )
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
    GatewayResult(value = PresencePrivacy(
        showOnlineStatus = row?.optBoolean("show_online_status", true) ?: true,
        showLastSeen = row?.optBoolean("show_last_seen", true) ?: true
    ))
}


suspend fun SupabaseGateway.markOffline(session: SupabaseSession): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val now = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
    val response = request(
        "PATCH", "rest/v1/user_presence?user_id=eq.${enc(session.userId)}",
        session = session,
        body = JSONObject().put("is_online", false).put("last_seen_at", now),
        prefer = "return=minimal"
    )
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
}


suspend fun SupabaseGateway.updatePresence(
    session: SupabaseSession,
    isOnline: Boolean,
    showOnlineStatus: Boolean = true,
    showLastSeen: Boolean = true
): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val now = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
    val response = request(
        "POST", "rest/v1/user_presence?on_conflict=user_id", session = session,
        body = JSONObject()
            .put("user_id", session.userId)
            .put("is_online", isOnline)
            .put("last_seen_at", now)
            .put("show_online_status", showOnlineStatus)
            .put("show_last_seen", showLastSeen),
        prefer = "resolution=merge-duplicates,return=minimal"
    )
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
}


data class GroupRoomCreated(val id: String, val livekitRoom: String)

data class GroupRoomToken(val roomId: String, val token: String, val serverUrl: String, val roomName: String, val expiresIn: Long)

data class GroupCallParticipantAdmin(
    val userId: String,
    val displayName: String,
    val role: String,
    val microphoneMuted: Boolean
)

data class GroupCallManagementData(
    val canManage: Boolean,
    val canPromote: Boolean,
    val participants: List<GroupCallParticipantAdmin>
)

