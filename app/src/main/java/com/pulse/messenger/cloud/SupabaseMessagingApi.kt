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


suspend fun SupabaseGateway.deleteAccount(session: SupabaseSession): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val response = request(
        "POST", "functions/v1/account-management", session = session,
        body = JSONObject().put("action", "delete").put("confirmation", "DELETE")
    )
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val payload = runCatching { JSONObject(response.second) }.getOrNull()
    if (payload?.optBoolean("deleted") == true) GatewayResult(value = Unit)
    else GatewayResult(error = "Сервер не подтвердил удаление аккаунта.")
}


suspend fun SupabaseGateway.upsertProfile(session: SupabaseSession, displayName: String) = withContext(Dispatchers.IO) {
    val body = JSONObject()
        .put("id", session.userId)
        .put("display_name", displayName.ifBlank { session.email.substringBefore('@') })
    request(
        method = "POST",
        path = "rest/v1/profiles?on_conflict=id",
        session = session,
        body = body,
        prefer = "resolution=merge-duplicates,return=minimal"
    )
}


suspend fun SupabaseGateway.loadProfilePreview(session: SupabaseSession, userId: String): GatewayResult<CloudProfile> = withContext(Dispatchers.IO) {
    val response = request(
        "GET", "rest/v1/profiles?select=id,display_name,username&id=eq.${enc(userId)}&limit=1",
        session = session
    )
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Профиль пользователя не найден.")
    GatewayResult(value = CloudProfile(row.optString("id"), row.optString("display_name", "Пользователь"), row.optString("username").takeIf { it.isNotBlank() && it != "null" }))
}


suspend fun SupabaseGateway.loadOwnProfile(session: SupabaseSession): GatewayResult<CloudUserProfile> = withContext(Dispatchers.IO) {
    val response = request(
        "GET",
        "rest/v1/profiles?select=id,display_name,username,bio,avatar_url&id=eq.${enc(session.userId)}&limit=1",
        session = session
    )
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Профиль ещё не создан. Повторите вход или выполните SQL-миграцию.")
    GatewayResult(value = row.toCloudUserProfile())
}


suspend fun SupabaseGateway.updateOwnProfile(
    session: SupabaseSession,
    displayName: String,
    username: String,
    bio: String
): GatewayResult<CloudUserProfile> = withContext(Dispatchers.IO) {
    val cleanName = displayName.trim()
    val cleanUsername = ProfileRules.normalizeUsername(username)
    val cleanBio = bio.trim()
    ProfileRules.validateDisplayName(cleanName)?.let { return@withContext GatewayResult(error = it) }
    ProfileRules.validateUsername(cleanUsername)?.let { return@withContext GatewayResult(error = it) }
    ProfileRules.validateBio(cleanBio)?.let { return@withContext GatewayResult(error = it) }
    val body = JSONObject()
        .put("display_name", cleanName)
        .put("username", cleanUsername)
        .put("bio", cleanBio.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
    val response = request(
        "PATCH", "rest/v1/profiles?id=eq.${enc(session.userId)}",
        session = session, body = body, prefer = "return=representation"
    )
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Сервер не вернул обновлённый профиль.")
    GatewayResult(value = row.toCloudUserProfile())
}


suspend fun SupabaseGateway.uploadProfileAvatar(
    session: SupabaseSession,
    fileName: String,
    mimeType: String,
    bytes: ByteArray
): GatewayResult<CloudUserProfile> = withContext(Dispatchers.IO) {
    if (bytes.isEmpty()) return@withContext GatewayResult(error = "Файл изображения пустой.")
    if (bytes.size > 5 * 1024 * 1024) return@withContext GatewayResult(error = "Аватар должен быть не больше 5 МБ.")
    if (!mimeType.startsWith("image/")) return@withContext GatewayResult(error = "Для аватара выберите изображение.")
    val ext = when (mimeType.lowercase(Locale.ROOT)) {
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        else -> "jpg"
    }
    val objectName = "${session.userId}/${java.util.UUID.randomUUID()}.$ext"
    val encoded = objectName.split('/').joinToString("/") { enc(it) }
    val uploadRequest = Request.Builder()
        .url(projectUrl.trimEnd('/') + "/storage/v1/object/pulse-avatars/$encoded")
        .header("apikey", publishableKey)
        .header("Authorization", "Bearer ${session.accessToken}")
        .header("x-upsert", "true")
        .header("Content-Type", mimeType)
        .post(bytes.toRequestBody(mimeType.toMediaType()))
        .build()
    val uploadResult = try {
        mediaUploadClient.newCall(uploadRequest).execute().use { it.code to (it.body?.string().orEmpty()) }
    } catch (error: Exception) {
        0 to (error.message ?: "Ошибка загрузки аватара")
    }
    if (uploadResult.first !in 200..299) return@withContext GatewayResult(error = errorMessage(uploadResult.second))
    val publicUrl = projectUrl.trimEnd('/') + "/storage/v1/object/public/pulse-avatars/$encoded"
    val update = request(
        "PATCH", "rest/v1/profiles?id=eq.${enc(session.userId)}",
        session = session,
        body = JSONObject().put("avatar_url", publicUrl),
        prefer = "return=representation"
    )
    if (update.first !in 200..299) return@withContext GatewayResult(error = "Аватар загружен, но профиль не обновлён: ${errorMessage(update.second)}")
    val row = runCatching { JSONArray(update.second).optJSONObject(0) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Не удалось прочитать обновлённый профиль.")
    GatewayResult(value = row.toCloudUserProfile())
}


suspend fun SupabaseGateway.loadGroupPolls(session: SupabaseSession, chatId: String): GatewayResult<List<GroupPollUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_group_polls", session = session, body = JSONObject().put("p_chat_id", chatId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось прочитать опросы.") }
    GatewayResult(value = (0 until array.length()).mapNotNull { i ->
        val row = array.optJSONObject(i) ?: return@mapNotNull null
        val raw = row.optJSONArray("options") ?: JSONArray()
        val opts = (0 until raw.length()).mapNotNull { j ->
            val o = raw.optJSONObject(j) ?: return@mapNotNull null
            GroupPollOptionUi(o.optString("id"), o.optString("text"), o.optInt("votes"), o.optBoolean("voted_by_me"))
        }
        GroupPollUi(row.optString("id"), row.optString("question"), row.optString("created_by"),
            row.optString("created_at"), row.optBoolean("is_closed"), opts, row.optBoolean("is_anonymous"))
    })
}


