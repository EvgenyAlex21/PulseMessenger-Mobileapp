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


suspend fun SupabaseGateway.listRecentGlobalSearches(session: SupabaseSession): GatewayResult<List<String>> = withContext(Dispatchers.IO) {
    val response = request(
        "GET", "rest/v1/user_recent_searches?select=query&order=updated_at.desc&limit=12", session = session
    )
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val array = runCatching { JSONArray(response.second) }.getOrElse {
        return@withContext GatewayResult(error = "Не удалось разобрать историю поиска.")
    }
    GatewayResult(value = (0 until array.length()).mapNotNull { index ->
        array.optJSONObject(index)?.optString("query")?.trim()?.takeIf { it.length >= 2 }
    }.distinctBy { it.lowercase(Locale.ROOT) }.take(12))
}


suspend fun SupabaseGateway.upsertRecentGlobalSearch(session: SupabaseSession, query: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val clean = query.trim()
    if (clean.length < 2) return@withContext GatewayResult(value = true)
    val body = JSONObject().put("search_key", recentGlobalSearchKey(clean)).put("query", clean)
    val response = request(
        "POST", "rest/v1/user_recent_searches?on_conflict=user_id,search_key", session = session,
        body = body, prefer = "resolution=merge-duplicates,return=minimal"
    )
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}

/** Clears only the authenticated user's cloud search history; RLS remains authoritative. */

suspend fun SupabaseGateway.clearRecentGlobalSearches(session: SupabaseSession): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request(
        "DELETE", "rest/v1/user_recent_searches?user_id=eq.${enc(session.userId)}", session = session
    )
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}

/** Loads the signed-in user's saved global-search presets from Supabase. */

suspend fun SupabaseGateway.listSavedGlobalSearches(session: SupabaseSession): GatewayResult<List<SavedGlobalSearchCloudUi>> = withContext(Dispatchers.IO) {
    val response = request(
        "GET",
        "rest/v1/user_saved_searches?select=query,filters&order=updated_at.desc&limit=100",
        session = session
    )
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val array = runCatching { JSONArray(response.second) }.getOrElse {
        return@withContext GatewayResult(error = "Не удалось разобрать сохранённые поиски.")
    }
    GatewayResult(value = (0 until array.length()).mapNotNull { index ->
        val row = array.optJSONObject(index) ?: return@mapNotNull null
        val filters = row.optJSONObject("filters") ?: JSONObject()
        val savedQuery = row.optString("query").trim()
        if (savedQuery.length < 2) return@mapNotNull null
        SavedGlobalSearchCloudUi(
            query = savedQuery,
            fromDate = filters.optString("fromDate").takeIf { it.isNotBlank() && it != "null" },
            toDate = filters.optString("toDate").takeIf { it.isNotBlank() && it != "null" },
            author = filters.optString("author"),
            messageType = filters.optString("messageType"),
            minSizeMb = filters.optString("minSizeMb"),
            maxSizeMb = filters.optString("maxSizeMb"),
            sortMode = if (filters.optString("sortMode") == "newest") "newest" else "relevance"
        )
    })
}


fun SupabaseGateway.savedGlobalSearchKey(saved: SavedGlobalSearchCloudUi): String {
    val canonical = listOf(saved.query.trim(), saved.fromDate.orEmpty(), saved.toDate.orEmpty(), saved.author,
        saved.messageType, saved.minSizeMb, saved.maxSizeMb, saved.sortMode).joinToString("\u001f")
    return MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}

/** Upserts a preset. The deterministic key makes repeated saves idempotent. */

suspend fun SupabaseGateway.upsertSavedGlobalSearch(session: SupabaseSession, saved: SavedGlobalSearchCloudUi): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val key = savedGlobalSearchKey(saved)
    val filters = JSONObject()
        .put("fromDate", saved.fromDate ?: JSONObject.NULL)
        .put("toDate", saved.toDate ?: JSONObject.NULL)
        .put("author", saved.author)
        .put("messageType", saved.messageType)
        .put("minSizeMb", saved.minSizeMb)
        .put("maxSizeMb", saved.maxSizeMb)
        .put("sortMode", if (saved.sortMode == "newest") "newest" else "relevance")
    val body = JSONObject().put("search_key", key).put("query", saved.query.trim()).put("filters", filters)
    val response = request(
        "POST", "rest/v1/user_saved_searches?on_conflict=user_id,search_key", session = session,
        body = body, prefer = "resolution=merge-duplicates,return=minimal"
    )
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.deleteSavedGlobalSearch(session: SupabaseSession, saved: SavedGlobalSearchCloudUi): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val key = savedGlobalSearchKey(saved)
    val response = request(
        "DELETE", "rest/v1/user_saved_searches?search_key=eq.$key", session = session
    )
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}


