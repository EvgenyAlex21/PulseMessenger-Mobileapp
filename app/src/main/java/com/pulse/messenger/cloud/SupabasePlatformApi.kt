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


suspend fun SupabaseGateway.createBot(session: SupabaseSession, name: String, username: String, description: String = ""): GatewayResult<CreatedBotUi> = withContext(Dispatchers.IO) {
    if (name.trim().length !in 2..64 || !username.lowercase().matches(Regex("^[a-z][a-z0-9_]{4,27}_bot$")) || description.length > 300) return@withContext GatewayResult(error = "Проверьте название, username (формат name_bot) и описание бота.")
    val response = request("POST", "rest/v1/rpc/pulse_create_bot", session = session, body = JSONObject().put("p_name", name.trim()).put("p_username", username.trim()).put("p_description", description.trim()))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val json = runCatching { JSONObject(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Сервер вернул некорректный токен бота.")
    val bot = CreatedBotUi(json.optString("id"), json.optString("name"), json.optString("username"), json.optString("token"), json.optString("created_at"))
    if (!bot.id.matches(Regex("[0-9a-fA-F-]{36}")) || !bot.token.startsWith("pbot_") || bot.token.length < 60) GatewayResult(error = "Сервер не выдал одноразовый токен бота.") else GatewayResult(value = bot)
}


suspend fun SupabaseGateway.loadMyBots(session: SupabaseSession): GatewayResult<List<BotUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_list_my_bots", session = session, body = JSONObject())
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный список ботов.")
    GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> BotUi(
        row.optString("id"), row.optString("name"), row.optString("username"), row.optString("description"), row.optString("start_message"), row.optBoolean("enabled"), row.optString("created_at"),
        row.optString("token_prefix").takeIf { it.isNotBlank() && it != "null" }, row.optString("last_used_at").takeIf { it.isNotBlank() && it != "null" },
        row.optString("access_role", "owner").ifBlank { "owner" }
    ) } })
}


suspend fun SupabaseGateway.revokeBot(session: SupabaseSession, botId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_revoke_bot", session = session, body = JSONObject().put("p_bot_id", botId))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Бот уже отключён.")
}


suspend fun SupabaseGateway.setBotStartMessage(session: SupabaseSession, botId: String, startMessage: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!botId.matches(Regex("[0-9a-fA-F-]{36}")) || startMessage.length > 2000) return@withContext GatewayResult(error = "Некорректное приветствие бота.")
    val response = request("POST", "rest/v1/rpc/pulse_set_bot_start_message", session = session,
        body = JSONObject().put("p_bot_id", botId).put("p_start_message", startMessage))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
    else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Бот не найден или отключён.")
}


suspend fun SupabaseGateway.setBotCommands(session: SupabaseSession, botId: String, commands: List<Pair<String, String>>): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!botId.matches(Regex("[0-9a-fA-F-]{36}")) || commands.size > 100 || commands.any { !it.first.matches(Regex("^[a-z0-9_]{1,32}$")) || it.second.isBlank() || it.second.length > 256 } || commands.map { it.first }.distinct().size != commands.size)
        return@withContext GatewayResult(error = "Команды должны иметь уникальные имена из a-z, 0-9, _; не более 100 команд.")
    val payload = JSONArray().apply { commands.forEachIndexed { index, item -> put(JSONObject().put("command", item.first).put("description", item.second).put("sort_order", index)) } }
    val response = request("POST", "rest/v1/rpc/pulse_set_bot_commands", session = session,
        body = JSONObject().put("p_bot_id", botId).put("p_commands", payload))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
    else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Сервер не сохранил команды бота.")
}


suspend fun SupabaseGateway.setBotChatPermission(session: SupabaseSession, botId: String, chatId: String, canRead: Boolean, canSend: Boolean): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_set_bot_chat_permission", session = session, body = JSONObject()
        .put("p_bot_id", botId).put("p_chat_id", chatId).put("p_can_read", canRead).put("p_can_send", canSend))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
}


suspend fun SupabaseGateway.setBotChannelPermission(session: SupabaseSession, botId: String, channelId: String, canRead: Boolean, canPost: Boolean): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_set_bot_channel_permission", session = session, body = JSONObject()
        .put("p_bot_id", botId).put("p_channel_id", channelId).put("p_can_read", canRead).put("p_can_post", canPost))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
}