suspend fun SupabaseGateway.createGroupPoll(session: SupabaseSession, chatId: String, question: String, options: List<String>, anonymous: Boolean = false): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val r = request("POST", "rest/v1/rpc/create_group_poll", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_question", question).put("p_options", JSONArray(options)).put("p_is_anonymous", anonymous))
    if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
}


suspend fun SupabaseGateway.updateGroupPoll(session: SupabaseSession, pollId: String, question: String, options: List<String>, anonymous: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val r = request("POST", "rest/v1/rpc/update_group_poll", session = session,
        body = JSONObject().put("p_poll_id", pollId).put("p_question", question)
            .put("p_options", JSONArray(options)).put("p_is_anonymous", anonymous))
    if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
}


suspend fun SupabaseGateway.deleteGroupPoll(session: SupabaseSession, pollId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val r = request("POST", "rest/v1/rpc/delete_group_poll", session = session,
        body = JSONObject().put("p_poll_id", pollId))
    if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
}


suspend fun SupabaseGateway.voteGroupPoll(session: SupabaseSession, pollId: String, optionId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val r = request("POST", "rest/v1/rpc/vote_group_poll", session = session,
        body = JSONObject().put("p_poll_id", pollId).put("p_option_id", optionId))
    if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
}


suspend fun SupabaseGateway.closeGroupPoll(session: SupabaseSession, pollId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val r = request("POST", "rest/v1/rpc/close_group_poll", session = session, body = JSONObject().put("p_poll_id", pollId))
    if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
}