suspend fun SupabaseGateway.searchEverythingAdvanced(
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
    val parsed = parseSearchOperators(query)
    val clean = parsed.terms.trim()
    if (clean.length < 2) return@withContext GatewayResult(value = emptyList())

    val effectiveFrom = fromDate ?: parsed.afterDate
    val effectiveTo = toDate ?: parsed.beforeDate
    val effectiveAuthor = authorQuery ?: parsed.author
    val effectiveType = messageType ?: parsed.messageType
    val fromTimestamp = effectiveFrom?.let { localDateBoundary(it, endOfDay = false) }
    val toTimestamp = effectiveTo?.let { localDateBoundary(it, endOfDay = true) }
    if ((effectiveFrom != null && fromTimestamp == null) || (effectiveTo != null && toTimestamp == null)) {
        return@withContext GatewayResult(error = "Некорректная дата в операторе поиска. Используйте YYYY-MM-DD.")
    }

    val body = JSONObject()
        .put("p_query", clean)
        .put("p_from", fromTimestamp ?: JSONObject.NULL)
        .put("p_to", toTimestamp ?: JSONObject.NULL)
        .put("p_author_query", effectiveAuthor?.trim()?.removePrefix("@")?.takeIf { it.isNotEmpty() } ?: JSONObject.NULL)
        .put("p_message_type", effectiveType?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
        .put("p_chat_query", parsed.chat?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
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

/** Supports from:, after:, before:, type: and in: without changing ordinary query text. */

suspend fun SupabaseGateway.applyOfflineChatOperation(
    session: SupabaseSession, operationId: String, chatId: String, kind: String,
    payload: JSONObject, baseRevision: Long?
): GatewayResult<OfflineChatOperationResult> = withContext(Dispatchers.IO) {
    val allowed = setOf("group_member_role", "group_member_remove", "group_rename", "group_permissions", "group_invite_revoke", "retention_policy", "chat_settings", "edit", "delete", "reaction", "pin")
    if (kind !in allowed || !operationId.matches(Regex("[0-9a-fA-F-]{36}")) ||
        !chatId.matches(Regex("[0-9a-fA-F-]{36}")) || payload.toString().length > 16384) {
        return@withContext GatewayResult(error = "Некорректная офлайн-операция.")
    }
    if (kind in setOf("edit", "delete", "reaction", "pin")) {
        val e2eState = isE2EChatActive(session, chatId)
        if (e2eState.error != null) return@withContext GatewayResult(error = e2eState.error, statusCode = e2eState.statusCode)
        if (e2eState.value == true) return@withContext GatewayResult(
            error = "Изменение заблокировано: этот клиент пока не поддерживает MLS-операции для E2E-чата.", statusCode = 409
        )
    }
    val response = if (kind == "chat_settings") {
        request("POST", "rest/v1/rpc/apply_chat_settings_v2", session = session,
            body = JSONObject().put("p_operation_id", operationId).put("p_chat_id", chatId)
                .put("p_payload", payload).put("p_base_revision", baseRevision ?: JSONObject.NULL))
    } else request("POST", "rest/v1/rpc/apply_offline_chat_operation", session = session,
        body = JSONObject().put("p_operation_id", operationId).put("p_chat_id", chatId)
            .put("p_kind", kind).put("p_payload", payload).put("p_base_revision", baseRevision ?: JSONObject.NULL))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val result = runCatching { JSONObject(response.second) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Сервер вернул некорректный результат синхронизации.")
    val status = result.optString("status")
    if (status !in setOf("applied", "conflict")) return@withContext GatewayResult(error = "Неизвестный результат офлайн-операции.")
    GatewayResult(value = OfflineChatOperationResult(status, result.optLong("revision", result.optLong("current_revision", 0L))))
}


suspend fun SupabaseGateway.loadEncryptedChatDraft(session: SupabaseSession, chatId: String): GatewayResult<EncryptedDraftSnapshot?> = withContext(Dispatchers.IO) {
    val response = request(
        "GET", "rest/v1/chat_drafts?select=chat_id,device_id,revision,encrypted_payload,payload_hash,updated_at&user_id=eq.${enc(session.userId)}&chat_id=eq.${enc(chatId)}&limit=1",
        session = session
    )
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
        ?: return@withContext GatewayResult(value = null)
    val updatedAt = runCatching { java.time.Instant.parse(row.optString("updated_at")).toEpochMilli() }.getOrDefault(0L)
    GatewayResult(value = EncryptedDraftSnapshot(
        chatId = row.optString("chat_id"), deviceId = row.optString("device_id"),
        revision = row.optLong("revision"), encryptedPayload = row.optString("encrypted_payload"),
        payloadHash = row.optString("payload_hash"), updatedAtEpochMs = updatedAt
    ))
}

/** Revision compare-and-set; callers must encrypt and hash draft payload before calling. */

suspend fun SupabaseGateway.saveEncryptedChatDraft(
    session: SupabaseSession, chatId: String, deviceId: String, revision: Long,
    encryptedPayload: String, payloadHash: String
): GatewayResult<String> = withContext(Dispatchers.IO) {
    if (revision <= 0 || deviceId.length !in 8..128 || encryptedPayload.isBlank() || encryptedPayload.length > 65536 || payloadHash.length !in 32..128) {
        return@withContext GatewayResult(error = "Некорректный зашифрованный черновик.")
    }
    val response = request(
        "POST", "rest/v1/rpc/upsert_chat_draft", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_device_id", deviceId)
            .put("p_revision", revision).put("p_encrypted_payload", encryptedPayload).put("p_payload_hash", payloadHash)
    )
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
    else GatewayResult(value = response.second.trim().trim('"').ifBlank { "applied" })
}

/** Portable passphrase-encrypted draft save; Android Keystore keys never leave this device. */

suspend fun SupabaseGateway.saveEncryptedChatDraftCas(
    session: SupabaseSession, chatId: String, deviceId: String, baseRevision: Long,
    newRevision: Long, encryptedPayload: String, payloadHash: String
): GatewayResult<JSONObject> = withContext(Dispatchers.IO) {
    if (baseRevision < 0 || newRevision <= baseRevision || deviceId.length !in 8..128 ||
        encryptedPayload.length !in 1..65536 || !payloadHash.matches(Regex("[a-fA-F0-9]{64}"))) {
        return@withContext GatewayResult(error = "Некорректный зашифрованный черновик.")
    }
    val response = request("POST", "rest/v1/rpc/upsert_chat_draft_cas", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_device_id", deviceId)
            .put("p_base_revision", baseRevision).put("p_new_revision", newRevision)
            .put("p_encrypted_payload", encryptedPayload).put("p_payload_hash", payloadHash))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    GatewayResult(value = runCatching { JSONObject(response.second) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Некорректный ответ сохранения черновика."))
}


suspend fun SupabaseGateway.deleteEncryptedChatDraft(session: SupabaseSession, chatId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/delete_own_chat_draft", session = session,
        body = JSONObject().put("p_chat_id", chatId))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
}

/** Server-side schedule for ordinary cloud chats. The UI must disclose that this text
 * is stored server-side and must never offer this path for an active MLS conversation. */

suspend fun SupabaseGateway.scheduleCloudMessage(
    session: SupabaseSession, chatId: String, body: String, scheduledAtEpochMs: Long,
    clientMessageId: String = java.util.UUID.randomUUID().toString()
): GatewayResult<String> = withContext(Dispatchers.IO) {
    val clean = body.trim()
    if (clean.isBlank() || clean.length > 20_000 ||
        !ScheduledMessagePolicy.validate(scheduledAtEpochMs, System.currentTimeMillis()) ||
        !clientMessageId.matches(Regex("[0-9a-fA-F-]{36}"))) {
        return@withContext GatewayResult(error = "Проверьте текст и время отправки (от 1 минуты до 365 дней).")
    }
    val e2e = isE2EChatActive(session, chatId)
    if (e2e.error != null) return@withContext GatewayResult(error = e2e.error, statusCode = e2e.statusCode)
    if (e2e.value == true) return@withContext GatewayResult(error = "Облачное расписание недоступно для E2E-чатов. Для защиты переписки текст не будет отправлен на сервер открытым.")
    val scheduledAt = java.time.Instant.ofEpochMilli(scheduledAtEpochMs).toString()
    val response = request("POST", "rest/v1/rpc/pulse_schedule_plaintext_message", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_body", clean)
            .put("p_scheduled_for", scheduledAt).put("p_client_message_id", clientMessageId))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    else GatewayResult(value = response.second.trim().trim('"').takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) }
        ?: return@withContext GatewayResult(error = "Сервер не вернул идентификатор запланированного сообщения."))
}


suspend fun SupabaseGateway.listCloudScheduledMessages(session: SupabaseSession, chatId: String): GatewayResult<List<CloudScheduledMessageUi>> = withContext(Dispatchers.IO) {
    val response = request("GET", "rest/v1/scheduled_messages?select=id,message_body,scheduled_for,status,last_error,client_message_id&user_id=eq.${enc(session.userId)}&chat_id=eq.${enc(chatId)}&crypto_protocol=eq.SERVER_STORED&status=in.(pending,processing,failed)&order=scheduled_for.asc&limit=100", session = session)
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось прочитать облачную очередь.") }
    GatewayResult(value = (0 until rows.length()).mapNotNull { i ->
        val row = rows.optJSONObject(i) ?: return@mapNotNull null
        val id = row.optString("id"); val clientId = row.optString("client_message_id")
        val scheduled = runCatching { java.time.Instant.parse(row.optString("scheduled_for")).toEpochMilli() }.getOrDefault(0L)
        if (!id.matches(Regex("[0-9a-fA-F-]{36}")) || scheduled <= 0L) null else CloudScheduledMessageUi(
            id, row.optString("message_body").takeUnless { it.isBlank() || it == "null" } ?: "", scheduled, row.optString("status"),
            row.optString("last_error").takeIf { it.isNotBlank() && it != "null" }, clientId)
    })
}


suspend fun SupabaseGateway.rescheduleCloudMessage(
    session: SupabaseSession, scheduledId: String, body: String, scheduledAtEpochMs: Long
): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val clean = body.trim()
    if (!scheduledId.matches(Regex("[0-9a-fA-F-]{36}")) || clean.isBlank() || clean.length > 20_000 ||
        !ScheduledMessagePolicy.validate(scheduledAtEpochMs, System.currentTimeMillis())) {
        return@withContext GatewayResult(error = "Проверьте текст и время отправки.")
    }
    val response = request("POST", "rest/v1/rpc/pulse_reschedule_cloud_scheduled_message", session = session,
        body = JSONObject().put("p_schedule_id", scheduledId).put("p_body", clean)
            .put("p_scheduled_for", java.time.Instant.ofEpochMilli(scheduledAtEpochMs).toString()))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    else if (response.second.trim().trim('"') == "true") GatewayResult(value = Unit)
    else GatewayResult(error = "Сообщение уже отправлено или не может быть изменено.")
}


suspend fun SupabaseGateway.cancelCloudScheduledMessage(session: SupabaseSession, scheduledId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!scheduledId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный идентификатор сообщения.")
    val response = request("POST", "rest/v1/rpc/pulse_cancel_cloud_scheduled_message", session = session,
        body = JSONObject().put("p_schedule_id", scheduledId))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    else if (response.second.trim().trim('"') == "true") GatewayResult(value = Unit)
    else GatewayResult(error = "Сообщение уже отправлено или не может быть отменено.")
}

/** Records a bounded watch interval; recommendation signals are aggregated per user/day. */

suspend fun SupabaseGateway.loadSocialClipCreatorInsights(session: SupabaseSession, days: Int = 30): GatewayResult<List<SocialClipCreatorInsightUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_social_clip_creator_insights", session = session,
        body = JSONObject().put("p_days", days.coerceIn(1, 90)))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Не удалось разобрать аналитику клипов.") }
    GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row ->
        SocialClipCreatorInsightUi(row.optString("clip_id"), row.optString("body"), row.optLong("views"),
            row.optLong("unique_viewers"), row.optLong("watch_time_ms"), row.optDouble("average_completion"),
            row.optLong("completions"), row.optLong("skips"))
    } })
}