suspend fun SupabaseGateway.setBotDeveloper(session: SupabaseSession, botId: String, username: String, role: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!botId.matches(Regex("[0-9a-fA-F-]{36}")) || username.trim().length !in 3..64 || role !in setOf("manager", "developer", "analyst")) return@withContext GatewayResult(error = "Проверьте username и роль участника команды бота.")
    val response = request("POST", "rest/v1/rpc/pulse_set_bot_developer", session = session, body = JSONObject().put("p_bot_id", botId).put("p_username", username.trim()).put("p_role", role))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Участник команды не добавлен.")
}


suspend fun SupabaseGateway.setBotInlineEnabled(session: SupabaseSession, botId: String, enabled: Boolean): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_set_bot_inline_enabled", session = session, body = JSONObject().put("p_bot_id", botId).put("p_enabled", enabled))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Режим inline не изменён.")
}


suspend fun SupabaseGateway.removeBotDeveloper(session: SupabaseSession, botId: String, userId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_remove_bot_developer", session = session, body = JSONObject().put("p_bot_id", botId).put("p_user_id", userId))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Участник команды не найден.")
}


suspend fun SupabaseGateway.listBotTeam(session: SupabaseSession, botId: String): GatewayResult<List<BotTeamMemberUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_list_bot_team", session = session, body = JSONObject().put("p_bot_id", botId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректная команда бота.")
    GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { BotTeamMemberUi(it.optString("user_id"),it.optString("username"),it.optString("display_name"),it.optString("role"),it.optString("created_at")) } })
}


suspend fun SupabaseGateway.getBotInlineEnabled(session: SupabaseSession, botId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_get_bot_platform_settings", session = session, body = JSONObject().put("p_bot_id", botId))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
    else GatewayResult(value = runCatching { JSONObject(response.second).optBoolean("inline_enabled", true) }.getOrDefault(true))
}


suspend fun SupabaseGateway.getBotAnalytics(session: SupabaseSession, botId: String, days: Int = 30): GatewayResult<BotAnalyticsUi> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_get_bot_analytics", session = session, body = JSONObject().put("p_bot_id", botId).put("p_days", days.coerceIn(1,90)))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val row = runCatching { JSONObject(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректная аналитика бота.")
    GatewayResult(value = BotAnalyticsUi(row.optInt("days"),row.optInt("updates"),row.optInt("messages"),row.optInt("callbacks"),row.optInt("inline_queries"),row.optInt("memberships"),row.optInt("active_users")))
}


suspend fun SupabaseGateway.submitBotInlineQuery(session: SupabaseSession, username: String, query: String): GatewayResult<String> = withContext(Dispatchers.IO) {
    if (!username.matches(Regex("^[a-z][a-z0-9_]{4,27}_bot$")) || query.length > 256) return@withContext GatewayResult(error = "Некорректный inline-запрос.")
    val response = request("POST", "rest/v1/rpc/pulse_submit_bot_inline_query", session = session, body = JSONObject().put("p_username", username).put("p_query", query))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else response.second.trim().trim('"').takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) }?.let { GatewayResult(value = it) } ?: GatewayResult(error = "Inline-запрос не создан.")
}


suspend fun SupabaseGateway.getBotInlineQueryResults(session: SupabaseSession, queryId: String): GatewayResult<JSONObject> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_get_bot_inline_query_results", session = session, body = JSONObject().put("p_inline_query_id", queryId))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = runCatching { JSONObject(response.second) }.getOrNull() ?: JSONObject())
}


suspend fun SupabaseGateway.pressBotCallback(session: SupabaseSession, messageId: String, callbackData: String): GatewayResult<String> = withContext(Dispatchers.IO) {
    if (!messageId.matches(Regex("[0-9a-fA-F-]{36}")) || callbackData.length !in 1..64) return@withContext GatewayResult(error = "Некорректная callback-кнопка.")
    val response = request("POST", "rest/v1/rpc/pulse_press_bot_callback", session = session, body = JSONObject().put("p_message_id", messageId).put("p_callback_data", callbackData))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else response.second.trim().trim('"').takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) }?.let { GatewayResult(value = it) } ?: GatewayResult(error = "Callback не создан.")
}