suspend fun SupabaseGateway.loadGroupEvents(session: SupabaseSession, chatId: String): GatewayResult<List<GroupEventUi>> = withContext(Dispatchers.IO) {
    val r = request("POST", "rest/v1/rpc/list_group_events", session = session, body = JSONObject().put("p_chat_id", chatId))
    if (r.first !in 200..299) return@withContext GatewayResult(error = errorMessage(r.second))
    val a = runCatching { JSONArray(r.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось прочитать события.") }
    GatewayResult(value = (0 until a.length()).mapNotNull { i ->
        val o = a.optJSONObject(i) ?: return@mapNotNull null
        GroupEventUi(o.optString("id"), o.optString("title"), o.optString("description"),
            o.optString("starts_at"), o.optString("created_by"), o.optString("created_at"),
            o.optInt("going_count"), o.optInt("maybe_count"), o.optInt("declined_count"), o.optString("my_status"))
    })
}


suspend fun SupabaseGateway.createGroupEvent(session: SupabaseSession, chatId: String, title: String, description: String, startsAt: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val r = request("POST", "rest/v1/rpc/create_group_event", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_title", title).put("p_description", description).put("p_starts_at", startsAt))
    if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
}


suspend fun SupabaseGateway.updateGroupEvent(session: SupabaseSession, eventId: String, title: String, description: String, startsAt: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val r = request("POST", "rest/v1/rpc/update_group_event", session = session,
        body = JSONObject().put("p_event_id", eventId).put("p_title", title)
            .put("p_description", description).put("p_starts_at", startsAt))
    if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
}


suspend fun SupabaseGateway.respondToGroupEvent(session: SupabaseSession, eventId: String, status: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val r = request("POST", "rest/v1/rpc/respond_group_event", session = session,
        body = JSONObject().put("p_event_id", eventId).put("p_status", status))
    if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
}


suspend fun SupabaseGateway.deleteGroupEvent(session: SupabaseSession, eventId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val r = request("POST", "rest/v1/rpc/delete_group_event", session = session,
        body = JSONObject().put("p_event_id", eventId))
    if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
}


suspend fun SupabaseGateway.loadGroupMembers(session: SupabaseSession, chatId: String): GatewayResult<List<GroupMemberUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_group_members", session = session,
        body = JSONObject().put("p_chat_id", chatId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val array = runCatching { JSONArray(response.second) }.getOrElse {
        return@withContext GatewayResult(error = "Не удалось разобрать участников группы.")
    }
    GatewayResult(value = (0 until array.length()).mapNotNull { i ->
        val row = array.optJSONObject(i) ?: return@mapNotNull null
        GroupMemberUi(row.optString("user_id"), row.optString("display_name", "Пользователь"),
            row.optString("username").takeIf { it.isNotBlank() && it != "null" },
            row.optString("role", "member"), row.optString("joined_at"),
            row.optString("muted_until").takeIf { it.isNotBlank() && it != "null" })
    })
}


suspend fun SupabaseGateway.loadGroupPermissions(session: SupabaseSession, chatId: String): GatewayResult<GroupPermissionsUi> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/get_group_permissions_v2", session = session,
        body = JSONObject().put("p_chat_id", chatId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val row = runCatching { JSONArray(response.second).optJSONObject(0) ?: JSONObject(response.second) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Не удалось прочитать права группы.")
    GatewayResult(value = GroupPermissionsUi(
        membersCanSend = row.optBoolean("members_can_send", true),
        adminsCanEditInfo = row.optBoolean("admins_can_edit_info", true),
        adminsCanPin = row.optBoolean("admins_can_pin", true),
        membersCanSendMedia = row.optBoolean("members_can_send_media", true),
        membersCanCreateTopics = row.optBoolean("members_can_create_topics", true),
        membersCanInvite = row.optBoolean("members_can_invite", false),
        requireJoinApproval = row.optBoolean("require_join_approval", false),
        slowModeSeconds = row.optInt("slow_mode_seconds", 0),
        maxMessagesPer10Seconds = row.optInt("max_messages_per_10s", 8),
        antiSpamEnabled = row.optBoolean("anti_spam_enabled", true)
    ))
}


suspend fun SupabaseGateway.updateGroupPermissions(session: SupabaseSession, chatId: String, permissions: GroupPermissionsUi): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/update_group_permissions_v2", session = session,
        body = JSONObject().put("p_chat_id", chatId)
            .put("p_members_can_send", permissions.membersCanSend)
            .put("p_admins_can_edit_info", permissions.adminsCanEditInfo)
            .put("p_admins_can_pin", permissions.adminsCanPin)
            .put("p_members_can_send_media", permissions.membersCanSendMedia)
            .put("p_members_can_create_topics", permissions.membersCanCreateTopics)
            .put("p_members_can_invite", permissions.membersCanInvite)
            .put("p_require_join_approval", permissions.requireJoinApproval)
            .put("p_slow_mode_seconds", permissions.slowModeSeconds)
            .put("p_max_messages_per_10s", permissions.maxMessagesPer10Seconds)
            .put("p_anti_spam_enabled", permissions.antiSpamEnabled))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.setGroupMemberPermissions(session: SupabaseSession, chatId: String, userId: String, permissions: GroupMemberPermissionUi): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/set_group_member_permissions", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_user_id", userId)
            .put("p_can_send_messages", permissions.canSendMessages)
            .put("p_can_send_media", permissions.canSendMedia)
            .put("p_can_create_topics", permissions.canCreateTopics)
            .put("p_can_invite", permissions.canInvite))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.loadGroupMemberPermissions(session: SupabaseSession, chatId: String, userId: String): GatewayResult<GroupMemberPermissionUi> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/get_group_member_permissions", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_user_id", userId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Не удалось загрузить индивидуальные права.")
    GatewayResult(value = GroupMemberPermissionUi(
        row.optBoolean("can_send_messages", true), row.optBoolean("can_send_media", true),
        row.optBoolean("can_create_topics", true), row.optBoolean("can_invite", false)
    ))
}