suspend fun SupabaseGateway.updateOwnSocialClip(session: SupabaseSession, postId: String, body: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val clean = body.trim()
    if (!postId.matches(Regex("[0-9a-fA-F-]{36}")) || clean.length > 2000) return@withContext GatewayResult(error = "Некорректное описание клипа.")
    val response = request("POST", "rest/v1/rpc/update_own_social_clip", session = session,
        body = JSONObject().put("p_post_id", postId).put("p_body", clean))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    else GatewayResult(value = response.second.trim().trim('"') == "true")
}


suspend fun SupabaseGateway.recordSocialClipWatch(
    session: SupabaseSession, postId: String, watchSessionId: String, watchedMs: Long, durationMs: Long,
    completed: Boolean, skipped: Boolean
): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    if (!postId.matches(Regex("[0-9a-fA-F-]{36}")) || !watchSessionId.matches(Regex("[0-9a-fA-F-]{36}")) || watchedMs !in 0L..90_000L || durationMs !in 1L..90_000L) {
        return@withContext GatewayResult(error = "Некорректные данные просмотра клипа.")
    }
    val response = request("POST", "rest/v1/rpc/record_social_clip_watch", session = session,
        body = JSONObject().put("p_post_id", postId).put("p_watch_session_id", watchSessionId).put("p_watched_ms", watchedMs)
            .put("p_duration_ms", durationMs).put("p_completed", completed).put("p_skipped", skipped))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    else GatewayResult(value = response.second.trim().trim('"') == "true")
}