suspend fun SupabaseGateway.getBotCallbackResult(session: SupabaseSession, callbackId: String): GatewayResult<JSONObject> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_get_bot_callback_result", session = session, body = JSONObject().put("p_callback_id", callbackId))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = runCatching { JSONObject(response.second) }.getOrNull() ?: JSONObject())
}


suspend fun SupabaseGateway.registerMiniApp(
    session: SupabaseSession, title: String, description: String, origin: String, launchPath: String,
    permissions: List<String>, isPublic: Boolean, developerContact: String = "",
    privacyPolicyUrl: String = "", termsUrl: String = "", iconUrl: String = ""
): GatewayResult<String> = withContext(Dispatchers.IO) {
    val cleanOrigin = origin.trim().lowercase()
    val parsed = runCatching { android.net.Uri.parse(cleanOrigin) }.getOrNull()
    fun validHttps(value: String) = value.isBlank() || runCatching { android.net.Uri.parse(value).let { it.scheme == "https" && !it.host.isNullOrBlank() && it.userInfo == null } }.getOrDefault(false)
    if (title.trim().length !in 2..64 || parsed?.scheme != "https" || parsed.host.isNullOrBlank() || parsed.path.orEmpty() !in listOf("", "/") || parsed.userInfo != null ||
        launchPath.length > 512 || !launchPath.startsWith("/") || ".." in launchPath || launchPath.contains('\\') ||
        permissions.any { it !in setOf("basic_profile", "open_chat", "send_message") } || developerContact.length > 254 ||
        !validHttps(privacyPolicyUrl) || !validHttps(termsUrl) || !validHttps(iconUrl)) return@withContext GatewayResult(error = "Проверьте HTTPS origin, путь, контакт и HTTPS-ссылки политики Mini App.")
    val response = request("POST", "rest/v1/rpc/pulse_register_mini_app_v2", session = session, body = JSONObject()
        .put("p_title", title.trim()).put("p_description", description.take(280)).put("p_origin", cleanOrigin).put("p_launch_path", launchPath)
        .put("p_permissions", JSONArray(permissions.distinct())).put("p_is_public", isPublic).put("p_developer_contact", developerContact.trim())
        .put("p_privacy_policy_url", privacyPolicyUrl.trim()).put("p_terms_url", termsUrl.trim()).put("p_icon_url", iconUrl.trim()))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else response.second.trim().trim('"').takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) }?.let { GatewayResult(value = it) } ?: GatewayResult(error = "Сервер не вернул идентификатор Mini App.")
}


suspend fun SupabaseGateway.loadMiniApps(session: SupabaseSession): GatewayResult<List<MiniAppUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_list_mini_apps_v2", session = session, body = JSONObject())
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный список Mini Apps.")
    GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> MiniAppUi(
        row.optString("id"), row.optString("title"), row.optString("description"), row.optString("origin"), row.optString("launch_path"),
        row.optJSONArray("permissions")?.let { a -> (0 until a.length()).mapNotNull(a::optString) }.orEmpty(), row.optBoolean("is_public"), row.optString("owner_id"),
        row.optString("developer_contact"), row.optString("privacy_policy_url"), row.optString("terms_url"), row.optString("icon_url")
    ) } })
}


suspend fun SupabaseGateway.discoverMiniApps(session: SupabaseSession, query: String = ""): GatewayResult<List<MiniAppUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_discover_mini_apps", session = session, body = JSONObject().put("p_query", query.take(80)))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный каталог Mini Apps.")
    GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> MiniAppUi(
        row.optString("id"), row.optString("title"), row.optString("description"), row.optString("origin"), row.optString("launch_path"),
        row.optJSONArray("permissions")?.let { a -> (0 until a.length()).mapNotNull(a::optString) }.orEmpty(), true, row.optString("owner_id"),
        row.optString("developer_contact"), row.optString("privacy_policy_url"), row.optString("terms_url"), row.optString("icon_url")
    ) } })
}


