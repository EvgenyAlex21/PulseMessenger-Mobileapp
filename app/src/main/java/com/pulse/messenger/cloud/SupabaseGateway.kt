package com.pulse.messenger.cloud

import com.pulse.messenger.data.AttachmentUi
import com.pulse.messenger.data.ChatKind
import com.pulse.messenger.data.ChatUi
import com.pulse.messenger.data.MessageUi
import com.pulse.messenger.data.MessageReaction
import com.pulse.messenger.data.DeliveryStatus
import com.pulse.messenger.data.CallHistoryItem
import com.pulse.messenger.data.ProfileRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong


data class TurnCredentials(val urls: List<String>, val username: String, val credential: String)

sealed class AuthOutcome {
    data class SignedIn(val session: SupabaseSession) : AuthOutcome()
    data class NeedsEmailConfirmation(val message: String) : AuthOutcome()
    data class Failed(val message: String) : AuthOutcome()
}

data class CloudProfile(val id: String, val displayName: String, val username: String?)
data class FriendUi(val id: String, val displayName: String, val username: String?, val avatarUrl: String? = null)
data class FriendRequestUi(val requestId: String, val user: FriendUi, val incoming: Boolean)
data class SocialPostUi(val id: String, val authorId: String, val authorName: String, val username: String?, val body: String, val createdAt: String, val likes: Int, val likedByMe: Boolean, val mediaUrl: String? = null, val mediaType: String? = null)
data class SocialCommentUi(val id: String, val authorName: String, val username: String?, val body: String, val createdAt: String)
data class StoryUi(val id: String, val authorId: String, val authorName: String, val username: String?, val mediaUrl: String, val createdAt: String, val expiresAt: String, val viewedByMe: Boolean, val viewsCount: Int)
data class ChannelUi(val id: String, val title: String, val description: String, val ownerName: String, val isMember: Boolean, val membersCount: Int, val canPost: Boolean, val isPrivate: Boolean = false)
data class ChannelMessageUi(val id: String, val authorName: String, val body: String, val createdAt: String, val isPinned: Boolean = false)
data class ChannelMemberUi(val userId: String, val displayName: String, val username: String?, val role: String)
data class AppNotificationUi(val id: String, val type: String, val title: String, val body: String, val targetId: String?, val isRead: Boolean, val createdAt: String)
data class NotificationPreferenceUi(val eventType: String, val enabled: Boolean)
data class GroupMemberUi(
    val userId: String, val displayName: String, val username: String?, val role: String,
    val joinedAt: String, val mutedUntil: String? = null
)
data class GroupPollOptionUi(val id: String, val text: String, val votes: Int, val votedByMe: Boolean)
data class GroupPollUi(val id: String, val question: String, val createdBy: String, val createdAt: String, val isClosed: Boolean, val options: List<GroupPollOptionUi>, val isAnonymous: Boolean = false)
data class GroupEventUi(val id: String, val title: String, val description: String, val startsAt: String, val createdBy: String, val createdAt: String, val goingCount: Int = 0, val maybeCount: Int = 0, val declinedCount: Int = 0, val myStatus: String = "")
data class GroupAdminActionUi(
    val actorName: String, val targetName: String, val action: String, val createdAt: String, val details: String?
)
data class GroupPermissionsUi(
    val membersCanSend: Boolean = true,
    val adminsCanEditInfo: Boolean = true,
    val adminsCanPin: Boolean = true
)
data class GlobalSearchResultUi(
    val type: String, val id: String, val title: String, val subtitle: String,
    val preview: String, val createdAt: String, val parentId: String?
)
data class CloudUserProfile(
    val id: String,
    val displayName: String,
    val username: String?,
    val bio: String?,
    val avatarUrl: String?
)
data class PresencePrivacy(val showOnlineStatus: Boolean = true, val showLastSeen: Boolean = true)

data class GatewayResult<T>(val value: T? = null, val error: String? = null) {
    val isSuccess: Boolean get() = error == null && value != null
}