suspend fun SupabaseGateway.bulkModerateGroupMembers(session: SupabaseSession, chatId: String, userIds: List<String>, action: String, durationMinutes: Int = 60): GatewayResult<Int> = withContext(Dispatchers.IO) {
    val ids = JSONArray().apply { userIds.distinct().forEach(::put) }
    val response = request("POST", "rest/v1/rpc/bulk_moderate_group_members", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_user_ids", ids)
            .put("p_action", action).put("p_duration_minutes", durationMinutes))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = response.second.trim().trim('"').toIntOrNull() ?: userIds.size)
}


suspend fun SupabaseGateway.listGroupJoinRequests(session: SupabaseSession, chatId: String): GatewayResult<List<GroupJoinRequestUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_group_join_requests", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_limit", 50))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val arr = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать заявки.") }
    GatewayResult(value = (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { row ->
        GroupJoinRequestUi(row.optString("id"), row.optString("user_id"), row.optString("display_name", "Пользователь"),
            row.optString("username").takeIf { it.isNotBlank() && it != "null" }, row.optString("created_at"))
    } })
}


suspend fun SupabaseGateway.reviewGroupJoinRequest(session: SupabaseSession, chatId: String, requestId: String, approve: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/review_group_join_request", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_request_id", requestId).put("p_approve", approve))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.createGroupInviteLink(session: SupabaseSession, chatId: String, expiresInHours: Int = 168, maxUses: Int = 20): GatewayResult<String> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/create_group_invite_link", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_expires_in_hours", expiresInHours).put("p_max_uses", maxUses))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val code = runCatching { JSONArray(response.second).optString(0) }.getOrNull()?.takeIf { it.isNotBlank() && it != "null" }
        ?: response.second.trim().trim('"').takeIf { it.isNotBlank() }
    GatewayResult(value = code)
}



suspend fun SupabaseGateway.listGroupInviteLinks(session: SupabaseSession, chatId: String): GatewayResult<List<GroupInviteUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_group_invite_links", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_limit", 30))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось прочитать приглашения.") }
    GatewayResult(value = (0 until rows.length()).mapNotNull { index -> rows.optJSONObject(index)?.let { row ->
        GroupInviteUi(row.optString("id"), row.optString("created_at"), row.optString("expires_at"),
            row.optInt("max_uses"), row.optInt("uses_count"),
            row.optString("revoked_at").takeIf { it.isNotBlank() && it != "null" })
    } })
}


suspend fun SupabaseGateway.revokeGroupInviteLink(session: SupabaseSession, chatId: String, inviteId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/revoke_group_invite_link", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_invite_id", inviteId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.acceptGroupInvite(session: SupabaseSession, code: String): GatewayResult<String> = withContext(Dispatchers.IO) {
    val clean = code.trim()
    if (!clean.matches(Regex("[A-Fa-f0-9]{48}"))) return@withContext GatewayResult(error = "Код приглашения недействителен.")
    val response = request("POST", "rest/v1/rpc/accept_group_invite", session = session,
        body = JSONObject().put("p_code", clean))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val chatId = runCatching { JSONArray(response.second).optString(0) }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: response.second.trim().trim('"').takeIf { it.isNotBlank() && it != "null" }
    GatewayResult(value = chatId, error = if (chatId == null) "Сервер не вернул группу." else null)
}


suspend fun SupabaseGateway.requestGroupJoin(session: SupabaseSession, chatId: String): GatewayResult<String> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/request_group_join", session = session, body = JSONObject().put("p_chat_id", chatId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val requestId = runCatching { JSONArray(response.second).optString(0) }.getOrNull()
        ?.takeIf { it.isNotBlank() && it != "null" }
        ?: response.second.trim().trim('"').takeIf { it.isNotBlank() && it != "null" }
    GatewayResult(value = requestId)
}