suspend fun SupabaseGateway.createMiniAppLaunch(session: SupabaseSession, appId: String): GatewayResult<MiniAppLaunchUi> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_create_mini_app_launch", session = session, body = JSONObject().put("p_app_id", appId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val row = runCatching { JSONObject(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный launch grant Mini App.")
    val grant = MiniAppLaunchUi(row.optString("launch_id"), row.optString("launch_token"), row.optString("origin"), row.optString("launch_path"), row.optInt("expires_in"),
        row.optJSONArray("permissions")?.let { a -> (0 until a.length()).mapNotNull(a::optString) }.orEmpty())
    if (grant.token.length != 64 || !grant.origin.startsWith("https://") || grant.expiresInSeconds !in 1..1800) GatewayResult(error = "Сервер вернул небезопасный Mini App grant.") else GatewayResult(value = grant)
}


suspend fun SupabaseGateway.revokeMiniAppLaunch(session: SupabaseSession, launchId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!launchId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный запуск Mini App.")
    val response = request("POST", "rest/v1/rpc/pulse_revoke_mini_app_launch", session = session, body = JSONObject().put("p_launch_id", launchId))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
}


suspend fun SupabaseGateway.miniAppDeveloperApi(session: SupabaseSession, body: JSONObject): GatewayResult<JSONObject> = withContext(Dispatchers.IO) {
    val response = request("POST", "functions/v1/mini-app-developer-api", session, body)
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    else runCatching { JSONObject(response.second) }
        .fold({ GatewayResult(value = it) }, { GatewayResult(error = "Некорректный ответ developer API Mini Apps.") })
}


suspend fun SupabaseGateway.walletAccountApi(session: SupabaseSession, body: JSONObject): GatewayResult<JSONObject> = withContext(Dispatchers.IO) {
    val response = request("POST", "functions/v1/wallet-account-api", session, body)
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    else runCatching { JSONObject(response.second) }
        .fold({ GatewayResult(value = it) }, { GatewayResult(error = "Некорректный ответ wallet API.") })
}


suspend fun SupabaseGateway.opsAdminApi(session: SupabaseSession, body: JSONObject): GatewayResult<JSONObject> = withContext(Dispatchers.IO) {
    val response = request("POST", "functions/v1/ops-admin-api", session, body)
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    else runCatching { JSONObject(response.second) }
        .fold({ GatewayResult(value = it) }, { GatewayResult(error = "Некорректный ответ operations API.") })
}


suspend fun SupabaseGateway.removeMiniApp(session: SupabaseSession, appId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_remove_mini_app", session = session, body = JSONObject().put("p_app_id", appId))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Mini App уже отключено.")
}


suspend fun SupabaseGateway.createCommunity(session: SupabaseSession, title: String, description: String, isPrivate: Boolean): GatewayResult<Pair<String, String>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_create_community", session = session, body = JSONObject()
        .put("p_title", title.trim()).put("p_description", description.take(500)).put("p_is_private", isPrivate))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val row = runCatching { JSONObject(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный ответ создания сообщества.")
    val id = row.optString("id"); val code = row.optString("invite_code")
    if (!id.matches(Regex("[0-9a-fA-F-]{36}")) || code.length != 32) GatewayResult(error = "Сообщество не подтверждено сервером.") else GatewayResult(value = id to code)
}


suspend fun SupabaseGateway.loadCommunities(session: SupabaseSession): GatewayResult<List<CommunityUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_list_communities", session = session, body = JSONObject())
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный список сообществ.")
    GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> CommunityUi(
        row.optString("id"), row.optString("title"), row.optString("description"), row.optString("role"), row.optInt("members_count"),
        row.optInt("groups_count"), row.optInt("channels_count"), row.optBoolean("is_private"), row.optString("invite_code").takeIf { it.isNotBlank() && it != "null" }
    ) } })
}


suspend fun SupabaseGateway.discoverPublicCommunities(session: SupabaseSession, query: String = ""): GatewayResult<List<PublicCommunityUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_discover_public_communities", session = session, body = JSONObject().put("p_query", query.take(80)))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный публичный каталог.")
    GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> PublicCommunityUi(row.optString("id"), row.optString("title"), row.optString("description"), row.optInt("members_count"), row.optInt("groups_count"), row.optInt("channels_count")) } })
}