/** Supabase REST/Auth client. The publishable/anon key is public; never put service_role here. */
class SupabaseGateway(
    private val projectUrl: String,
    private val publishableKey: String
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val messageSequence = AtomicLong(1)
    private val typingSequence = AtomicLong(1000)

    val isConfigured: Boolean
        get() = projectUrl.startsWith("https://") && publishableKey.isNotBlank()

    suspend fun signIn(email: String, password: String): AuthOutcome = withContext(Dispatchers.IO) {
        val body = JSONObject().put("email", email.trim()).put("password", password)
        val response = request("POST", "auth/v1/token?grant_type=password", body = body)
        if (response.first !in 200..299) return@withContext AuthOutcome.Failed(errorMessage(response.second))
        val session = parseSession(response.second)
            ?: return@withContext AuthOutcome.Failed("Сервер не вернул токен сессии.")
        AuthOutcome.SignedIn(session)
    }

    suspend fun signUp(email: String, password: String, displayName: String): AuthOutcome = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("email", email.trim())
            .put("password", password)
            .put("data", JSONObject().put("display_name", displayName.trim()))
        val response = request("POST", "auth/v1/signup", body = body)
        if (response.first !in 200..299) return@withContext AuthOutcome.Failed(errorMessage(response.second))
        val session = parseSession(response.second)
        if (session != null) {
            upsertProfile(session, displayName)
            AuthOutcome.SignedIn(session)
        } else {
            AuthOutcome.NeedsEmailConfirmation("Аккаунт создан. Подтвердите адрес электронной почты по ссылке из письма, затем войдите.")
        }
    }

    suspend fun refresh(session: SupabaseSession): GatewayResult<SupabaseSession> = withContext(Dispatchers.IO) {
        val body = JSONObject().put("refresh_token", session.refreshToken)
        val response = request("POST", "auth/v1/token?grant_type=refresh_token", body = body)
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = parseSession(response.second))
    }

    suspend fun signOut(session: SupabaseSession) = withContext(Dispatchers.IO) {
        request("POST", "auth/v1/logout", session = session)
    }

    suspend fun upsertProfile(session: SupabaseSession, displayName: String) = withContext(Dispatchers.IO) {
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

    suspend fun loadProfilePreview(session: SupabaseSession, userId: String): GatewayResult<CloudProfile> = withContext(Dispatchers.IO) {
        val response = request(
            "GET", "rest/v1/profiles?select=id,display_name,username&id=eq.${enc(userId)}&limit=1",
            session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Профиль пользователя не найден.")
        GatewayResult(value = CloudProfile(row.optString("id"), row.optString("display_name", "Пользователь"), row.optString("username").takeIf { it.isNotBlank() && it != "null" }))
    }

    suspend fun loadOwnProfile(session: SupabaseSession): GatewayResult<CloudUserProfile> = withContext(Dispatchers.IO) {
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

    suspend fun updateOwnProfile(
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

    suspend fun uploadProfileAvatar(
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
            .header("x-upsert", "false")
            .header("Content-Type", mimeType)
            .post(bytes.toRequestBody(mimeType.toMediaType()))
            .build()
        val uploadResult = try {
            client.newCall(uploadRequest).execute().use { it.code to (it.body?.string().orEmpty()) }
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

    suspend fun loadGroupPolls(session: SupabaseSession, chatId: String): GatewayResult<List<GroupPollUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_group_polls", session = session, body = JSONObject().put("p_chat_id", chatId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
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

    suspend fun createGroupPoll(session: SupabaseSession, chatId: String, question: String, options: List<String>, anonymous: Boolean = false): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val r = request("POST", "rest/v1/rpc/create_group_poll", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_question", question).put("p_options", JSONArray(options)).put("p_is_anonymous", anonymous))
        if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
    }

    suspend fun updateGroupPoll(session: SupabaseSession, pollId: String, question: String, options: List<String>, anonymous: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val r = request("POST", "rest/v1/rpc/update_group_poll", session = session,
            body = JSONObject().put("p_poll_id", pollId).put("p_question", question)
                .put("p_options", JSONArray(options)).put("p_is_anonymous", anonymous))
        if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
    }

    suspend fun deleteGroupPoll(session: SupabaseSession, pollId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val r = request("POST", "rest/v1/rpc/delete_group_poll", session = session,
            body = JSONObject().put("p_poll_id", pollId))
        if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
    }

    suspend fun voteGroupPoll(session: SupabaseSession, pollId: String, optionId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val r = request("POST", "rest/v1/rpc/vote_group_poll", session = session,
            body = JSONObject().put("p_poll_id", pollId).put("p_option_id", optionId))
        if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
    }

    suspend fun closeGroupPoll(session: SupabaseSession, pollId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val r = request("POST", "rest/v1/rpc/close_group_poll", session = session, body = JSONObject().put("p_poll_id", pollId))
        if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
    }

    suspend fun loadGroupEvents(session: SupabaseSession, chatId: String): GatewayResult<List<GroupEventUi>> = withContext(Dispatchers.IO) {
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

    suspend fun createGroupEvent(session: SupabaseSession, chatId: String, title: String, description: String, startsAt: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val r = request("POST", "rest/v1/rpc/create_group_event", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_title", title).put("p_description", description).put("p_starts_at", startsAt))
        if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
    }

    suspend fun updateGroupEvent(session: SupabaseSession, eventId: String, title: String, description: String, startsAt: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val r = request("POST", "rest/v1/rpc/update_group_event", session = session,
            body = JSONObject().put("p_event_id", eventId).put("p_title", title)
                .put("p_description", description).put("p_starts_at", startsAt))
        if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
    }

    suspend fun respondToGroupEvent(session: SupabaseSession, eventId: String, status: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val r = request("POST", "rest/v1/rpc/respond_group_event", session = session,
            body = JSONObject().put("p_event_id", eventId).put("p_status", status))
        if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
    }

    suspend fun deleteGroupEvent(session: SupabaseSession, eventId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val r = request("POST", "rest/v1/rpc/delete_group_event", session = session,
            body = JSONObject().put("p_event_id", eventId))
        if (r.first !in 200..299) GatewayResult(error = errorMessage(r.second)) else GatewayResult(value = true)
    }

    suspend fun loadGroupMembers(session: SupabaseSession, chatId: String): GatewayResult<List<GroupMemberUi>> = withContext(Dispatchers.IO) {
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

    suspend fun loadGroupPermissions(session: SupabaseSession, chatId: String): GatewayResult<GroupPermissionsUi> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/get_group_permissions", session = session,
            body = JSONObject().put("p_chat_id", chatId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val row = runCatching { JSONArray(response.second).optJSONObject(0) ?: JSONObject(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Не удалось прочитать права группы.")
        GatewayResult(value = GroupPermissionsUi(
            row.optBoolean("members_can_send", true),
            row.optBoolean("admins_can_edit_info", true),
            row.optBoolean("admins_can_pin", true)
        ))
    }

    suspend fun updateGroupPermissions(session: SupabaseSession, chatId: String, permissions: GroupPermissionsUi): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/update_group_permissions", session = session,
            body = JSONObject().put("p_chat_id", chatId)
                .put("p_members_can_send", permissions.membersCanSend)
                .put("p_admins_can_edit_info", permissions.adminsCanEditInfo)
                .put("p_admins_can_pin", permissions.adminsCanPin))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun setGroupMemberRestriction(
        session: SupabaseSession, chatId: String, userId: String, durationMinutes: Int?
    ): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val body = JSONObject().put("p_chat_id", chatId).put("p_user_id", userId)
        if (durationMinutes == null) body.put("p_duration_minutes", JSONObject.NULL)
        else body.put("p_duration_minutes", durationMinutes)
        val response = request("POST", "rest/v1/rpc/set_group_member_restriction", session = session, body = body)
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun loadGroupAdminActions(session: SupabaseSession, chatId: String): GatewayResult<List<GroupAdminActionUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_group_admin_actions", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_limit", 20))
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

    suspend fun addGroupMember(session: SupabaseSession, chatId: String, username: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/add_group_member", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_username", username.trim().removePrefix("@")))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun setGroupMemberRole(session: SupabaseSession, chatId: String, userId: String, role: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/set_group_member_role", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_user_id", userId).put("p_role", role))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun removeGroupMember(session: SupabaseSession, chatId: String, userId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/remove_group_member", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_user_id", userId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun renameGroup(session: SupabaseSession, chatId: String, title: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/rename_group", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_title", title.trim()))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun leaveGroup(session: SupabaseSession, chatId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/leave_group", session = session,
            body = JSONObject().put("p_chat_id", chatId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun searchEverything(session: SupabaseSession, query: String): GatewayResult<List<GlobalSearchResultUi>> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.length < 2) return@withContext GatewayResult(value = emptyList())
        val response = request("POST", "rest/v1/rpc/search_pulse", session = session,
            body = JSONObject().put("p_query", clean).put("p_limit", 80))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse {
            return@withContext GatewayResult(error = "Не удалось разобрать результаты поиска.")
        }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            GlobalSearchResultUi(
                type = row.optString("result_type"), id = row.optString("result_id"),
                title = row.optString("title"), subtitle = row.optString("subtitle"),
                preview = row.optString("preview"), createdAt = row.optString("created_at"),
                parentId = row.optString("parent_id").takeIf { it.isNotBlank() && it != "null" }
            )
        })
    }

    /**
     * Searches Pulse with optional message filters. Calendar dates are converted
     * from the device timezone to ISO-8601 boundaries before the Supabase RPC.
     */
    suspend fun searchEverythingAdvanced(
        session: SupabaseSession,
        query: String,
        fromDate: String? = null,
        toDate: String? = null,
        authorQuery: String? = null,
        messageType: String? = null,
        minSizeBytes: Long? = null,
        maxSizeBytes: Long? = null,
        sortMode: String = "relevance",
        pageSize: Int = 51,
        offset: Int = 0
    ): GatewayResult<List<GlobalSearchResultUi>> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.length < 2) return@withContext GatewayResult(value = emptyList())

        val fromTimestamp = fromDate?.let { localDateBoundary(it, endOfDay = false) }
        val toTimestamp = toDate?.let { localDateBoundary(it, endOfDay = true) }
        if ((fromDate != null && fromTimestamp == null) || (toDate != null && toTimestamp == null)) {
            return@withContext GatewayResult(error = "Некорректная дата фильтра.")
        }

        val body = JSONObject()
            .put("p_query", clean)
            .put("p_from", fromTimestamp ?: JSONObject.NULL)
            .put("p_to", toTimestamp ?: JSONObject.NULL)
            .put("p_author_query", authorQuery?.trim()?.removePrefix("@")?.takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
            .put("p_message_type", messageType?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
            .put("p_min_size", minSizeBytes ?: JSONObject.NULL)
            .put("p_max_size", maxSizeBytes ?: JSONObject.NULL)
            .put("p_limit", pageSize.coerceIn(1, 100))
            .put("p_offset", offset.coerceAtLeast(0))
            .put("p_sort_mode", if (sortMode == "newest") "newest" else "relevance")

        val response = request("POST", "rest/v1/rpc/search_pulse_advanced", session = session, body = body)
        if (response.first !in 200..299) {
            return@withContext GatewayResult(error = errorMessage(response.second))
        }
        val array = runCatching { JSONArray(response.second) }.getOrElse {
            return@withContext GatewayResult(error = "Не удалось разобрать результаты поиска.")
        }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            GlobalSearchResultUi(
                type = row.optString("result_type"), id = row.optString("result_id"),
                title = row.optString("title"), subtitle = row.optString("subtitle"),
                preview = row.optString("preview"), createdAt = row.optString("created_at"),
                parentId = row.optString("parent_id").takeIf { it.isNotBlank() && it != "null" }
            )
        })
    }

    private fun localDateBoundary(date: String, endOfDay: Boolean): String? {
        val parser = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
        val parsed = runCatching { parser.parse(date) }.getOrNull() ?: return null
        val calendar = Calendar.getInstance().apply {
            time = parsed
            if (endOfDay) add(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US)
            .format(calendar.time)
    }

    suspend fun loadChats(session: SupabaseSession): GatewayResult<List<ChatUi>> = withContext(Dispatchers.IO) {
        val path = "rest/v1/chats?select=id,type,title,created_at,chat_members(user_id,role),messages(id,body,sender_id,created_at,message_type,message_receipts(user_id,delivered_at,read_at))" +
            "&order=created_at.desc&messages.order=created_at.desc&messages.limit=1"
        val chatsResponse = request("GET", path, session = session)
        if (chatsResponse.first !in 200..299) {
            return@withContext GatewayResult(error = errorMessage(chatsResponse.second))
        }
        val profilesResponse = request("GET", "rest/v1/profiles?select=id,display_name,username", session = session)
        val profiles = if (profilesResponse.first in 200..299) runCatching { JSONArray(profilesResponse.second) }.getOrNull() else null
        val names = mutableMapOf<String, String>()
        if (profiles != null) {
            for (i in 0 until profiles.length()) {
                val profile = profiles.optJSONObject(i) ?: continue
                names[profile.optString("id")] = profile.optString("display_name").ifBlank { profile.optString("username") }
            }
        }
        val array = runCatching { JSONArray(chatsResponse.second) }.getOrElse {
            return@withContext GatewayResult(error = "Не удалось разобрать список чатов.")
        }
        val result = mutableListOf<ChatUi>()
        for (i in 0 until array.length()) {
            val row = array.optJSONObject(i) ?: continue
            val members = row.optJSONArray("chat_members") ?: JSONArray()
            var otherUserId: String? = null
            for (j in 0 until members.length()) {
                val memberId = members.optJSONObject(j)?.optString("user_id") ?: continue
                if (memberId != session.userId) { otherUserId = memberId; break }
            }
            val kind = when (row.optString("type")) {
                "group" -> ChatKind.GROUP
                "channel" -> ChatKind.CHANNEL
                else -> ChatKind.PERSONAL
            }
            val title = row.optString("title").takeIf { it.isNotBlank() }
                ?: otherUserId?.let { names[it] }?.takeIf { it.isNotBlank() }
                ?: "Личный чат"
            val latest = row.optJSONArray("messages")?.optJSONObject(0)
            val latestBody = latest?.optString("body")?.takeIf { it.isNotBlank() && it != "null" }
            val latestText = latestBody ?: when (latest?.optString("message_type")) {
                "image" -> "Фотография"
                "video" -> "Видео"
                "audio" -> "Аудио"
                "voice" -> "Голосовое сообщение"
                "file" -> "Файл"
                else -> "Нет сообщений"
            }
            val latestTime = latest?.optString("created_at")?.let(::formatCloudTime) ?: formatCloudTime(row.optString("created_at"))
            val latestMessage = latest?.toCloudMessage(session.userId, messageSequence.getAndIncrement())
            result += ChatUi(
                id = row.optString("id"),
                title = title,
                initials = title.split(" ").take(2).mapNotNull { it.firstOrNull()?.toString() }.joinToString("").uppercase().ifBlank { "Ч" },
                subtitle = if (kind == ChatKind.PERSONAL) "Личный чат" else if (kind == ChatKind.GROUP) "Группа" else "Канал",
                lastMessage = latestText,
                time = latestTime,
                kind = kind,
                messages = latestMessage?.let(::listOf) ?: emptyList(),
                otherUserId = otherUserId
            )
        }
        val presenceIds = result.filter { it.kind == ChatKind.PERSONAL }.mapNotNull { it.otherUserId }.distinct()
        if (presenceIds.isNotEmpty()) {
            val inFilter = presenceIds.joinToString(",")
            val presenceResponse = request(
                "GET", "rest/v1/user_presence?select=user_id,is_online,last_seen_at,show_online_status,show_last_seen&user_id=in.($inFilter)",
                session = session
            )
            if (presenceResponse.first in 200..299) {
                val presenceRows = runCatching { JSONArray(presenceResponse.second) }.getOrNull()
                if (presenceRows != null) {
                    val presenceMap = mutableMapOf<String, JSONObject>()
                    for (index in 0 until presenceRows.length()) {
                        val presence = presenceRows.optJSONObject(index) ?: continue
                        presenceMap[presence.optString("user_id")] = presence
                    }
                    val now = System.currentTimeMillis()
                    for (index in result.indices) {
                        val chat = result[index]
                        if (chat.kind != ChatKind.PERSONAL) continue
                        val presence = chat.otherUserId?.let { presenceMap[it] } ?: continue
                        val heartbeat = parseCloudEpoch(presence.optString("last_seen_at"))
                        val privacyAllows = presence.optBoolean("show_online_status", true)
                        val online = privacyAllows && presence.optBoolean("is_online") && heartbeat > now - 90_000L
                        val lastSeenAllowed = presence.optBoolean("show_last_seen", true)
                        result[index] = chat.copy(
                            online = online,
                            subtitle = when {
                                online -> "в сети"
                                lastSeenAllowed && heartbeat > 0L -> "был(а) ${formatRelativePresence(heartbeat)}"
                                else -> "не в сети"
                            }
                        )
                    }
                }
            }
        }
        GatewayResult(value = result)
    }

    suspend fun loadMessages(session: SupabaseSession, chatId: String): GatewayResult<List<MessageUi>> =
        loadMessagePage(session, chatId, beforeCreatedAt = null, pageSize = 50)

    /**
     * Searches message bodies across the full accessible history of one chat.
     * Results are bounded to keep the response and UI work predictable.
     */
    suspend fun searchChatMessages(
        session: SupabaseSession,
        chatId: String,
        query: String,
        limit: Int = 100
    ): GatewayResult<List<MessageUi>> = withContext(Dispatchers.IO) {
        val normalized = query.trim()
        if (normalized.length < 2) {
            return@withContext GatewayResult(error = "Введите минимум два символа для поиска.")
        }
        val escaped = normalized.replace("%", "\\%").replace("_", "\\_")
        val response = request(
            "GET",
            "rest/v1/messages?select=id,body,sender_id,created_at,message_type,reply_to,edited_at,deleted_at,message_attachments(id,storage_path,file_name,mime_type,size_bytes),message_receipts(user_id,delivered_at,read_at),message_reactions(user_id,reaction),pinned_messages(id)&chat_id=eq.${enc(chatId)}&body=ilike.*${enc(escaped)}*&order=created_at.desc&limit=${limit.coerceIn(1, 200)}",
            session = session
        )
        if (response.first !in 200..299) {
            return@withContext GatewayResult(error = errorMessage(response.second))
        }
        val rows = runCatching { JSONArray(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Не удалось разобрать результаты поиска.")
        val found = (0 until rows.length()).mapNotNull { index ->
            rows.optJSONObject(index)?.toCloudMessage(session.userId, messageSequence.getAndIncrement())
        }.asReversed()
        GatewayResult(value = found)
    }


    /**
     * Loads one message by its server id. Used when a reply points to a message
     * outside the currently loaded history window.
     */
    suspend fun loadMessageById(
        session: SupabaseSession,
        chatId: String,
        messageId: String
    ): GatewayResult<MessageUi> = withContext(Dispatchers.IO) {
        val response = request(
            "GET",
            "rest/v1/messages?select=id,body,sender_id,created_at,message_type,reply_to,edited_at,deleted_at,message_attachments(id,storage_path,file_name,mime_type,size_bytes),message_receipts(user_id,delivered_at,read_at),message_reactions(user_id,reaction),pinned_messages(id)&chat_id=eq.${enc(chatId)}&id=eq.${enc(messageId)}&limit=1",
            session = session
        )
        if (response.first !in 200..299) {
            return@withContext GatewayResult(error = errorMessage(response.second))
        }
        val rows = runCatching { JSONArray(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Не удалось разобрать сообщение.")
        val row = rows.optJSONObject(0)
            ?: return@withContext GatewayResult(error = "Исходное сообщение недоступно в этом чате.")
        val message = row.toCloudMessage(session.userId, messageSequence.getAndIncrement())
        val senderId = row.optString("sender_id")
        var authorName = if (senderId == session.userId) "Вы" else "Участник"
        if (senderId.isNotBlank() && senderId != session.userId) {
            val profileResponse = request(
                "GET",
                "rest/v1/profiles?select=id,display_name,username&id=eq.${enc(senderId)}&limit=1",
                session = session
            )
            if (profileResponse.first in 200..299) {
                val profiles = runCatching { JSONArray(profileResponse.second) }.getOrNull()
                val profile = profiles?.optJSONObject(0)
                authorName = profile?.optString("display_name").orEmpty()
                    .ifBlank { profile?.optString("username").orEmpty() }
                    .ifBlank { authorName }
            }
        }
        GatewayResult(value = message.copy(replyAuthorName = authorName))
    }

    suspend fun loadOlderMessages(
        session: SupabaseSession,
        chatId: String,
        beforeCreatedAt: String,
        pageSize: Int = 50
    ): GatewayResult<List<MessageUi>> =
        loadMessagePage(session, chatId, beforeCreatedAt, pageSize.coerceIn(10, 100))

    private suspend fun loadMessagePage(
        session: SupabaseSession,
        chatId: String,
        beforeCreatedAt: String?,
        pageSize: Int
    ): GatewayResult<List<MessageUi>> = withContext(Dispatchers.IO) {
        val cursorFilter = beforeCreatedAt?.let { "&created_at=lt.${enc(it)}" } ?: ""
        val response = request(
            "GET",
            "rest/v1/messages?select=id,body,sender_id,created_at,message_type,reply_to,edited_at,deleted_at,message_attachments(id,storage_path,file_name,mime_type,size_bytes),message_receipts(user_id,delivered_at,read_at),message_reactions(user_id,reaction),pinned_messages(id)&chat_id=eq.${enc(chatId)}$cursorFilter&order=created_at.desc&limit=$pageSize",
            session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse {
            return@withContext GatewayResult(error = "Не удалось разобрать историю сообщений.")
        }
        val newestFirst = (0 until array.length()).mapNotNull { i ->
            array.optJSONObject(i)?.toCloudMessage(session.userId, messageSequence.getAndIncrement())
        }
        val messages = newestFirst.asReversed()
        val previews = messages.associateBy { it.serverId }
        val missingReplyIds = messages.mapNotNull { it.replyToServerId }
            .filterNot { it in previews }
            .distinct()
        if (missingReplyIds.isNotEmpty()) {
            // Resolve quoted messages outside the current 50-message page.
            // Keep the lookup scoped to this chat; RLS remains authoritative.
            val idsFilter = missingReplyIds.joinToString(",") { enc(it) }
            val parentResponse = request(
                "GET",
                "rest/v1/messages?select=id,body,sender_id,created_at,message_type,reply_to,edited_at,deleted_at,message_attachments(id,storage_path,file_name,mime_type,size_bytes)&chat_id=eq.${enc(chatId)}&id=in.($idsFilter)",
                session = session
            )
            if (parentResponse.first in 200..299) {
                val parentRows = runCatching { JSONArray(parentResponse.second) }.getOrNull()
                if (parentRows != null) {
                    for (index in 0 until parentRows.length()) {
                        val parent = parentRows.optJSONObject(index)
                            ?.toCloudMessage(session.userId, messageSequence.getAndIncrement())
                            ?: continue
                        parent.serverId?.let { previews[it] = parent }
                    }
                }
            }
        }
        // Resolve display names for senders of both visible messages and quoted parents.
        val idsToResolve = (messages + previews.values).mapNotNull { it.serverId }.distinct()
        val messageSenderIds = linkedMapOf<String, String>()
        // Sender ids are collected from the rows directly to avoid relying on profile data in the UI.
        val profileResponse = if (idsToResolve.isNotEmpty()) {
            request(
                "GET",
                "rest/v1/messages?select=id,sender_id&id=in.(${idsToResolve.joinToString(",") { enc(it) }})&chat_id=eq.${enc(chatId)}",
                session = session
            )
        } else null
        if (profileResponse != null && profileResponse.first in 200..299) {
            val rows = runCatching { JSONArray(profileResponse.second) }.getOrNull()
            if (rows != null) for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                messageSenderIds[row.optString("id")] = row.optString("sender_id")
            }
        }
        val distinctSenders = messageSenderIds.values.filter { it.isNotBlank() }.distinct()
        val displayNames = mutableMapOf<String, String>()
        if (distinctSenders.isNotEmpty()) {
            val profilesResponse = request(
                "GET",
                "rest/v1/profiles?select=id,display_name,username&id=in.(${distinctSenders.joinToString(",") { enc(it) }})",
                session = session
            )
            if (profilesResponse.first in 200..299) {
                val rows = runCatching { JSONArray(profilesResponse.second) }.getOrNull()
                if (rows != null) for (index in 0 until rows.length()) {
                    val row = rows.optJSONObject(index) ?: continue
                    val name = row.optString("display_name").ifBlank { row.optString("username") }
                    if (name.isNotBlank()) displayNames[row.optString("id")] = name
                }
            }
        }
        val enrichedMessages = messages.map { message ->
            val senderId = message.serverId?.let { messageSenderIds[it] }
            message.copy(replyAuthorName = senderId?.let { displayNames[it] } ?: if (message.isMine) "Вы" else "Участник")
        }
        val enrichedParents = previews.mapValues { (_, message) ->
            val senderId = message.serverId?.let { messageSenderIds[it] }
            message.copy(replyAuthorName = senderId?.let { displayNames[it] } ?: if (message.isMine) "Вы" else "Участник")
        }
        val withReplyPreview = enrichedMessages.map { message ->
            val parent = message.replyToServerId?.let { enrichedParents[it] }
            val preview = parent?.text
                ?: message.replyToServerId?.let { "Исходное сообщение недоступно" }
            message.copy(
                replyPreview = preview,
                replyAuthorName = parent?.replyAuthorName ?: message.replyAuthorName
            )
        }
        GatewayResult(value = withReplyPreview)
    }

    suspend fun markChatRead(session: SupabaseSession, chatId: String) = withContext(Dispatchers.IO) {
        request("POST", "rest/v1/rpc/mark_chat_read", session = session, body = JSONObject().put("p_chat_id", chatId))
        val readAt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date())
        request(
            "PATCH",
            "rest/v1/chat_members?chat_id=eq.${enc(chatId)}&user_id=eq.${enc(session.userId)}",
            session = session,
            body = JSONObject().put("last_read_at", readAt),
            prefer = "return=minimal"
        )
    }

    suspend fun markChatDelivered(session: SupabaseSession, chatId: String) = withContext(Dispatchers.IO) {
        request("POST", "rest/v1/rpc/mark_chat_delivered", session = session, body = JSONObject().put("p_chat_id", chatId))
    }

    suspend fun markAllChatsDelivered(session: SupabaseSession) = withContext(Dispatchers.IO) {
        request("POST", "rest/v1/rpc/mark_all_chats_delivered", session = session)
    }

    suspend fun registerPushToken(session: SupabaseSession, token: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val response = request(
            "POST", "rest/v1/push_tokens?on_conflict=token", session = session,
            body = JSONObject().put("token", token).put("user_id", session.userId).put("platform", "android"),
            prefer = "resolution=merge-duplicates,return=minimal"
        )
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    suspend fun removePushToken(session: SupabaseSession, token: String) = withContext(Dispatchers.IO) {
        request("DELETE", "rest/v1/push_tokens?token=eq.${enc(token)}&user_id=eq.${enc(session.userId)}", session = session)
    }

    suspend fun sendMessage(
        session: SupabaseSession,
        chatId: String,
        text: String,
        replyToServerId: String? = null
    ): GatewayResult<MessageUi> = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("chat_id", chatId)
            .put("sender_id", session.userId)
            .put("body", text)
            .put("message_type", "text")
        if (!replyToServerId.isNullOrBlank()) body.put("reply_to", replyToServerId)
        val response = request(
            "POST",
            "rest/v1/messages?select=id,body,sender_id,created_at,message_type,reply_to",
            session = session,
            body = body,
            prefer = "return=representation"
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Сервер не вернул созданное сообщение.")
        GatewayResult(value = row.toCloudMessage(session.userId, messageSequence.getAndIncrement()))
    }

    suspend fun editMessage(session: SupabaseSession, messageServerId: String, text: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val editedAt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
        val response = request(
            "PATCH", "rest/v1/messages?id=eq.${enc(messageServerId)}&sender_id=eq.${enc(session.userId)}",
            session = session,
            body = JSONObject().put("body", text).put("edited_at", editedAt),
            prefer = "return=minimal"
        )
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    suspend fun moderateDeleteGroupMessage(
        session: SupabaseSession, chatId: String, messageServerId: String
    ): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val response = request(
            "POST", "rest/v1/rpc/moderate_delete_group_message", session = session,
            body = JSONObject().put("p_chat_id", chatId).put("p_message_id", messageServerId)
        )
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
        else GatewayResult(value = Unit)
    }

    suspend fun deleteMessage(session: SupabaseSession, messageServerId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val deletedAt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
        val response = request(
            "PATCH", "rest/v1/messages?id=eq.${enc(messageServerId)}&sender_id=eq.${enc(session.userId)}",
            session = session,
            body = JSONObject().put("deleted_at", deletedAt).put("body", "Сообщение удалено"),
            prefer = "return=minimal"
        )
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    suspend fun toggleReaction(session: SupabaseSession, messageServerId: String, emoji: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val filter = "message_id=eq.${enc(messageServerId)}&user_id=eq.${enc(session.userId)}&reaction=eq.${enc(emoji)}"
        val existing = request("GET", "rest/v1/message_reactions?$filter&select=message_id", session = session)
        if (existing.first !in 200..299) return@withContext GatewayResult(error = errorMessage(existing.second))
        val rows = runCatching { JSONArray(existing.second) }.getOrNull() ?: JSONArray()
        val response = if (rows.length() > 0) {
            request("DELETE", "rest/v1/message_reactions?$filter", session = session)
        } else {
            request(
                "POST", "rest/v1/message_reactions", session = session,
                body = JSONObject().put("message_id", messageServerId).put("user_id", session.userId).put("reaction", emoji),
                prefer = "return=minimal"
            )
        }
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    suspend fun setPinned(session: SupabaseSession, chatId: String, messageServerId: String, pinned: Boolean): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val chatResponse = request("GET", "rest/v1/chats?id=eq.${enc(chatId)}&select=type", session = session)
        if (chatResponse.first !in 200..299) return@withContext GatewayResult(error = errorMessage(chatResponse.second))
        val isGroup = runCatching { JSONArray(chatResponse.second).optJSONObject(0)?.optString("type") == "group" }.getOrDefault(false)
        if (isGroup) {
            val response = request(
                "POST", "rest/v1/rpc/set_group_message_pin", session = session,
                body = JSONObject().put("p_chat_id", chatId).put("p_message_id", messageServerId).put("p_pinned", pinned)
            )
            if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
            else GatewayResult(value = Unit)
        } else {
            val filter = "chat_id=eq.${enc(chatId)}&message_id=eq.${enc(messageServerId)}"
            val response = if (pinned) {
                request(
                    "POST", "rest/v1/pinned_messages", session = session,
                    body = JSONObject().put("chat_id", chatId).put("message_id", messageServerId).put("pinned_by", session.userId),
                    prefer = "return=minimal"
                )
            } else request("DELETE", "rest/v1/pinned_messages?$filter", session = session)
            if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
        }
    }

    /** Uploads a file to the private Storage bucket, then creates the message and attachment row. */
    suspend fun sendAttachment(
        session: SupabaseSession,
        chatId: String,
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
        messageType: String
    ): GatewayResult<MessageUi> = withContext(Dispatchers.IO) {
        if (bytes.isEmpty()) return@withContext GatewayResult(error = "Файл пустой.")
        if (bytes.size > 30 * 1024 * 1024) return@withContext GatewayResult(error = "Максимальный размер файла — 30 МБ.")
        if (messageType !in setOf("image", "video", "audio", "file", "voice")) {
            return@withContext GatewayResult(error = "Неподдерживаемый тип вложения.")
        }
        val safeName = fileName.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^\\p{L}\\p{N}._-]"), "_").take(90).ifBlank { "attachment" }
        val extension = safeName.substringAfterLast('.', "").takeIf { it.isNotBlank() }?.let { ".$it" }.orEmpty()
        val storagePath = "$chatId/${java.util.UUID.randomUUID()}$extension"
        val encodedPath = storagePath.split('/').joinToString("/") { enc(it) }
        val uploadUrl = projectUrl.trimEnd('/') + "/storage/v1/object/pulse-media/$encodedPath"
        val uploadRequest = Request.Builder()
            .url(uploadUrl)
            .header("apikey", publishableKey)
            .header("Authorization", "Bearer ${session.accessToken}")
            .header("x-upsert", "false")
            .header("Content-Type", mimeType.ifBlank { "application/octet-stream" })
            .post(bytes.toRequestBody((mimeType.ifBlank { "application/octet-stream" }).toMediaType()))
            .build()
        val uploadResult = try {
            client.newCall(uploadRequest).execute().use { it.code to (it.body?.string().orEmpty()) }
        } catch (error: Exception) {
            0 to (error.message ?: "Ошибка загрузки файла")
        }
        if (uploadResult.first !in 200..299) {
            return@withContext GatewayResult(error = errorMessage(uploadResult.second))
        }

        val messageBody = JSONObject()
            .put("chat_id", chatId)
            .put("sender_id", session.userId)
            .put("body", JSONObject.NULL)
            .put("message_type", messageType)
        val messageResponse = request(
            "POST", "rest/v1/messages?select=id,body,sender_id,created_at,message_type",
            session = session, body = messageBody, prefer = "return=representation"
        )
        if (messageResponse.first !in 200..299) {
            return@withContext GatewayResult(error = errorMessage(messageResponse.second))
        }
        val messageRow = runCatching { JSONArray(messageResponse.second).optJSONObject(0) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Сообщение создано, но сервер не вернул его идентификатор.")
        val messageUuid = messageRow.optString("id")
        val attachmentBody = JSONObject()
            .put("message_id", messageUuid)
            .put("storage_path", storagePath)
            .put("file_name", safeName)
            .put("mime_type", mimeType)
            .put("size_bytes", bytes.size)
        val attachmentResponse = request(
            "POST", "rest/v1/message_attachments",
            session = session, body = attachmentBody, prefer = "return=minimal"
        )
        if (attachmentResponse.first !in 200..299) {
            return@withContext GatewayResult(error = "Файл загружен, но не удалось сохранить его связь с сообщением: ${errorMessage(attachmentResponse.second)}")
        }
        val attachment = AttachmentUi(
            id = "", storagePath = storagePath, fileName = safeName,
            mimeType = mimeType, sizeBytes = bytes.size.toLong()
        )
        GatewayResult(value = messageRow.toCloudMessage(session.userId, messageSequence.getAndIncrement()).copy(attachment = attachment))
    }

    /** Copies an attachment the current user can access into another chat, preserving the original file type. */
    suspend fun forwardAttachment(
        session: SupabaseSession,
        sourceStoragePath: String,
        targetChatId: String,
        fileName: String,
        mimeType: String,
        messageType: String
    ): GatewayResult<MessageUi> = withContext(Dispatchers.IO) {
        val signed = createSignedAttachmentUrl(session, sourceStoragePath)
        val url = signed.value ?: return@withContext GatewayResult(error = signed.error ?: "Не удалось получить доступ к исходному файлу.")
        val download = try {
            client.newCall(Request.Builder().url(url).get().build()).execute().use { response ->
                if (!response.isSuccessful) return@use null
                response.body?.bytes()
            }
        } catch (_: Exception) { null }
        if (download == null || download.isEmpty()) {
            return@withContext GatewayResult(error = "Не удалось скачать исходное вложение для пересылки.")
        }
        sendAttachment(session, targetChatId, fileName, mimeType, download, messageType)
    }

    /** Creates a short-lived URL for a private object. Default expiry is 30 minutes. */
    suspend fun createSignedAttachmentUrl(session: SupabaseSession, storagePath: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        val encodedPath = storagePath.split('/').joinToString("/") { enc(it) }
        val response = request(
            "POST", "storage/v1/object/sign/pulse-media/$encodedPath",
            session = session, body = JSONObject().put("expiresIn", 1800)
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val signedPath = runCatching { JSONObject(response.second).optString("signedURL") }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: return@withContext GatewayResult(error = "Storage не вернул ссылку на файл.")
        val fullUrl = when {
            signedPath.startsWith("https://") -> signedPath
            signedPath.startsWith("/storage/v1/") -> projectUrl.trimEnd('/') + signedPath
            signedPath.startsWith("/") -> projectUrl.trimEnd('/') + "/storage/v1" + signedPath
            else -> projectUrl.trimEnd('/') + "/storage/v1/" + signedPath
        }
        GatewayResult(value = fullUrl)
    }

    suspend fun searchProfiles(session: SupabaseSession, query: String): GatewayResult<List<CloudProfile>> = withContext(Dispatchers.IO) {
        val clean = query.trim().replace(Regex("[^\\p{L}\\p{N}_ .-]"), " ").trim().take(40)
        if (clean.length < 2) return@withContext GatewayResult(value = emptyList())
        val filter = "(display_name.ilike.*$clean*,username.ilike.*$clean*)"
        val response = request(
            "GET",
            "rest/v1/profiles?select=id,display_name,username&or=${URLEncoder.encode(filter, "UTF-8")}&limit=25",
            session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse {
            return@withContext GatewayResult(error = "Не удалось разобрать список пользователей.")
        }
        val profiles = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            CloudProfile(
                id = row.optString("id"),
                displayName = row.optString("display_name").ifBlank { row.optString("username") },
                username = row.optString("username").takeIf { it.isNotBlank() }
            )
        }.filter { it.id != session.userId }
        GatewayResult(value = profiles)
    }

    suspend fun loadNotificationPreferences(session: SupabaseSession): GatewayResult<List<NotificationPreferenceUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_notification_preferences", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось загрузить настройки уведомлений.") }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            NotificationPreferenceUi(row.optString("event_type"), row.optBoolean("enabled", true))
        })
    }

    suspend fun setNotificationPreference(session: SupabaseSession, eventType: String, enabled: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/set_notification_preference", session = session, body = JSONObject()
            .put("p_event_type", eventType).put("p_enabled", enabled))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun loadNotifications(session: SupabaseSession): GatewayResult<List<AppNotificationUi>> = withContext(Dispatchers.IO) {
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

    suspend fun markNotificationRead(session: SupabaseSession, notificationId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/mark_notification_read", session = session, body = JSONObject().put("p_notification_id", notificationId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun markAllNotificationsRead(session: SupabaseSession): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/mark_all_notifications_read", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun deleteNotification(session: SupabaseSession, notificationId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/delete_my_notification", session = session, body = JSONObject().put("p_notification_id", notificationId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun loadFriends(session: SupabaseSession): GatewayResult<List<FriendUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_friends", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось загрузить друзей.") }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            FriendUi(row.optString("user_id"), row.optString("display_name", "Пользователь"), row.optString("username").takeIf { it.isNotBlank() && it != "null" }, row.optString("avatar_url").takeIf { it.isNotBlank() && it != "null" })
        })
    }

    suspend fun loadFriendRequests(session: SupabaseSession): GatewayResult<List<FriendRequestUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_friend_requests", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось загрузить заявки.") }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            FriendRequestUi(row.optString("request_id"), FriendUi(row.optString("user_id"), row.optString("display_name", "Пользователь"), row.optString("username").takeIf { it.isNotBlank() && it != "null" }), row.optString("direction") == "incoming")
        })
    }

    suspend fun sendFriendRequest(session: SupabaseSession, username: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/send_friend_request", session = session, body = JSONObject().put("p_username", username.trim().removePrefix("@")))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }

    suspend fun respondFriendRequest(session: SupabaseSession, requestId: String, accept: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/respond_friend_request", session = session, body = JSONObject().put("p_request_id", requestId).put("p_accept", accept))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun loadSocialFeed(session: SupabaseSession): GatewayResult<List<SocialPostUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_social_feed", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать ленту." ) }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            SocialPostUi(
                id = row.optString("post_id"), authorId = row.optString("author_id"),
                authorName = row.optString("author_name", "Пользователь"),
                username = row.optString("username").takeIf { it.isNotBlank() && it != "null" },
                body = row.optString("body"), createdAt = row.optString("created_at"),
                likes = row.optInt("likes_count"), likedByMe = row.optBoolean("liked_by_me"),
                mediaUrl = row.optString("media_path").takeIf { it.isNotBlank() && it != "null" }?.let { path ->
                    projectUrl.trimEnd('/') + "/storage/v1/object/public/pulse-social-media/" +
                        path.split('/').joinToString("/") { enc(it) }
                },
                mediaType = row.optString("media_type").takeIf { it.isNotBlank() && it != "null" }
            )
        })
    }

    suspend fun createSocialPost(session: SupabaseSession, body: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        val clean = body.trim()
        if (clean.isBlank()) return@withContext GatewayResult(error = "Напишите текст публикации.")
        if (clean.length > 2000) return@withContext GatewayResult(error = "Публикация не должна превышать 2000 символов.")
        val response = request("POST", "rest/v1/rpc/create_social_post", session = session, body = JSONObject().put("p_body", clean))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }

    /** Uploads a social image to the public-read media bucket and creates a post referencing it. */
    suspend fun createSocialPostWithImage(
        session: SupabaseSession,
        body: String,
        fileName: String,
        mimeType: String,
        bytes: ByteArray
    ): GatewayResult<String> = withContext(Dispatchers.IO) {
        val clean = body.trim()
        if (clean.length > 2000) return@withContext GatewayResult(error = "Публикация не должна превышать 2000 символов.")
        if (bytes.isEmpty()) return@withContext GatewayResult(error = "Выбранный файл пустой.")
        if (bytes.size > 15 * 1024 * 1024) return@withContext GatewayResult(error = "Максимальный размер изображения — 15 МБ.")
        if (!mimeType.startsWith("image/")) return@withContext GatewayResult(error = "Поддерживаются только изображения.")
        val extension = when (mimeType.lowercase(Locale.ROOT)) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            else -> fileName.substringAfterLast('.', "img").lowercase(Locale.ROOT).take(8)
        }
        val storagePath = "${session.userId}/${java.util.UUID.randomUUID()}.$extension"
        val encodedPath = storagePath.split('/').joinToString("/") { enc(it) }
        val contentType = mimeType.toMediaType()
        val uploadRequest = Request.Builder()
            .url(projectUrl.trimEnd('/') + "/storage/v1/object/pulse-social-media/$encodedPath")
            .header("apikey", publishableKey)
            .header("Authorization", "Bearer ${session.accessToken}")
            .header("Content-Type", mimeType)
            .header("x-upsert", "false")
            .post(bytes.toRequestBody(contentType))
            .build()
        val upload = try {
            client.newCall(uploadRequest).execute().use { it.code to (it.body?.string().orEmpty()) }
        } catch (e: Exception) { 0 to (e.message ?: "Ошибка загрузки изображения") }
        if (upload.first !in 200..299) return@withContext GatewayResult(error = errorMessage(upload.second))
        val response = request(
            "POST", "rest/v1/rpc/create_social_post_with_media", session = session,
            body = JSONObject().put("p_body", clean).put("p_media_path", storagePath).put("p_media_type", mimeType)
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = "Изображение загружено, но публикация не создана: ${errorMessage(response.second)}")
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }

    suspend fun loadActiveStories(session: SupabaseSession): GatewayResult<List<StoryUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_active_stories", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать истории.") }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            val path = row.optString("media_path").takeIf { it.isNotBlank() && it != "null" } ?: return@mapNotNull null
            StoryUi(
                id = row.optString("story_id"), authorId = row.optString("author_id"),
                authorName = row.optString("author_name", "Пользователь"),
                username = row.optString("username").takeIf { it.isNotBlank() && it != "null" },
                mediaUrl = projectUrl.trimEnd('/') + "/storage/v1/object/public/pulse-stories/" + path.split('/').joinToString("/") { enc(it) },
                createdAt = row.optString("created_at"), expiresAt = row.optString("expires_at"),
                viewedByMe = row.optBoolean("viewed_by_me"), viewsCount = row.optInt("views_count")
            )
        })
    }

    suspend fun createStoryWithImage(session: SupabaseSession, fileName: String, mimeType: String, bytes: ByteArray): GatewayResult<String> = withContext(Dispatchers.IO) {
        if (!mimeType.startsWith("image/")) return@withContext GatewayResult(error = "Для истории выберите изображение.")
        if (mimeType !in setOf("image/jpeg", "image/png", "image/webp", "image/gif")) return@withContext GatewayResult(error = "Поддерживаются JPEG, PNG, WebP и GIF.")
        if (bytes.isEmpty() || bytes.size > 15 * 1024 * 1024) return@withContext GatewayResult(error = "Размер изображения должен быть не более 15 МБ.")
        val extension = when (mimeType) { "image/jpeg" -> "jpg"; "image/png" -> "png"; "image/webp" -> "webp"; else -> "gif" }
        val path = "${session.userId}/${java.util.UUID.randomUUID()}.$extension"
        val uploadRequest = Request.Builder()
            .url(projectUrl.trimEnd('/') + "/storage/v1/object/pulse-stories/" + path.split('/').joinToString("/") { enc(it) })
            .header("apikey", publishableKey).header("Authorization", "Bearer ${session.accessToken}")
            .header("Content-Type", mimeType).header("x-upsert", "false")
            .post(bytes.toRequestBody(mimeType.toMediaType())).build()
        val upload = try { client.newCall(uploadRequest).execute().use { it.code to (it.body?.string().orEmpty()) } }
            catch (e: Exception) { 0 to (e.message ?: "Ошибка загрузки истории") }
        if (upload.first !in 200..299) return@withContext GatewayResult(error = errorMessage(upload.second))
        val response = request("POST", "rest/v1/rpc/create_story", session = session,
            body = JSONObject().put("p_media_path", path).put("p_media_type", mimeType))
        if (response.first !in 200..299) return@withContext GatewayResult(error = "Фото загружено, но история не создана: ${errorMessage(response.second)}")
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }

    suspend fun markStoryViewed(session: SupabaseSession, storyId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/mark_story_viewed", session = session, body = JSONObject().put("p_story_id", storyId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun toggleSocialPostLike(session: SupabaseSession, postId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/toggle_social_post_like", session = session, body = JSONObject().put("p_post_id", postId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().equals("true", ignoreCase = true))
    }

    suspend fun loadSocialComments(session: SupabaseSession, postId: String): GatewayResult<List<SocialCommentUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_social_comments", session = session, body = JSONObject().put("p_post_id", postId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать комментарии.") }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            SocialCommentUi(row.optString("comment_id"), row.optString("author_name", "Пользователь"), row.optString("username").takeIf { it.isNotBlank() && it != "null" }, row.optString("body"), row.optString("created_at"))
        })
    }

    suspend fun createSocialComment(session: SupabaseSession, postId: String, body: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        val clean = body.trim()
        if (clean.isBlank()) return@withContext GatewayResult(error = "Введите комментарий.")
        if (clean.length > 1000) return@withContext GatewayResult(error = "Комментарий не должен превышать 1000 символов.")
        val response = request("POST", "rest/v1/rpc/create_social_comment", session = session, body = JSONObject().put("p_post_id", postId).put("p_body", clean))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }

    suspend fun loadChannels(session: SupabaseSession): GatewayResult<List<ChannelUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_public_channels", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать список каналов.") }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            ChannelUi(row.optString("channel_id"), row.optString("title"), row.optString("description"), row.optString("owner_name", "Автор"), row.optBoolean("is_member"), row.optInt("members_count"), row.optBoolean("can_post"))
        })
    }

    suspend fun loadMyChannels(session: SupabaseSession): GatewayResult<List<ChannelUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_my_channels", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать ваши каналы.") }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            ChannelUi(row.optString("channel_id"), row.optString("title"), row.optString("description"), row.optString("owner_name", "Автор"), row.optBoolean("is_member", true), row.optInt("members_count"), row.optBoolean("can_post"), row.optBoolean("is_private"))
        })
    }

    suspend fun createPrivateChannel(session: SupabaseSession, title: String, description: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        val cleanTitle = title.trim(); val cleanDescription = description.trim()
        if (cleanTitle.length !in 3..60) return@withContext GatewayResult(error = "Название должно содержать от 3 до 60 символов.")
        if (cleanDescription.length > 280) return@withContext GatewayResult(error = "Описание не должно превышать 280 символов.")
        val response = request("POST", "rest/v1/rpc/create_private_channel", session = session, body = JSONObject().put("p_title", cleanTitle).put("p_description", cleanDescription))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }

    suspend fun createChannelInvite(session: SupabaseSession, channelId: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/create_channel_invite", session = session, body = JSONObject().put("p_channel_id", channelId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }

    suspend fun joinChannelByInvite(session: SupabaseSession, code: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        val clean = code.trim().uppercase()
        if (clean.length !in 8..20) return@withContext GatewayResult(error = "Введите корректный код приглашения.")
        val response = request("POST", "rest/v1/rpc/join_channel_by_invite", session = session, body = JSONObject().put("p_code", clean))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }


    suspend fun updateChannelDetails(session: SupabaseSession, channelId: String, title: String, description: String, isPrivate: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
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

    suspend fun transferChannelOwnership(session: SupabaseSession, channelId: String, username: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val cleanUsername = username.trim().removePrefix("@")
        if (cleanUsername.length !in 2..32) return@withContext GatewayResult(error = "Укажите корректный username участника.")
        val response = request("POST", "rest/v1/rpc/transfer_channel_ownership", session = session, body = JSONObject()
            .put("p_channel_id", channelId).put("p_new_owner_username", cleanUsername))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun deleteChannel(session: SupabaseSession, channelId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/delete_channel", session = session, body = JSONObject().put("p_channel_id", channelId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun createChannel(session: SupabaseSession, title: String, description: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        val cleanTitle = title.trim(); val cleanDescription = description.trim()
        if (cleanTitle.length !in 3..60) return@withContext GatewayResult(error = "Название должно содержать от 3 до 60 символов.")
        if (cleanDescription.length > 280) return@withContext GatewayResult(error = "Описание не должно превышать 280 символов.")
        val response = request("POST", "rest/v1/rpc/create_public_channel", session = session, body = JSONObject().put("p_title", cleanTitle).put("p_description", cleanDescription))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }

    suspend fun joinChannel(session: SupabaseSession, channelId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/join_public_channel", session = session, body = JSONObject().put("p_channel_id", channelId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun loadChannelMessages(session: SupabaseSession, channelId: String): GatewayResult<List<ChannelMessageUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_channel_messages", session = session, body = JSONObject().put("p_channel_id", channelId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать сообщения канала.") }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            ChannelMessageUi(row.optString("message_id"), row.optString("author_name", "Автор"), row.optString("body"), row.optString("created_at"), row.optBoolean("is_pinned"))
        })
    }

    suspend fun setChannelMessagePinned(session: SupabaseSession, channelId: String, messageId: String, pinned: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/set_channel_message_pinned", session = session, body = JSONObject().put("p_channel_id", channelId).put("p_message_id", messageId).put("p_pinned", pinned))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun deleteChannelMessage(session: SupabaseSession, channelId: String, messageId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/delete_channel_message", session = session, body = JSONObject().put("p_channel_id", channelId).put("p_message_id", messageId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun revokeChannelInvite(session: SupabaseSession, channelId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/revoke_channel_invite", session = session, body = JSONObject().put("p_channel_id", channelId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun sendChannelMessage(session: SupabaseSession, channelId: String, body: String): GatewayResult<String> = withContext(Dispatchers.IO) {
        val clean = body.trim()
        if (clean.isBlank()) return@withContext GatewayResult(error = "Введите текст публикации.")
        if (clean.length > 2000) return@withContext GatewayResult(error = "Сообщение не должно превышать 2000 символов.")
        val response = request("POST", "rest/v1/rpc/send_channel_message", session = session, body = JSONObject().put("p_channel_id", channelId).put("p_body", clean))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = response.second.trim().trim('"').takeIf { it.isNotBlank() })
    }


    suspend fun loadChannelMembers(session: SupabaseSession, channelId: String): GatewayResult<List<ChannelMemberUi>> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/list_channel_members", session = session, body = JSONObject().put("p_channel_id", channelId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать список участников.") }
        GatewayResult(value = (0 until array.length()).mapNotNull { i ->
            val row = array.optJSONObject(i) ?: return@mapNotNull null
            ChannelMemberUi(row.optString("member_id"), row.optString("display_name", "Пользователь"), row.optString("username").takeIf { it.isNotBlank() && it != "null" }, row.optString("role", "member"))
        })
    }

    suspend fun setChannelMemberAdmin(session: SupabaseSession, channelId: String, userId: String, makeAdmin: Boolean): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/set_channel_member_role", session = session, body = JSONObject()
            .put("p_channel_id", channelId).put("p_user_id", userId).put("p_role", if (makeAdmin) "admin" else "member"))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun removeChannelMember(session: SupabaseSession, channelId: String, userId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/remove_channel_member", session = session, body = JSONObject()
            .put("p_channel_id", channelId).put("p_user_id", userId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun leaveChannel(session: SupabaseSession, channelId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
        val response = request("POST", "rest/v1/rpc/leave_channel", session = session, body = JSONObject().put("p_channel_id", channelId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        GatewayResult(value = true)
    }

    suspend fun createChat(session: SupabaseSession, type: String, title: String?, memberIds: List<String>): GatewayResult<String> = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("p_type", type)
            .put("p_title", title ?: JSONObject.NULL)
            .put("p_member_ids", JSONArray(memberIds))
        val response = request("POST", "rest/v1/rpc/create_chat", session = session, body = body)
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val id = response.second.trim().trim('"')
        GatewayResult(value = id.takeIf { it.isNotBlank() })
    }

    suspend fun loadPrivacySettings(session: SupabaseSession): GatewayResult<PresencePrivacy> = withContext(Dispatchers.IO) {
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

    suspend fun markOffline(session: SupabaseSession): GatewayResult<Unit> = withContext(Dispatchers.IO) {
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

    suspend fun updatePresence(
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

    data class GroupRoomToken(val token: String, val serverUrl: String, val roomName: String, val expiresIn: Long)

    suspend fun createGroupCallRoom(session: SupabaseSession, chatId: String): GatewayResult<GroupRoomCreated> = withContext(Dispatchers.IO) {
        val response = request("POST", "functions/v1/start-group-call", session = session, body = JSONObject().put("chat_id", chatId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val room = runCatching { JSONObject(response.second).getJSONObject("room") }.getOrNull()
            ?: return@withContext GatewayResult(error = "Сервер не вернул комнату конференции.")
        GatewayResult(value = GroupRoomCreated(room.optString("id"), room.optString("livekit_room")))
    }

    suspend fun fetchGroupCallToken(session: SupabaseSession, roomId: String): GatewayResult<GroupRoomToken> = withContext(Dispatchers.IO) {
        val response = request("POST", "functions/v1/livekit-token", session = session, body = JSONObject().put("room_id", roomId))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val json = runCatching { JSONObject(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Сервер вернул некорректный токен конференции.")
        val token = json.optString("token")
        val url = json.optString("server_url")
        val name = json.optString("room_name")
        if (token.isBlank() || url.isBlank() || name.isBlank()) return@withContext GatewayResult(error = "Не получены параметры LiveKit.")
        GatewayResult(value = GroupRoomToken(token, url, name, json.optLong("expires_in", 600)))
    }

    suspend fun fetchTurnCredentials(session: SupabaseSession): GatewayResult<TurnCredentials> = withContext(Dispatchers.IO) {
        val response = request("POST", "functions/v1/turn-credentials", session = session, body = JSONObject())
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val json = runCatching { JSONObject(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "TURN-сервис вернул некорректный ответ.")
        val urlsJson = json.optJSONArray("urls") ?: JSONArray()
        val urls = buildList { for (i in 0 until urlsJson.length()) urlsJson.optString(i).takeIf { it.isNotBlank() }?.let(::add) }
        val username = json.optString("username")
        val credential = json.optString("credential")
        if (urls.isEmpty() || username.isBlank() || credential.isBlank()) {
            return@withContext GatewayResult(error = "TURN-сервис не выдал временные учётные данные.")
        }
        GatewayResult(value = TurnCredentials(urls, username, credential))
    }

    // WebRTC call signaling. SDP/ICE are exchanged through authenticated REST rows;
    // the app polls only while a call is ringing/active, so no permanent background polling is used.
    data class CallSessionData(
        val id: String,
        val callerId: String,
        val calleeId: String,
        val callType: String,
        val status: String,
        val offerSdp: String? = null,
        val answerSdp: String? = null
    )

    data class CallIceData(
        val id: Long,
        val senderId: String,
        val candidate: String,
        val sdpMid: String?,
        val sdpMLineIndex: Int
    )

    suspend fun loadCallHistory(session: SupabaseSession): GatewayResult<List<CallHistoryItem>> = withContext(Dispatchers.IO) {
        val userId = enc(session.userId)
        val response = request(
            "GET", "rest/v1/call_sessions?select=id,caller_id,callee_id,call_type,status,created_at" +
                "&or=(caller_id.eq.$userId,callee_id.eq.$userId)&order=created_at.desc&limit=50",
            session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Не удалось прочитать историю вызовов.")
        val otherIds = buildSet {
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                add(if (row.optString("caller_id") == session.userId) row.optString("callee_id") else row.optString("caller_id"))
            }
        }.filter { it.isNotBlank() }
        val profilesById = mutableMapOf<String, String>()
        if (otherIds.isNotEmpty()) {
            val filter = otherIds.joinToString(",") { enc(it) }
            val profilesResponse = request("GET", "rest/v1/profiles?select=id,display_name&id=in.($filter)", session = session)
            if (profilesResponse.first in 200..299) {
                runCatching { JSONArray(profilesResponse.second) }.getOrNull()?.let { profiles ->
                    for (i in 0 until profiles.length()) {
                        val profile = profiles.optJSONObject(i) ?: continue
                        profilesById[profile.optString("id")] = profile.optString("display_name").ifBlank { "Пользователь" }
                    }
                }
            }
        }
        val result = buildList {
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val outgoing = row.optString("caller_id") == session.userId
                val peerId = if (outgoing) row.optString("callee_id") else row.optString("caller_id")
                add(CallHistoryItem(
                    id = row.optString("id"), peerUserId = peerId,
                    peerName = profilesById[peerId] ?: "Пользователь",
                    isOutgoing = outgoing,
                    isVideo = row.optString("call_type") == "video",
                    status = row.optString("status"),
                    time = formatCloudTime(row.optString("created_at"))
                ))
            }
        }
        GatewayResult(value = result)
    }

    suspend fun createCallSession(
        session: SupabaseSession,
        calleeId: String,
        callType: String
    ): GatewayResult<CallSessionData> = withContext(Dispatchers.IO) {
        if (calleeId.isBlank() || calleeId == session.userId) {
            return@withContext GatewayResult(error = "Нельзя вызвать этого пользователя.")
        }
        if (callType !in setOf("audio", "video")) {
            return@withContext GatewayResult(error = "Неизвестный тип вызова.")
        }
        val body = JSONObject()
            .put("caller_id", session.userId)
            .put("callee_id", calleeId)
            .put("call_type", callType)
            .put("status", "ringing")
        val response = request(
            "POST", "rest/v1/call_sessions", session = session, body = body,
            prefer = "return=representation"
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Сервер не вернул созданный вызов.")
        GatewayResult(value = row.toCallSessionData())
    }

    suspend fun findIncomingCall(session: SupabaseSession, requestedCallId: String? = null): GatewayResult<CallSessionData?> = withContext(Dispatchers.IO) {
        val callFilter = requestedCallId?.takeIf { it.isNotBlank() }?.let { "&id=eq.${enc(it)}" }.orEmpty()
        val response = request(
            "GET", "rest/v1/call_sessions?select=id,caller_id,callee_id,call_type,status,offer_sdp,answer_sdp" +
                "&callee_id=eq.${enc(session.userId)}&status=eq.ringing$callFilter&order=created_at.asc&limit=1",
            session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
        GatewayResult(value = row?.toCallSessionData())
    }

    suspend fun getCallSession(session: SupabaseSession, callId: String): GatewayResult<CallSessionData> = withContext(Dispatchers.IO) {
        val response = request(
            "GET", "rest/v1/call_sessions?select=id,caller_id,callee_id,call_type,status,offer_sdp,answer_sdp" +
                "&id=eq.${enc(callId)}&limit=1", session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Вызов не найден или уже недоступен.")
        GatewayResult(value = row.toCallSessionData())
    }

    suspend fun updateCallSession(
        session: SupabaseSession,
        callId: String,
        status: String? = null,
        offerSdp: String? = null,
        answerSdp: String? = null
    ): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val body = JSONObject()
        if (status != null) body.put("status", status)
        if (offerSdp != null) body.put("offer_sdp", offerSdp)
        if (answerSdp != null) body.put("answer_sdp", answerSdp)
        if (body.length() == 0) return@withContext GatewayResult(error = "Нет изменений вызова.")
        val response = request(
            "PATCH", "rest/v1/call_sessions?id=eq.${enc(callId)}", session = session, body = body,
            prefer = "return=minimal"
        )
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    suspend fun sendCallIceCandidate(
        session: SupabaseSession,
        callId: String,
        targetId: String,
        candidate: String,
        sdpMid: String?,
        sdpMLineIndex: Int
    ): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("call_id", callId)
            .put("sender_id", session.userId)
            .put("target_id", targetId)
            .put("candidate", candidate)
            .put("sdp_mid", sdpMid ?: JSONObject.NULL)
            .put("sdp_mline_index", sdpMLineIndex)
        val response = request("POST", "rest/v1/call_ice_candidates", session = session, body = body, prefer = "return=minimal")
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }

    suspend fun loadCallIceCandidates(
        session: SupabaseSession,
        callId: String,
        afterId: Long
    ): GatewayResult<List<CallIceData>> = withContext(Dispatchers.IO) {
        val response = request(
            "GET", "rest/v1/call_ice_candidates?select=id,sender_id,candidate,sdp_mid,sdp_mline_index" +
                "&call_id=eq.${enc(callId)}&target_id=eq.${enc(session.userId)}&id=gt.$afterId&order=id.asc&limit=100",
            session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Не удалось прочитать ICE-кандидаты.")
        val result = buildList {
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                add(CallIceData(
                    id = row.optLong("id"), senderId = row.optString("sender_id"),
                    candidate = row.optString("candidate"), sdpMid = row.optString("sdp_mid").takeIf { it != "null" && it.isNotBlank() },
                    sdpMLineIndex = row.optInt("sdp_mline_index")
                ))
            }
        }
        GatewayResult(value = result)
    }

    private fun JSONObject.toCallSessionData() = CallSessionData(
        id = optString("id"), callerId = optString("caller_id"), calleeId = optString("callee_id"),
        callType = optString("call_type", "audio"), status = optString("status", "ringing"),
        offerSdp = optString("offer_sdp").takeIf { it.isNotBlank() && it != "null" },
        answerSdp = optString("answer_sdp").takeIf { it.isNotBlank() && it != "null" }
    )

    fun observeChatMessages(
        session: SupabaseSession,
        chatId: String,
        onIncoming: (MessageUi) -> Unit,
        onStatus: (String) -> Unit = {},
        onReceiptsChanged: () -> Unit = {},
        onTyping: (Boolean) -> Unit = {}
    ): WebSocket? {
        if (!isConfigured) return null
        val base = runCatching { projectUrl.trimEnd('/').toHttpUrl() }.getOrNull() ?: return null
        val httpsSocketUrl = base.newBuilder()
            .addPathSegments("realtime/v1/websocket")
            .addQueryParameter("apikey", publishableKey)
            .addQueryParameter("vsn", "2.0.0")
            .build()
            .toString()
        val wsUrl = httpsSocketUrl.replaceFirst("https://", "wss://")
        val topic = "realtime:chat:$chatId"
        val heartbeatExecutor = Executors.newSingleThreadScheduledExecutor()
        val heartbeatRef = AtomicLong(2)
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                val messageFilter = JSONObject()
                    .put("event", "INSERT")
                    .put("schema", "public")
                    .put("table", "messages")
                    .put("filter", "chat_id=eq.$chatId")
                val receiptFilter = JSONObject()
                    .put("event", "*")
                    .put("schema", "public")
                    .put("table", "message_receipts")
                    .put("filter", "chat_id=eq.$chatId")
                val reactionFilter = JSONObject()
                    .put("event", "*")
                    .put("schema", "public")
                    .put("table", "message_reactions")
                val pinnedFilter = JSONObject()
                    .put("event", "*")
                    .put("schema", "public")
                    .put("table", "pinned_messages")
                val config = JSONObject()
                    .put("broadcast", JSONObject().put("ack", false).put("self", false))
                    .put("presence", JSONObject().put("enabled", false).put("key", ""))
                    .put("postgres_changes", JSONArray().put(messageFilter).put(receiptFilter).put(reactionFilter).put(pinnedFilter))
                    .put("private", false)
                val payload = JSONObject().put("config", config).put("access_token", session.accessToken)
                val join = JSONArray().put("1").put("1").put(topic).put("phx_join").put(payload)
                webSocket.send(join.toString())
                heartbeatExecutor.scheduleAtFixedRate({
                    val ref = heartbeatRef.getAndIncrement().toString()
                    val heartbeat = JSONArray().put(JSONObject.NULL).put(ref).put("phoenix").put("heartbeat").put(JSONObject())
                    webSocket.send(heartbeat.toString())
                }, 25, 25, TimeUnit.SECONDS)
                onStatus("Подключено к обновлениям")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                heartbeatExecutor.shutdownNow()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val frame = JSONArray(text)
                    val event = frame.optString(3)
                    val payload = frame.optJSONObject(4) ?: return
                    if (event == "broadcast") {
                        val eventName = payload.optString("event")
                        if (eventName == "typing") {
                            val typingPayload = payload.optJSONObject("payload") ?: return
                            if (typingPayload.optString("user_id") != session.userId) {
                                onTyping(typingPayload.optBoolean("typing"))
                            }
                        }
                        return
                    }
                    if (event != "postgres_changes") return
                    val data = payload.optJSONObject("data") ?: payload
                    val table = data.optString("table", payload.optString("table"))
                    if (table == "message_receipts" || table == "message_reactions" || table == "pinned_messages") {
                        onReceiptsChanged()
                        return
                    }
                    val record = data.optJSONObject("record") ?: payload.optJSONObject("record") ?: return
                    val message = record.toCloudMessage(session.userId, messageSequence.getAndIncrement())
                    if (!message.isMine) onIncoming(message)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: okhttp3.Response?) {
                heartbeatExecutor.shutdownNow()
                onStatus("Realtime недоступен: ${t.message ?: "ошибка соединения"}")
            }
        }
        val request = Request.Builder().url(wsUrl).build()
        return client.newWebSocket(request, listener)
    }

    fun sendTyping(socket: WebSocket?, chatId: String, userId: String, typing: Boolean) {
        if (socket == null) return
        val joinedTopic = "realtime:chat:$chatId"
        val ref = typingSequence.getAndIncrement().toString()
        val payload = JSONObject()
            .put("type", "broadcast")
            .put("event", "typing")
            .put("payload", JSONObject().put("user_id", userId).put("typing", typing))
        val frame = JSONArray().put("1").put(ref).put(joinedTopic).put("broadcast").put(payload)
        socket.send(frame.toString())
    }

    private fun request(
        method: String,
        path: String,
        session: SupabaseSession? = null,
        body: JSONObject? = null,
        prefer: String? = null
    ): Pair<Int, String> {
        if (!isConfigured) return 0 to "Supabase не настроен. Заполните SUPABASE_URL и SUPABASE_PUBLISHABLE_KEY в secrets.properties."
        val url = projectUrl.trimEnd('/') + "/" + path.trimStart('/')
        val builder = Request.Builder()
            .url(url)
            .header("apikey", publishableKey)
            .header("Accept", "application/json")
        if (session != null) builder.header("Authorization", "Bearer ${session.accessToken}")
        if (prefer != null) builder.header("Prefer", prefer)
        val requestBody = body?.toString()?.toRequestBody(jsonMediaType)
        when (method.uppercase(Locale.ROOT)) {
            "POST" -> builder.post(requestBody ?: "{}".toRequestBody(jsonMediaType))
            "PATCH" -> builder.patch(requestBody ?: "{}".toRequestBody(jsonMediaType))
            "DELETE" -> builder.delete(requestBody)
            else -> builder.get()
        }
        return try {
            client.newCall(builder.build()).execute().use { response ->
                response.code to (response.body?.string().orEmpty())
            }
        } catch (error: Exception) {
            0 to (error.message ?: "Ошибка сети")
        }
    }

    private fun parseSession(raw: String): SupabaseSession? = runCatching {
        val json = JSONObject(raw)
        val user = json.getJSONObject("user")
        val access = json.getString("access_token")
        val refresh = json.getString("refresh_token")
        val expiresAt = json.optLong("expires_at", System.currentTimeMillis() / 1000L + json.optLong("expires_in", 3600L))
        SupabaseSession(access, refresh, user.getString("id"), user.optString("email"), expiresAt)
    }.getOrNull()

    private fun errorMessage(raw: String): String = runCatching {
        val json = JSONObject(raw)
        json.optString("msg").ifBlank {
            json.optString("message").ifBlank {
                json.optString("error_description").ifBlank { raw.take(240) }
            }
        }
    }.getOrDefault(raw.take(240).ifBlank { "Неизвестная ошибка сервера" })

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

}

private fun JSONObject.toCloudUserProfile() = CloudUserProfile(
    id = optString("id"),
    displayName = optString("display_name").ifBlank { "Пользователь" },
    username = optString("username").takeIf { it.isNotBlank() && it != "null" },
    bio = optString("bio").takeIf { it.isNotBlank() && it != "null" },
    avatarUrl = optString("avatar_url").takeIf { it.isNotBlank() && it != "null" }
)

private fun parseCloudEpoch(value: String): Long {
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

private fun formatRelativePresence(epoch: Long): String {
    val minutes = ((System.currentTimeMillis() - epoch).coerceAtLeast(0L) / 60_000L)
    return when {
        minutes < 1 -> "только что"
        minutes < 60 -> "$minutes мин. назад"
        minutes < 1440 -> "${minutes / 60} ч. назад"
        else -> "${minutes / 1440} дн. назад"
    }
}

private fun formatCloudTime(value: String): String = runCatching {
    val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
    val date = parser.parse(value.substringBefore('.').removeSuffix("Z")) ?: Date()
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(date)
}.getOrDefault("сейчас")

private fun JSONObject.toCloudMessage(currentUserId: String, fallbackId: Long): MessageUi {
    val senderId = optString("sender_id")
    val body = optString("body").takeUnless { it == "null" }
    val created = optString("created_at")
    val nestedAttachments = optJSONArray("message_attachments")
    val attachmentRow = nestedAttachments?.optJSONObject(0)
    val attachment = attachmentRow?.let { row ->
        AttachmentUi(
            id = row.optString("id"),
            storagePath = row.optString("storage_path"),
            fileName = row.optString("file_name").ifBlank { "Вложение" },
            mimeType = row.optString("mime_type").ifBlank { "application/octet-stream" },
            sizeBytes = row.optLong("size_bytes")
        )
    }
    val type = optString("message_type").ifBlank { "text" }
    val isDeleted = !isNull("deleted_at") && optString("deleted_at").isNotBlank()
    val displayText = if (isDeleted) "Сообщение удалено" else body?.takeIf { it.isNotBlank() } ?: when (type) {
        "image" -> "Фотография"
        "video" -> "Видео"
        "voice" -> "Голосовое сообщение"
        "audio" -> "Аудио"
        "file" -> "Файл"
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
    }
    val pinned = optJSONArray("pinned_messages")?.length()?.let { it > 0 } ?: false
    return MessageUi(
        id = runCatching { java.util.UUID.fromString(optString("id")).mostSignificantBits }
            .getOrElse { fallbackId },
        text = displayText,
        time = formatCloudTime(created),
        isMine = senderId == currentUserId,
        read = deliveryStatus == DeliveryStatus.READ,
        deliveryStatus = deliveryStatus,
        messageType = type,
        attachment = if (isDeleted) null else attachment,
        serverId = optString("id").takeIf { it.isNotBlank() },
        replyToServerId = optString("reply_to").takeIf { it.isNotBlank() && it != "null" },
        edited = !isNull("edited_at") && optString("edited_at").isNotBlank(),
        deleted = isDeleted,
        pinned = pinned,
        reactions = reactions,
        createdAt = created
    )
}