suspend fun SupabaseGateway.scheduleEncryptedMessage(
    session: SupabaseSession,
    chatId: String,
    senderDeviceId: String,
    clientMessageId: String,
    encryptedPayloadBase64Url: String,
    cryptoEpoch: Long,
    scheduledForEpochMs: Long
): GatewayResult<String> = withContext(Dispatchers.IO) {
    val now = System.currentTimeMillis()
    if (!ScheduledMessagePolicy.validate(scheduledForEpochMs, now) || cryptoEpoch < 0L ||
        !senderDeviceId.matches(Regex("[0-9a-fA-F-]{36}")) ||
        !clientMessageId.matches(Regex("[0-9a-fA-F-]{36}")) ||
        encryptedPayloadBase64Url.length !in 1..262144 ||
        !encryptedPayloadBase64Url.matches(Regex("[A-Za-z0-9_-]+={0,2}"))) {
        return@withContext GatewayResult(error = "Некорректные параметры зашифрованного отложенного сообщения.")
    }
    val e2eState = isE2EChatActive(session, chatId)
    if (e2eState.error != null) return@withContext GatewayResult(error = e2eState.error)
    if (e2eState.value != true) return@withContext GatewayResult(error = "Отложенная отправка доступна только после активации и проверки MLS в чате.")

    val conversationResponse = request(
        "GET", "rest/v1/pulse_e2e_conversations?select=state,epoch&chat_id=eq.${enc(chatId)}&limit=1",
        session = session
    )
    if (conversationResponse.first !in 200..299) return@withContext GatewayResult(error = errorMessage(conversationResponse.second))
    val conversation = runCatching { JSONArray(conversationResponse.second).optJSONObject(0) }.getOrNull()
    if (conversation == null || conversation.optString("state") != "active" || conversation.optLong("epoch", -1L) != cryptoEpoch) {
        return@withContext GatewayResult(error = "Ключевой эпохе чата уже не соответствует подготовленное сообщение. Зашифруйте его заново.")
    }
    val deviceResponse = request(
        "GET", "rest/v1/pulse_devices?select=id&user_id=eq.${enc(session.userId)}&id=eq.${enc(senderDeviceId)}&status=eq.active&limit=1",
        session = session
    )
    if (deviceResponse.first !in 200..299 || runCatching { JSONArray(deviceResponse.second).length() == 0 }.getOrDefault(true)) {
        return@withContext GatewayResult(error = "Устройство отправителя не зарегистрировано или отозвано.")
    }
    val body = JSONObject()
        .put("chat_id", chatId)
        .put("user_id", session.userId)
        .put("sender_device", senderDeviceId)
        .put("client_message_id", clientMessageId)
        .put("encrypted_payload", encryptedPayloadBase64Url)
        .put("crypto_protocol", "MLS")
        .put("crypto_epoch", cryptoEpoch)
        .put("scheduled_for", java.time.Instant.ofEpochMilli(scheduledForEpochMs).toString())
        .put("status", "pending")
    val response = request(
        "POST", "rest/v1/scheduled_messages?on_conflict=user_id,client_message_id&select=id,status,scheduled_for",
        session = session, body = body, prefer = "resolution=ignore-duplicates,return=representation"
    )
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
    if (row != null) return@withContext GatewayResult(value = row.optString("id"))
    val existing = request(
        "GET", "rest/v1/scheduled_messages?select=id,chat_id,encrypted_payload,crypto_epoch,status&user_id=eq.${enc(session.userId)}&client_message_id=eq.${enc(clientMessageId)}&limit=1",
        session = session
    )
    val found = if (existing.first in 200..299) runCatching { JSONArray(existing.second).optJSONObject(0) }.getOrNull() else null
    if (found == null || found.optString("chat_id") != chatId || found.optString("encrypted_payload") != encryptedPayloadBase64Url || found.optLong("crypto_epoch", -1L) != cryptoEpoch) {
        GatewayResult(error = "Конфликт повторной постановки отложенного сообщения.")
    } else GatewayResult(value = found.optString("id"))
}