suspend fun SupabaseGateway.joinPublicCommunity(session: SupabaseSession, communityId: String): GatewayResult<String> = withContext(Dispatchers.IO) {
    if (!communityId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректное сообщество.")
    val response = request("POST", "rest/v1/rpc/pulse_join_public_community", session = session, body = JSONObject().put("p_community_id", communityId))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else response.second.trim().trim('"').takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) }?.let { GatewayResult(value = it) } ?: GatewayResult(error = "Сервер не подтвердил вступление.")
}


suspend fun SupabaseGateway.loadCommunityChildren(session: SupabaseSession, communityId: String): GatewayResult<List<CommunityChildUi>> = withContext(Dispatchers.IO) {
    if (!communityId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректное сообщество.")
    val response = request("POST", "rest/v1/rpc/pulse_list_community_children", session = session, body = JSONObject().put("p_community_id", communityId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректная структура сообщества.")
    GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> CommunityChildUi(row.optString("kind"), row.optString("id"), row.optString("title"), row.optInt("display_order")) } })
}


suspend fun SupabaseGateway.setCommunityParent(session: SupabaseSession, communityId: String, parentCommunityId: String?, order: Int = 0): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!communityId.matches(Regex("[0-9a-fA-F-]{36}")) || (parentCommunityId != null && !parentCommunityId.matches(Regex("[0-9a-fA-F-]{36}")))) return@withContext GatewayResult(error = "Некорректный узел иерархии.")
    val response = request("POST", "rest/v1/rpc/pulse_set_community_parent", session = session, body = JSONObject().put("p_community_id", communityId).put("p_parent_community_id", parentCommunityId ?: JSONObject.NULL).put("p_display_order", order.coerceIn(-10000,10000)))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Иерархия не изменена.")
}


suspend fun SupabaseGateway.loadCommunityHierarchy(session: SupabaseSession, rootId: String? = null): GatewayResult<List<CommunityHierarchyUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_list_community_hierarchy", session = session, body = JSONObject().put("p_root_community_id", rootId ?: JSONObject.NULL))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректная иерархия сообществ.")
    GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> CommunityHierarchyUi(
        row.optString("id"),row.optString("parent_community_id").takeIf { it.isNotBlank() && it != "null" },row.optString("title"),row.optString("role"),row.optInt("depth"),row.optInt("hierarchy_order"),row.optBoolean("is_private")
    ) } })
}


suspend fun SupabaseGateway.setCommunityMemberRole(session: SupabaseSession, communityId: String, userId: String, role: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (role !in setOf("admin","member")) return@withContext GatewayResult(error = "Недопустимая роль участника.")
    val response = request("POST", "rest/v1/rpc/pulse_set_community_member_role", session = session, body = JSONObject().put("p_community_id", communityId).put("p_user_id", userId).put("p_role", role))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Роль участника не изменена.")
}


suspend fun SupabaseGateway.loadCommunityAudit(session: SupabaseSession, communityId: String): GatewayResult<List<CommunityAuditUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_list_community_audit", session = session, body = JSONObject().put("p_community_id", communityId).put("p_limit", 100))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный журнал сообщества.")
    GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> CommunityAuditUi(
        row.optLong("id"),row.optString("actor_id").takeIf { it.isNotBlank() && it != "null" },row.optString("action"),row.optString("target_user_id").takeIf { it.isNotBlank() && it != "null" },row.optJSONObject("details") ?: JSONObject(),row.optString("created_at")
    ) } })
}


suspend fun SupabaseGateway.removeCommunityMember(session: SupabaseSession, communityId: String, userId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!communityId.matches(Regex("[0-9a-fA-F-]{36}")) || !userId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный участник сообщества.")
    val response = request("POST", "rest/v1/rpc/pulse_remove_community_member", session = session, body = JSONObject().put("p_community_id", communityId).put("p_user_id", userId))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Участник не удалён.")
}