suspend fun SupabaseGateway.reportGroupMessage(session: SupabaseSession, chatId: String, messageId: String, reason: String, details: String = ""): GatewayResult<String> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/report_group_message", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_message_id", messageId).put("p_reason", reason).put("p_details", details.take(1000)))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val reportId = runCatching { JSONArray(response.second).optString(0) }.getOrNull()
        ?.takeIf { it.isNotBlank() && it != "null" }
        ?: response.second.trim().trim('"').takeIf { it.isNotBlank() && it != "null" }
    GatewayResult(value = reportId)
}


suspend fun SupabaseGateway.reportGroupMember(session: SupabaseSession, chatId: String, userId: String, reason: String, details: String = ""): GatewayResult<String> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/report_group_member", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_user_id", userId).put("p_reason", reason).put("p_details", details.take(1000)))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val reportId = runCatching { JSONArray(response.second).optString(0) }.getOrNull()
        ?.takeIf { it.isNotBlank() && it != "null" }
        ?: response.second.trim().trim('"').takeIf { it.isNotBlank() && it != "null" }
    GatewayResult(value = reportId, error = if (reportId == null) "Сервер не вернул идентификатор жалобы." else null)
}


suspend fun SupabaseGateway.listGroupReports(session: SupabaseSession, chatId: String): GatewayResult<List<GroupReportUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_group_reports", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_limit", 50))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val arr = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать жалобы.") }
    GatewayResult(value = (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { row ->
        GroupReportUi(row.optString("id"), row.optString("message_id").takeIf { it.isNotBlank() && it != "null" },
            row.optString("reported_user_id").takeIf { it.isNotBlank() && it != "null" }, row.optString("reporter_name"),
            row.optString("reported_user_name").takeIf { it.isNotBlank() && it != "null" },
            row.optString("reason"), row.optString("details"), row.optString("status"), row.optString("created_at"),
            row.optString("review_note"))
    } })
}


suspend fun SupabaseGateway.reviewGroupReport(
    session: SupabaseSession, chatId: String, reportId: String, status: String, reviewNote: String = ""
): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/review_group_report", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_report_id", reportId)
            .put("p_status", status).put("p_review_note", reviewNote.take(1000)))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}

/** Resolves effective topic-creation permission for the current member, including owner overrides. */

suspend fun SupabaseGateway.canCurrentUserCreateGroupTopics(session: SupabaseSession, chatId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/group_member_can_create_topics", session = session,
        body = JSONObject().put("p_chat_id", chatId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = response.second.trim().equals("true", ignoreCase = true))
}

/** Resolves the current user's effective invite permission, including per-member overrides. */

suspend fun SupabaseGateway.canCurrentUserInviteToGroup(session: SupabaseSession, chatId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/group_member_can_invite", session = session,
        body = JSONObject().put("p_chat_id", chatId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = response.second.trim().equals("true", ignoreCase = true))
}


suspend fun SupabaseGateway.listGroupTopics(session: SupabaseSession, chatId: String): GatewayResult<List<GroupTopicUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_group_topics", session = session, body = JSONObject().put("p_chat_id", chatId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val arr = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать темы группы.") }
    GatewayResult(value = (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { row ->
        GroupTopicUi(row.optString("id"), row.optString("title"), row.optString("description"), row.optString("created_by"),
            row.optString("created_at"), row.optBoolean("is_closed"), row.optLong("message_count"),
            row.optString("last_message_at").takeIf { it.isNotBlank() && it != "null" },
            row.optString("notification_mode", "all"), row.optBoolean("is_pinned"), row.optLong("unread_count"))
    } })
}


