package com.pulse.messenger.cloud

import com.pulse.messenger.data.AttachmentUi
import com.pulse.messenger.data.ChatKind
import com.pulse.messenger.data.ChatUi
import com.pulse.messenger.data.MessageUi
import com.pulse.messenger.data.DeliveryStatus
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
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

sealed class AuthOutcome {
    data class SignedIn(val session: SupabaseSession) : AuthOutcome()
    data class NeedsEmailConfirmation(val message: String) : AuthOutcome()
    data class Failed(val message: String) : AuthOutcome()
}

data class CloudProfile(val id: String, val displayName: String, val username: String?)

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
                messages = latestMessage?.let(::listOf) ?: emptyList()
            )
        }
        GatewayResult(value = result)
    }

    suspend fun loadMessages(session: SupabaseSession, chatId: String): GatewayResult<List<MessageUi>> = withContext(Dispatchers.IO) {
        val response = request(
            "GET",
            "rest/v1/messages?select=id,body,sender_id,created_at,message_type,message_attachments(id,storage_path,file_name,mime_type,size_bytes),message_receipts(user_id,delivered_at,read_at)&chat_id=eq.${enc(chatId)}&order=created_at.asc&limit=500",
            session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val array = runCatching { JSONArray(response.second) }.getOrElse {
            return@withContext GatewayResult(error = "Не удалось разобрать историю сообщений.")
        }
        val messages = (0 until array.length()).mapNotNull { i ->
            array.optJSONObject(i)?.toCloudMessage(session.userId, messageSequence.getAndIncrement())
        }
        GatewayResult(value = messages)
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

    suspend fun sendMessage(session: SupabaseSession, chatId: String, text: String): GatewayResult<MessageUi> = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("chat_id", chatId)
            .put("sender_id", session.userId)
            .put("body", text)
            .put("message_type", "text")
        val response = request(
            "POST",
            "rest/v1/messages?select=id,body,sender_id,created_at",
            session = session,
            body = body,
            prefer = "return=representation"
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Сервер не вернул созданное сообщение.")
        GatewayResult(value = row.toCloudMessage(session.userId, messageSequence.getAndIncrement()))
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

    fun observeChatMessages(
        session: SupabaseSession,
        chatId: String,
        onIncoming: (MessageUi) -> Unit,
        onStatus: (String) -> Unit = {},
        onReceiptsChanged: () -> Unit = {}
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
                val config = JSONObject()
                    .put("broadcast", JSONObject().put("ack", false).put("self", false))
                    .put("presence", JSONObject().put("enabled", false).put("key", ""))
                    .put("postgres_changes", JSONArray().put(messageFilter).put(receiptFilter))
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
                    if (event != "postgres_changes") return
                    val payload = frame.optJSONObject(4) ?: return
                    val data = payload.optJSONObject("data") ?: payload
                    val table = data.optString("table", payload.optString("table"))
                    if (table == "message_receipts") {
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
    val displayText = body?.takeIf { it.isNotBlank() } ?: when (type) {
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
    return MessageUi(
        id = runCatching { java.util.UUID.fromString(optString("id")).mostSignificantBits }
            .getOrElse { fallbackId },
        text = displayText,
        time = formatCloudTime(created),
        isMine = senderId == currentUserId,
        read = deliveryStatus == DeliveryStatus.READ,
        deliveryStatus = deliveryStatus,
        messageType = type,
        attachment = attachment
    )
}