suspend fun SupabaseGateway.loadCommunityMembers(session: SupabaseSession, communityId: String): GatewayResult<List<CommunityMemberUi>> = withContext(Dispatchers.IO) {
    if (!communityId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректное сообщество.")
    val response = request("POST", "rest/v1/rpc/pulse_list_community_members", session = session, body = JSONObject().put("p_community_id", communityId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный список участников.")
    GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> CommunityMemberUi(row.optString("user_id"), row.optString("username"), row.optString("display_name"), row.optString("role")) } })
}


suspend fun SupabaseGateway.joinCommunity(session: SupabaseSession, inviteCode: String): GatewayResult<String> = withContext(Dispatchers.IO) {
    if (!inviteCode.matches(Regex("[0-9a-fA-F]{32}"))) return@withContext GatewayResult(error = "Код приглашения сообщества некорректен.")
    val response = request("POST", "rest/v1/rpc/pulse_join_community", session = session, body = JSONObject().put("p_invite_code", inviteCode.lowercase()))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else response.second.trim().trim('"').takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) }?.let { GatewayResult(value = it) } ?: GatewayResult(error = "Сервер не подтвердил вступление.")
}


suspend fun SupabaseGateway.linkCommunityChat(session: SupabaseSession, communityId: String, chatId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_link_community_chat", session = session, body = JSONObject()
        .put("p_community_id", communityId).put("p_chat_id", chatId).put("p_display_order", 0))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
}


suspend fun SupabaseGateway.linkCommunityChannel(session: SupabaseSession, communityId: String, channelId: String, isAnnouncement: Boolean = false): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_link_community_channel", session = session, body = JSONObject()
        .put("p_community_id", communityId).put("p_channel_id", channelId).put("p_display_order", 0).put("p_is_announcement", isAnnouncement))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
}


suspend fun SupabaseGateway.unlinkCommunityChild(session: SupabaseSession, communityId: String, child: CommunityChildUi): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!communityId.matches(Regex("[0-9a-fA-F-]{36}")) || !child.id.matches(Regex("[0-9a-fA-F-]{36}")) || child.kind !in setOf("group", "channel", "announcement", "community")) return@withContext GatewayResult(error = "Некорректная связь сообщества.")
    if (child.kind == "community") return@withContext setCommunityParent(session, child.id, null)
    val function = if (child.kind == "group") "pulse_unlink_community_chat" else "pulse_unlink_community_channel"
    val key = if (child.kind == "group") "p_chat_id" else "p_channel_id"
    val response = request("POST", "rest/v1/rpc/$function", session = session, body = JSONObject().put("p_community_id", communityId).put(key, child.id))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Связь уже удалена.")
}


suspend fun SupabaseGateway.leaveCommunity(session: SupabaseSession, communityId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_leave_community", session = session, body = JSONObject().put("p_community_id", communityId))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Не удалось выйти из сообщества.")
}


suspend fun SupabaseGateway.deleteCommunity(session: SupabaseSession, communityId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_delete_community", session = session, body = JSONObject().put("p_community_id", communityId))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Сообщество не удалено.")
}


suspend fun SupabaseGateway.startLiveLocation(session: SupabaseSession, chatId: String, durationMinutes: Int, label: String = "Геопозиция", recordRoute: Boolean = false): GatewayResult<String> = withContext(Dispatchers.IO) {
    if (durationMinutes !in setOf(15,30,60,120,240,480,720,1440)) return@withContext GatewayResult(error = "Недопустимый срок трансляции.")
    val guard = guardPlaintextMessageMutation(session, chatId)
    if (guard.error != null) return@withContext GatewayResult(error = guard.error, statusCode = guard.statusCode)
    val response = request("POST", "rest/v1/rpc/pulse_start_live_location", session = session, body = JSONObject()
        .put("p_chat_id", chatId).put("p_duration_minutes", durationMinutes).put("p_label", label.take(80)).put("p_record_route", recordRoute))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else response.second.trim().trim('"').takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) }?.let { GatewayResult(value = it) } ?: GatewayResult(error = "Сервер не создал сеанс геолокации.")
}