suspend fun SupabaseGateway.cancelScheduledMessage(session: SupabaseSession, scheduledMessageId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!scheduledMessageId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный идентификатор отложенного сообщения.")
    val response = request(
        "PATCH", "rest/v1/scheduled_messages?id=eq.${enc(scheduledMessageId)}&user_id=eq.${enc(session.userId)}&status=eq.pending",
        session = session,
        body = JSONObject().put("status", "cancelled").put("updated_at", java.time.Instant.now().toString()),
        prefer = "return=representation"
    )
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val changed = runCatching { JSONArray(response.second).length() }.getOrDefault(0)
    if (changed == 0) GatewayResult(error = "Сообщение уже отправлено, отменено или недоступно.") else GatewayResult(value = Unit)
}


suspend fun SupabaseGateway.loadChatRetentionSettings(
    session: SupabaseSession,
    chatId: String
): GatewayResult<ChatRetentionSettings> = withContext(Dispatchers.IO) {
    val response = request(
        "GET", "rest/v1/chat_retention_settings?select=ttl_seconds,start_from&chat_id=eq.${enc(chatId)}&limit=1",
        session = session
    )
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
    val ttl = row?.optLong("ttl_seconds", 0L) ?: 0L
    val mode = row?.optString("start_from", "after_read") ?: "after_read"
    if (ttl !in setOf(0L, 3_600L, 86_400L, 604_800L, 2_592_000L) || mode !in setOf("after_send", "after_read")) {
        return@withContext GatewayResult(error = "Сервер вернул неподдерживаемые настройки исчезающих сообщений.")
    }
    GatewayResult(value = ChatRetentionSettings(ttl, mode))
}