suspend fun SupabaseGateway.createGroupTopic(session: SupabaseSession, chatId: String, title: String, description: String = ""): GatewayResult<String> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/create_group_topic", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_title", title.trim()).put("p_description", description.trim()))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = runCatching { JSONArray(response.second).optString(0) }.getOrNull()?.takeIf { it.isNotBlank() })
}


suspend fun SupabaseGateway.setGroupTopicPreferences(
    session: SupabaseSession, chatId: String, topicId: String,
    notificationMode: String? = null, pinned: Boolean? = null
): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val body = JSONObject().put("p_chat_id", chatId).put("p_topic_id", topicId)
    body.put("p_notification_mode", notificationMode ?: JSONObject.NULL)
    body.put("p_is_pinned", pinned ?: JSONObject.NULL)
    val response = request("POST", "rest/v1/rpc/set_group_topic_preferences", session = session, body = body)
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.markGroupTopicRead(session: SupabaseSession, chatId: String, topicId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/mark_group_topic_read", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_topic_id", topicId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.updateGroupTopic(
    session: SupabaseSession, chatId: String, topicId: String, title: String, description: String
): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/update_group_topic", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_topic_id", topicId)
            .put("p_title", title.trim()).put("p_description", description.trim()))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.setGroupTopicClosed(session: SupabaseSession, chatId: String, topicId: String, closed: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/set_group_topic_closed", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_topic_id", topicId).put("p_closed", closed))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.deleteGroupTopic(session: SupabaseSession, chatId: String, topicId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/delete_group_topic", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_topic_id", topicId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.loadGroupTopicMessages(
    session: SupabaseSession, chatId: String, topicId: String, threadRootId: String? = null,
    beforeCreatedAt: String? = null
): GatewayResult<List<MessageUi>> = withContext(Dispatchers.IO) {
    val e2eState = isE2EChatActive(session, chatId)
    if (e2eState.error != null) return@withContext GatewayResult(error = e2eState.error, statusCode = e2eState.statusCode)
    if (e2eState.value == true) return@withContext GatewayResult(
        error = "Сообщения темы защищены E2E и недоступны этому клиенту для расшифровки.", statusCode = 409
    )
    val threadFilter = if (threadRootId.isNullOrBlank()) "thread_root_id=is.null" else "thread_root_id=eq.${enc(threadRootId)}"
    val beforeFilter = beforeCreatedAt?.takeIf { it.isNotBlank() }?.let { "&created_at=lt.${enc(it)}" }.orEmpty()
    // Fetch newest-first, then reverse for chronological Compose rendering. A timestamp cursor
    // avoids offset pagination shifting when new messages arrive while the user is scrolling.
    val response = request("GET", "rest/v1/messages?select=id,body,sender_id,created_at,message_type,reply_to,edited_at,deleted_at,client_message_id,topic_id,thread_root_id,view_once,revision,expires_at,archived_sender_name,archived_reactions,is_archive_import,message_attachments(id,storage_path,file_name,mime_type,size_bytes),message_receipts(user_id,delivered_at,read_at),message_reactions(user_id,reaction),pinned_messages(id),message_locations(latitude,longitude,accuracy_m,label),pulse_bot_message_markup(reply_markup)&chat_id=eq.${enc(chatId)}&topic_id=eq.${enc(topicId)}&$threadFilter$beforeFilter&order=created_at.desc&limit=100", session = session)
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val arr = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось прочитать сообщения темы.") }
    GatewayResult(value = (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.toCloudMessage(session.userId, messageSequence.getAndIncrement()) }.asReversed())
}



suspend fun SupabaseGateway.setGroupMemberRestriction(
    session: SupabaseSession, chatId: String, userId: String, durationMinutes: Int?
): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val body = JSONObject().put("p_chat_id", chatId).put("p_user_id", userId)
    if (durationMinutes == null) body.put("p_duration_minutes", JSONObject.NULL)
    else body.put("p_duration_minutes", durationMinutes)
    val response = request("POST", "rest/v1/rpc/set_group_member_restriction", session = session, body = body)
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.loadGroupAdminActions(session: SupabaseSession, chatId: String): GatewayResult<List<GroupAdminActionUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_group_admin_actions", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_limit", 100))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val array = runCatching { JSONArray(response.second) }.getOrElse {
        return@withContext GatewayResult(error = "Не удалось прочитать журнал действий.")
    }
    GatewayResult(value = (0 until array.length()).mapNotNull { i ->
        val row = array.optJSONObject(i) ?: return@mapNotNull null
        GroupAdminActionUi(
            row.optString("actor_name", "Администратор"),
            row.optString("target_name", "Участник"),
            row.optString("action", ""),
            row.optString("created_at", ""),
            row.optString("details").takeIf { it.isNotBlank() && it != "null" }
        )
    })
}