suspend fun SupabaseGateway.updateLiveLocation(session: SupabaseSession, sessionId: String, latitude: Double, longitude: Double, accuracyMeters: Double?, recordRoute: Boolean = false): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!latitude.isFinite() || latitude !in -90.0..90.0 || !longitude.isFinite() || longitude !in -180.0..180.0 || (accuracyMeters != null && (!accuracyMeters.isFinite() || accuracyMeters !in 0.0..100000.0))) return@withContext GatewayResult(error = "Некорректные координаты.")
    val body = JSONObject().put("p_session_id", sessionId).put("p_latitude", latitude).put("p_longitude", longitude)
        .put("p_accuracy_m", accuracyMeters ?: JSONObject.NULL).put("p_record_route", recordRoute)
    val response = request("POST", "rest/v1/rpc/pulse_update_live_location", session = session, body = body)
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
}


suspend fun SupabaseGateway.stopLiveLocation(session: SupabaseSession, sessionId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_stop_live_location", session = session, body = JSONObject().put("p_session_id", sessionId))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Трансляция уже завершена.")
}


suspend fun SupabaseGateway.listLiveLocations(session: SupabaseSession, chatId: String): GatewayResult<List<LiveLocationUi>> = withContext(Dispatchers.IO) {
    val guard = guardPlaintextMessageMutation(session, chatId)
    if (guard.error != null) return@withContext GatewayResult(error = guard.error, statusCode = guard.statusCode)
    val response = request("POST", "rest/v1/rpc/pulse_list_live_locations", session = session, body = JSONObject().put("p_chat_id", chatId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный список геопозиций.")
    GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> LiveLocationUi(
        row.optString("session_id"), row.optString("user_id"), row.optString("display_name"), row.optDouble("latitude"), row.optDouble("longitude"),
        row.optDouble("accuracy_m").takeUnless { row.isNull("accuracy_m") }, row.optString("updated_at"), row.optString("expires_at"), row.optString("label")
    ) } })
}


suspend fun SupabaseGateway.listLiveLocationRoute(session: SupabaseSession, sessionId: String): GatewayResult<List<LiveLocationRoutePointUi>> = withContext(Dispatchers.IO) {
    if (!sessionId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный сеанс геопозиции.")
    val response = request("POST", "rest/v1/rpc/pulse_list_live_location_route", session = session,
        body = JSONObject().put("p_session_id", sessionId).put("p_limit", 6000))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Некорректная история маршрута.")
    GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row ->
        val lat = row.optDouble("latitude", Double.NaN); val lon = row.optDouble("longitude", Double.NaN)
        if (!lat.isFinite() || lat !in -90.0..90.0 || !lon.isFinite() || lon !in -180.0..180.0) null
        else LiveLocationRoutePointUi(row.optString("session_id"), lat, lon,
            row.optDouble("accuracy_m").takeUnless { row.isNull("accuracy_m") }, row.optString("recorded_at"))
    } }.sortedBy { it.recordedAt })
}


suspend fun SupabaseGateway.completeViewOnceMessage(session: SupabaseSession, messageId: String, leaseToken: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!leaseToken.matches(Regex("^[0-9a-fA-F-]{36}$"))) return@withContext GatewayResult(error = "Токен просмотра недействителен.")
    val guard = guardMessageMutationById(session, messageId)
    if (guard.error != null) return@withContext guard
    val response = request("POST", "rest/v1/rpc/complete_view_once_message", session = session,
        body = JSONObject().put("p_message_id", messageId).put("p_lease_token", leaseToken))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
    else if (response.second.trim() == "true") GatewayResult(value = Unit)
    else GatewayResult(error = "Сеанс одноразового просмотра уже завершён или заменён.")
}


suspend fun SupabaseGateway.releaseViewOnceClaim(session: SupabaseSession, messageId: String, leaseToken: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!messageId.matches(Regex("^[0-9a-fA-F-]{36}$")) || !leaseToken.matches(Regex("^[0-9a-fA-F-]{36}$"))) {
        return@withContext GatewayResult(error = "Некорректный сеанс просмотра.")
    }
    val response = request("POST", "rest/v1/rpc/release_view_once_message", session = session,
        body = JSONObject().put("p_message_id", messageId).put("p_lease_token", leaseToken))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
    else GatewayResult(value = Unit)
}

/** Streams one authenticated private Storage object into a caller-owned sink. */