suspend fun SupabaseGateway.updateChatRetentionSettings(
    session: SupabaseSession,
    chatId: String,
    ttlSeconds: Long,
    startFrom: String
): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (ttlSeconds !in setOf(0L, 3_600L, 86_400L, 604_800L, 2_592_000L) || startFrom !in setOf("after_send", "after_read")) {
        return@withContext GatewayResult(error = "Недопустимый срок исчезновения сообщений.")
    }
    val body = JSONObject()
        .put("chat_id", chatId)
        .put("changed_by", session.userId)
        .put("ttl_seconds", ttlSeconds)
        .put("start_from", startFrom)
        .put("updated_at", java.time.Instant.now().toString())
    val response = request(
        "POST", "rest/v1/chat_retention_settings?on_conflict=chat_id",
        session = session, body = body, prefer = "resolution=merge-duplicates,return=minimal"
    )
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
}


suspend fun SupabaseGateway.updateChatRetentionCategory(
    session: SupabaseSession, chatId: String, category: String, ttlSeconds: Long,
    startFrom: String, excludedSenderIds: List<String> = emptyList()
): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (category !in setOf("text", "media", "voice", "file", "sticker") ||
        ttlSeconds !in setOf(0L, 3_600L, 86_400L, 604_800L, 2_592_000L) ||
        startFrom !in setOf("after_send", "after_read") || excludedSenderIds.size > 100 ||
        excludedSenderIds.any { !it.matches(Regex("[0-9a-fA-F-]{36}")) }) {
        return@withContext GatewayResult(error = "Некорректные настройки срока хранения категории.")
    }
    val body = JSONObject().put("p_chat_id", chatId).put("p_category", category)
        .put("p_ttl_seconds", ttlSeconds).put("p_start_from", startFrom)
        .put("p_excluded_sender_ids", JSONArray(excludedSenderIds))
    val response = request("POST", "rest/v1/rpc/update_chat_retention_category", session = session, body = body)
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
}


suspend fun SupabaseGateway.claimViewOnceMessage(session: SupabaseSession, messageId: String): GatewayResult<ViewOnceClaimUi> = withContext(Dispatchers.IO) {
    if (!messageId.matches(Regex("^[0-9a-fA-F-]{36}$"))) return@withContext GatewayResult(error = "Некорректное сообщение.")
    val guard = guardMessageMutationById(session, messageId)
    if (guard.error != null) return@withContext GatewayResult(error = guard.error, statusCode = guard.statusCode)
    val response = request("POST", "rest/v1/rpc/claim_view_once_message", session = session,
        body = JSONObject().put("p_message_id", messageId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val json = runCatching { JSONObject(response.second) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Сервер вернул некорректный сеанс просмотра.")
    val status = json.optString("status")
    val token = json.optString("lease_token").takeIf { it.matches(Regex("^[0-9a-fA-F-]{36}$")) }
    if (status == "claimed" && token == null) GatewayResult(error = "Сервер не выдал токен просмотра.")
    else if (status !in setOf("sender", "claimed")) GatewayResult(error = "Медиа уже просмотрено или недоступно.")
    else GatewayResult(value = ViewOnceClaimUi(status, token))
}


suspend fun SupabaseGateway.downloadViewOnceToTempFile(
    session: SupabaseSession,
    messageId: String,
    leaseToken: String?,
    storagePath: String,
    fileName: String,
    tempDirectory: File
): GatewayResult<File> = withContext(Dispatchers.IO) {
    if (!messageId.matches(Regex("^[0-9a-fA-F-]{36}$")) ||
        (!leaseToken.isNullOrBlank() && !leaseToken.matches(Regex("^[0-9a-fA-F-]{36}$"))) ||
        storagePath.isBlank() || storagePath.startsWith("/") ||
        storagePath.split('/').any { it.isBlank() || it == "." || it == ".." || '\\' in it }) {
        return@withContext GatewayResult(error = "Недопустимый одноразовый файл.")
    }
    val safeName = fileName.substringAfterLast('/').substringAfterLast('\\')
        .replace(Regex("[^\\p{L}\\p{N}._-]"), "_").take(100).ifBlank { "view-once.bin" }
    if (!tempDirectory.exists() && !tempDirectory.mkdirs()) {
        return@withContext GatewayResult(error = "Не удалось подготовить временное хранилище.")
    }
    val file = File.createTempFile("pulse-view-once-", "-$safeName", tempDirectory)
    try {
        val body = JSONObject()
            .put("message_id", messageId)
            .put("lease_token", leaseToken ?: JSONObject.NULL)
            .put("storage_path", storagePath)
        val req = Request.Builder()
            .url(projectUrl.trimEnd('/') + "/functions/v1/view-once-media")
            .header("apikey", publishableKey)
            .header("Authorization", "Bearer ${session.accessToken}")
            .header("Cache-Control", "no-store")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        client.newCall(req).execute().use { result ->
            if (!result.isSuccessful) {
                val message = result.body?.string()?.take(400).orEmpty()
                error("Не удалось открыть одноразовый файл (HTTP ${result.code}): ${message.ifBlank { result.message }}")
            }
            val responseBody = result.body ?: error("Сервер вернул пустой одноразовый файл.")
            val expectedLength = responseBody.contentLength()
            if (expectedLength > 30L * 1024L * 1024L) {
                error("Одноразовый файл превышает 30 МБ.")
            }
            var total = 0L
            responseBody.byteStream().use { input -> file.outputStream().buffered().use { output ->
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count == 0) continue
                    total = Math.addExact(total, count.toLong())
                    if (total > 30L * 1024L * 1024L) error("Одноразовый файл превышает 30 МБ.")
                    output.write(buffer, 0, count)
                }
                output.flush()
            } }
            if (total <= 0L || file.length() != total || (expectedLength >= 0L && total != expectedLength)) {
                error("Одноразовый файл пуст или загружен не полностью.")
            }
        }
        GatewayResult(value = file)
    } catch (error: Exception) {
        file.delete()
        GatewayResult(error = error.message ?: "Ошибка загрузки одноразового медиа.")
    }
}


suspend fun SupabaseGateway.listStickerCatalog(session: SupabaseSession, query: String = ""): GatewayResult<List<StickerPackUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/list_sticker_catalog", session=session,
        body=JSONObject().put("p_query",query.take(80)).put("p_limit",80))
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second))
    val rows=runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error="Не удалось разобрать каталог стикеров.") }
    GatewayResult(value=(0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> StickerPackUi(
        row.optString("pack_id"),row.optString("title"),row.optString("description"),
        row.optString("creator_id").takeIf { it.isNotBlank() && it!="null" },row.optString("creator_name"),
        row.optBoolean("is_public"),row.optBoolean("is_installed"),row.optInt("stickers_count")
    ) } })
}