suspend fun SupabaseGateway.addGroupMember(session: SupabaseSession, chatId: String, username: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/add_group_member", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_username", username.trim().removePrefix("@")))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.setGroupMemberRole(session: SupabaseSession, chatId: String, userId: String, role: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/set_group_member_role", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_user_id", userId).put("p_role", role))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.removeGroupMember(session: SupabaseSession, chatId: String, userId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/remove_group_member", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_user_id", userId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.renameGroup(session: SupabaseSession, chatId: String, title: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/rename_group", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_title", title.trim()))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.leaveGroup(session: SupabaseSession, chatId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/leave_group", session = session,
        body = JSONObject().put("p_chat_id", chatId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.searchEverything(session: SupabaseSession, query: String): GatewayResult<List<GlobalSearchResultUi>> = withContext(Dispatchers.IO) {
    val clean = query.trim()
    if (clean.length < 2) return@withContext GatewayResult(value = emptyList())
    val response = request("POST", "rest/v1/rpc/search_pulse", session = session,
        body = JSONObject().put("p_query", clean).put("p_limit", 80))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val array = runCatching { JSONArray(response.second) }.getOrElse {
        return@withContext GatewayResult(error = "Не удалось разобрать результаты поиска.")
    }
    val candidateParentIds = (0 until array.length()).mapNotNull { index ->
        array.optJSONObject(index)?.optString("parent_id")?.takeIf { it.isNotBlank() && it != "null" }
    }.toSet()
    val activeE2e = activeE2EChatIds(session, candidateParentIds)
    val protectedChats = activeE2e.value ?: return@withContext GatewayResult(error = activeE2e.error ?: "Не удалось проверить E2E-чаты.", statusCode = activeE2e.statusCode)
    // Hidden state is per-user metadata. Do not return hidden chat names/previews from
    // global search while the caller has not completed that chat's separate PIN gate.
    val hiddenChats = linkedSetOf<String>()
    var hiddenOffset = 0
    while (true) {
        val hiddenResponse = request("GET", "rest/v1/chat_user_settings?select=chat_id&user_id=eq.${enc(session.userId)}&is_hidden=eq.true&order=chat_id.asc&limit=500&offset=$hiddenOffset", session)
        if (hiddenResponse.first !in 200..299) return@withContext GatewayResult(
            error = "Не удалось проверить список скрытых чатов; глобальный поиск временно закрыт для защиты приватности.",
            statusCode = hiddenResponse.first
        )
        val hiddenRows = runCatching { JSONArray(hiddenResponse.second) }.getOrElse {
            return@withContext GatewayResult(error = "Не удалось проверить настройки скрытых чатов.")
        }
        for (rowIndex in 0 until hiddenRows.length()) {
            hiddenRows.optJSONObject(rowIndex)?.optString("chat_id")?.takeIf { id -> id.isNotBlank() && id != "null" }?.let(hiddenChats::add)
        }
        if (hiddenRows.length() < 500) break
        hiddenOffset += 500
        if (hiddenOffset > 50_000) return@withContext GatewayResult(error = "Слишком много скрытых чатов; глобальный поиск закрыт для защиты приватности.")
    }
    GatewayResult(value = (0 until array.length()).mapNotNull { i ->
        val row = array.optJSONObject(i) ?: return@mapNotNull null
        val parentId = row.optString("parent_id").takeIf { it.isNotBlank() && it != "null" }
        val resultId = row.optString("result_id")
        val resultType = row.optString("result_type")
        if ((parentId != null && parentId in protectedChats) || (parentId != null && parentId in hiddenChats) ||
            (resultType == "chat" && resultId in hiddenChats)) return@mapNotNull null
        GlobalSearchResultUi(
            type = row.optString("result_type"), id = row.optString("result_id"),
            title = row.optString("title"), subtitle = row.optString("subtitle"),
            preview = row.optString("preview"), createdAt = row.optString("created_at"),
            parentId = parentId
        )
    })
}

/** Loads the signed-in user's recent global-search queries from Supabase. */