suspend fun SupabaseGateway.loadStickersForPack(session: SupabaseSession, packId: String): GatewayResult<List<StickerUi>> = withContext(Dispatchers.IO) {
    val response=request("POST","rest/v1/rpc/list_stickers_for_pack",session=session,body=JSONObject().put("p_pack_id",packId))
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second))
    val rows=runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error="Не удалось загрузить стикерпак.") }
    val pending=(0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { it to it.optString("storage_path") } }
    val signed=createSocialMediaSignedUrls(session,"pulse-stickers",pending.map { it.second }.filter(String::isNotBlank).distinct())
    GatewayResult(value=pending.mapNotNull { (row,path) -> signed[path]?.let { url -> StickerUi(
        row.optString("sticker_id"),row.optString("pack_id"),url,row.optString("mime_type"),
        row.optInt("width",512),row.optInt("height",512),row.optString("emoji").takeIf { it.isNotBlank() && it!="null" },
        row.optBoolean("is_favorite"),row.optInt("sort_order"),row.optBoolean("is_public",true)
    ) } })
}


suspend fun SupabaseGateway.loadMyStickerState(session: SupabaseSession,state:String):GatewayResult<List<StickerUi>> = withContext(Dispatchers.IO) {
    if(state !in setOf("favorites","recent")) return@withContext GatewayResult(error="Неизвестный список стикеров.")
    val response=request("POST","rest/v1/rpc/list_my_sticker_state",session=session,body=JSONObject().put("p_state",state))
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second))
    val rows=runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error="Не удалось загрузить стикеры.") }
    val pending=(0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { it to it.optString("storage_path") } }
    val signed=createSocialMediaSignedUrls(session,"pulse-stickers",pending.map { it.second }.filter(String::isNotBlank).distinct())
    GatewayResult(value=pending.mapNotNull { (row,path) -> signed[path]?.let { StickerUi(
        row.optString("sticker_id"),row.optString("pack_id"),it,row.optString("mime_type"),row.optInt("width",512),row.optInt("height",512),
        row.optString("emoji").takeIf { e -> e.isNotBlank() && e!="null" },row.optBoolean("is_favorite"),row.optInt("sort_order"),row.optBoolean("is_public",true)
    ) } })
}


suspend fun SupabaseGateway.createStickerPack(session:SupabaseSession,title:String,description:String,isPublic:Boolean):GatewayResult<String> = withContext(Dispatchers.IO) {
    val response=request("POST","rest/v1/rpc/create_sticker_pack",session=session,body=JSONObject()
        .put("p_title",title.trim().take(80)).put("p_description",description.trim().take(300)).put("p_is_public",isPublic))
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second))
    GatewayResult(value=response.second.trim().trim('"').takeIf { it.isNotBlank() })
}


suspend fun SupabaseGateway.addStickerToPack(session:SupabaseSession,packId:String,fileName:String,mimeType:String,bytes:ByteArray,width:Int,height:Int,emoji:String?):GatewayResult<String> = withContext(Dispatchers.IO) {
    val policyError=StickerAssetPolicy.validate(mimeType,bytes.size.toLong(),width,height,0)
    if(policyError!=null) return@withContext GatewayResult(error=policyError)
    val ext=when(mimeType){"image/webp"->"webp";"image/png"->"png";"image/jpeg"->"jpg";"image/gif"->"gif";"image/webm","video/webm"->"webm";else->"mp4"}
    val path="$packId/${java.util.UUID.randomUUID()}.$ext"
    val upload=Request.Builder().url(projectUrl.trimEnd('/')+"/storage/v1/object/pulse-stickers/"+path.split('/').joinToString("/"){enc(it)})
        .header("apikey",publishableKey).header("Authorization","Bearer ${session.accessToken}")
        .header("Content-Type",mimeType).header("x-upsert","false").post(bytes.toRequestBody(mimeType.toMediaType())).build()
    val result=try{mediaUploadClient.newCall(upload).execute().use{it.code to it.body?.string().orEmpty()}}catch(e:Exception){0 to (e.message?:"Ошибка загрузки стикера")}
    if(result.first !in 200..299) return@withContext GatewayResult(error=errorMessage(result.second))
    val register=request("POST","rest/v1/rpc/register_sticker",session=session,body=JSONObject()
        .put("p_pack_id",packId).put("p_storage_path",path).put("p_mime_type",mimeType)
        .put("p_width",width.coerceIn(1,2048)).put("p_height",height.coerceIn(1,2048))
        .put("p_emoji",emoji?:JSONObject.NULL).put("p_file_size_bytes",bytes.size))
    if(register.first !in 200..299){request("DELETE","storage/v1/object/pulse-stickers/"+path.split('/').joinToString("/"){enc(it)},session=session);return@withContext GatewayResult(error=errorMessage(register.second))}
    GatewayResult(value=register.second.trim().trim('"'))
}


suspend fun SupabaseGateway.listMusicTracks(session: SupabaseSession, query: String = ""): GatewayResult<List<MusicTrackUi>> = withContext(Dispatchers.IO) {
    val q = query.trim().take(80)
    // PostgREST accepts one top-level `or` parameter. Combine visibility and
    // title/artist search in `and` so one filter cannot overwrite the other.
    val visibility = "or(is_public.eq.true,owner_id.eq.${enc(session.userId)})"
    val search = if (q.isBlank()) null else "or(title.ilike.*${enc(q)}*,artist.ilike.*${enc(q)}*,album.ilike.*${enc(q)}*)"
    val filter = if (search == null) "&$visibility" else "&and=($visibility,$search)"
    val response = request("GET", "rest/v1/music_tracks?select=id,owner_id,title,artist,album,mime_type,duration_ms,storage_path,is_public&is_deleted=eq.false$filter&order=created_at.desc&limit=200", session=session)
    if (response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error="Не удалось разобрать музыкальную библиотеку.") }
    val parsed = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.mapNotNull { row ->
        val id=row.optString("id"); val path=row.optString("storage_path")
        if(id.isBlank()||path.isBlank()) null else row to path
    }
    // Long-form tracks can exceed the normal 15-minute social-media URL TTL.
    val signed = createSocialMediaSignedUrls(session, "pulse-music", parsed.map { it.second }, expiresInSeconds = 6 * 60 * 60)
    val favoriteResponse=request("GET","rest/v1/music_favorites?select=track_id&user_id=eq.${enc(session.userId)}",session=session)
    val favorites=if(favoriteResponse.first in 200..299) runCatching { JSONArray(favoriteResponse.second) }.getOrNull()?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("track_id") }.toSet() } ?: emptySet() else emptySet()
    GatewayResult(value=parsed.mapNotNull { (row,path) -> signed[path]?.let { url -> MusicTrackUi(row.optString("id"),row.optString("owner_id"),row.optString("title"),row.optString("artist"),row.optString("album").takeIf { it.isNotBlank()&&it!="null" },row.optString("mime_type"),row.optLong("duration_ms"),url,row.optString("id") in favorites,row.optBoolean("is_public")) } })
}

/** Downloads a signed pulse-music object into the app-private offline cache without buffering it in RAM. */
