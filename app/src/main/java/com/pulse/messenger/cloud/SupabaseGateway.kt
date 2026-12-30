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


/** Supabase REST/Auth client. The publishable/anon key is public; never put service_role here. */
class SupabaseGateway(
    internal val projectUrl: String,
    internal val publishableKey: String
) {
    internal val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()
    internal val mediaUploadClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.MINUTES)
        .writeTimeout(3, TimeUnit.MINUTES)
        .callTimeout(5, TimeUnit.MINUTES)
        .build()
    internal val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    internal val messageSequence = AtomicLong(1)
    internal val typingSequence = AtomicLong(1000)

    internal companion object {
        const val TUS_THRESHOLD_BYTES = 6 * 1024 * 1024
        const val TUS_CHUNK_BYTES = 6 * 1024 * 1024L
        const val MAX_WEBAUTHN_FIELD_LENGTH = 131072
        const val MAX_WEBAUTHN_CREDENTIAL_JSON_LENGTH = 262144
    }

    val isConfigured: Boolean
        get() = SupabaseConfigPolicy.isValidProjectUrl(projectUrl) &&
            SupabaseConfigPolicy.isValidPublishableKey(publishableKey, legacyPublishableKeyRole())

    private fun legacyPublishableKeyRole(): String? = runCatching {
        val payload = publishableKey.trim().split('.').getOrNull(1) ?: return null
        val decoded = Base64.decode(payload, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        JSONObject(String(decoded, Charsets.UTF_8)).optString("role").takeIf { it.isNotBlank() }
    }.getOrNull()
























    internal fun hasValidRegistrationOptions(options: JSONObject): Boolean {
        val challenge = options.optString("challenge")
        val rp = options.optJSONObject("rp") ?: return false
        val user = options.optJSONObject("user") ?: return false
        val params = options.optJSONArray("pubKeyCredParams") ?: return false
        return challenge.isNotBlank() && challenge.length <= MAX_WEBAUTHN_FIELD_LENGTH &&
            PasskeyInputPolicy.isValidRpId(rp.optString("id")) &&
            user.optString("id").isNotBlank() && user.optString("id").length <= 1024 &&
            params.length() > 0 && (0 until params.length()).any { index ->
                val item = params.optJSONObject(index)
                item?.optString("type") == "public-key" && item.optInt("alg", Int.MIN_VALUE) != Int.MIN_VALUE
            }
    }

    internal fun hasValidAuthenticationOptions(options: JSONObject): Boolean {
        val challenge = options.optString("challenge")
        val rpId = options.optString("rpId")
        val allowCredentials = options.optJSONArray("allowCredentials")
        val allowCredentialsValid = allowCredentials == null ||
            (allowCredentials.length() <= 256 && (0 until allowCredentials.length()).all { index ->
                val descriptor = allowCredentials.optJSONObject(index)
                descriptor?.optString("type") == "public-key" && descriptor.optString("id").isNotBlank()
            })
        return challenge.isNotBlank() && challenge.length <= MAX_WEBAUTHN_FIELD_LENGTH &&
            PasskeyInputPolicy.isValidRpId(rpId) && allowCredentialsValid
    }

    /** Validates the minimum required WebAuthn response fields before sending the signed payload. */
    internal fun parsePasskeyCredential(raw: String, registration: Boolean): JSONObject? {
        if (raw.isBlank() || raw.length > MAX_WEBAUTHN_CREDENTIAL_JSON_LENGTH) return null
        return runCatching {
            val credential = JSONObject(raw)
            val id = credential.optString("id")
            val rawId = credential.optString("rawId")
            val type = credential.optString("type")
            val response = credential.optJSONObject("response") ?: throw IllegalArgumentException("Missing response")
            val clientData = response.optString("clientDataJSON")
            val requiredResponseField = if (registration) "attestationObject" else "authenticatorData"
            val signedPayload = response.optString(requiredResponseField)
            require(id.isNotBlank() && id.length <= 8192 && rawId.isNotBlank() && rawId.length <= 16384)
            require(type == "public-key" && clientData.isNotBlank() && clientData.length <= MAX_WEBAUTHN_FIELD_LENGTH)
            require(signedPayload.isNotBlank() && signedPayload.length <= MAX_WEBAUTHN_FIELD_LENGTH)
            require(clientData.none(Char::isWhitespace) && signedPayload.none(Char::isWhitespace))
            if (!registration) {
                val signature = response.optString("signature")
                require(signature.isNotBlank() && signature.length <= MAX_WEBAUTHN_FIELD_LENGTH && signature.none(Char::isWhitespace))
            }
            credential
        }.getOrNull()
    }

    internal fun passkeyErrorMessage(raw: String): String {
        val code = runCatching {
            val json = JSONObject(raw)
            json.optString("code").ifBlank {
                json.optString("error_code").ifBlank { json.optString("error") }
            }.lowercase(Locale.ROOT)
        }.getOrDefault("")
        return when (code) {
            "passkey_disabled", "passkeys_disabled", "passkey_not_enabled" -> "В Supabase не включена авторизация по Passkeys. Включите её в настройках Authentication → Passkeys."
            "webauthn_challenge_expired", "challenge_expired", "webauthn_challenge_not_found" -> "Срок действия запроса Passkey истёк. Повторите попытку."
            "webauthn_verification_failed", "passkey_verification_failed", "invalid_webauthn_credential" -> "Supabase не смог проверить Passkey. Проверьте домен, origin и настройки Credential Manager."
            "webauthn_credential_exists", "passkey_already_exists" -> "Этот ключ доступа уже зарегистрирован в аккаунте."
            "webauthn_credential_not_found", "passkey_not_found" -> "Ключ доступа больше не зарегистрирован в аккаунте. Обновите список."
            "too_many_passkeys", "passkey_limit_reached" -> "Достигнут лимит Passkeys для этого аккаунта."
            "email_not_confirmed" -> "Сначала подтвердите адрес электронной почты аккаунта."
            "phone_not_confirmed" -> "Сначала подтвердите номер телефона аккаунта."
            else -> errorMessage(raw)
        }
    }




    /**
     * Enroll this app installation with a proof-of-possession key held by Android Keystore.
     * This authenticates the installation for device management only; it is not an MLS identity.
     */








    // ---------------------------------------------------------------------
    // 4.3 Linked devices. A new device must be enrolled and approved by a
    // signature from the old installation's Android Keystore proof key.
    // ---------------------------------------------------------------------














    // ---------------------------------------------------------------------
    // 4.4 Bot platform. Secret returned only by create; later list calls
    // expose only a short prefix. Bot runtime uses a dedicated Edge Function.
    // ---------------------------------------------------------------------

















    // ---------------------------------------------------------------------
    // 4.5 Mini Apps. Grants are short-lived and scoped; app WebView never
    // receives the full Supabase JWT pair.
    // ---------------------------------------------------------------------









    // ---------------------------------------------------------------------
    // 4.6 Communities: aggregate multiple existing groups/channels.
    // ---------------------------------------------------------------------

















    // ---------------------------------------------------------------------
    // 4.7 Live location. API stores only the latest point and a fixed expiry.
    // ---------------------------------------------------------------------


































































    internal fun recentGlobalSearchKey(query: String): String = MessageDigest.getInstance("SHA-256")
        .digest(query.trim().lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    /** Upserts a recent query, keeping one cloud row per normalized query. */






    /**
     * Searches Pulse with optional message filters. Calendar dates are converted
     * from the device timezone to ISO-8601 boundaries before the Supabase RPC.
     */

    internal fun parseSearchOperators(raw: String): ParsedSearchOperators {
        val operator = Regex("""(?i)(?:^|\s)(from|after|before|type|in):(?:"([^"]+)"|'([^']+)'|([^\s]+))""")
        var author: String? = null
        var after: String? = null
        var before: String? = null
        var type: String? = null
        var chat: String? = null
        val cleaned = StringBuilder(raw)
        operator.findAll(raw).toList().asReversed().forEach { match ->
            val key = match.groupValues[1].lowercase(Locale.ROOT)
            val value = (match.groups[2]?.value ?: match.groups[3]?.value ?: match.groups[4]?.value ?: "").trim()
            var consume = value.isNotEmpty()
            if (consume) when (key) {
                "from" -> author = value
                "after" -> after = value
                "before" -> before = value
                "in" -> chat = value
                "type" -> {
                    val normalized = when (value.lowercase(Locale.ROOT)) {
                        "photo" -> "image"
                        "voice-message" -> "voice"
                        else -> value.lowercase(Locale.ROOT)
                    }
                    if (normalized in setOf("text", "image", "video", "audio", "file", "voice", "album", "system")) type = normalized
                    else consume = false
                }
            }
            if (consume) cleaned.replace(match.range.first, match.range.last + 1, " ")
        }
        return ParsedSearchOperators(cleaned.toString().replace(Regex("\\s+"), " ").trim(), author, after, before, type, chat)
    }

    internal fun localDateBoundary(date: String, endOfDay: Boolean): String? {
        val parser = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
        val parsePosition = ParsePosition(0)
        val parsed = parser.parse(date, parsePosition)
            ?.takeIf { parsePosition.index == date.length } ?: return null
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

    /** Applies a durable, idempotent chat/group operation with optimistic revision checking. */












    /**
     * Enqueues an already MLS-encrypted application message. This API deliberately has no
     * plaintext parameter: scheduling is unavailable until the caller has a valid MLS envelope.
     * The server revalidates the device and epoch again at delivery time.
     */






    /**
     * Streams View-once bytes through the authenticated Edge Function. Unlike a signed Storage
     * URL, this does not create a reusable bearer URL that remains valid after the viewing lease.
     */


















    internal fun ByteArray?.orEmptyBytes():ByteArray = this ?: ByteArray(0)













    /**
     * Searches message bodies across the full accessible history of one chat.
     * Results are bounded to keep the response and UI work predictable.
     */

    /**
     * Loads one message by its server id. Used when a reply points to a message
     * outside the currently loaded history window.
     */



    internal suspend fun loadMessagePage(
        session: SupabaseSession,
        chatId: String,
        beforeCreatedAt: String?,
        beforeMessageId: String?,
        pageSize: Int
    ): GatewayResult<List<MessageUi>> = withContext(Dispatchers.IO) {
        val e2eState = isE2EChatActive(session, chatId)
        if (e2eState.error != null) return@withContext GatewayResult(error = e2eState.error, statusCode = e2eState.statusCode)
        if (e2eState.value == true) return@withContext GatewayResult(error = "История этого чата защищена E2E. Установите совместимую версию Pulse с проверенным MLS-клиентом.", statusCode = 409)
        val cursorFilter = when {
            beforeCreatedAt.isNullOrBlank() -> ""
            !beforeMessageId.isNullOrBlank() -> "&or=(created_at.lt.${enc(beforeCreatedAt)},and(created_at.eq.${enc(beforeCreatedAt)},id.lt.${enc(beforeMessageId)}))"
            else -> "&created_at=lt.${enc(beforeCreatedAt)}"
        }
        val response = request(
            "GET",
            "rest/v1/messages?select=id,body,sender_id,created_at,message_type,reply_to,edited_at,deleted_at,client_message_id,topic_id,thread_root_id,view_once,revision,expires_at,archived_sender_name,archived_reactions,is_archive_import,message_attachments(id,storage_path,file_name,mime_type,size_bytes),message_receipts(user_id,delivered_at,read_at),message_reactions(user_id,reaction),pinned_messages(id),message_locations(latitude,longitude,accuracy_m,label),pulse_bot_message_markup(reply_markup)&chat_id=eq.${enc(chatId)}$cursorFilter&order=created_at.desc,id.desc&limit=$pageSize",
            session = session
        )
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
        val array = runCatching { JSONArray(response.second) }.getOrElse {
            return@withContext GatewayResult(error = "Не удалось разобрать историю сообщений.")
        }
        val newestFirst = (0 until array.length()).mapNotNull { i ->
            array.optJSONObject(i)?.toCloudMessage(session.userId, messageSequence.getAndIncrement())
        }
        val messages = newestFirst.asReversed()
        val previews = messages.associateBy { it.serverId }.toMutableMap()
        val missingReplyIds = messages.mapNotNull { it.replyToServerId }
            .filterNot { it in previews }
            .distinct()
        if (missingReplyIds.isNotEmpty()) {
            // Resolve quoted messages outside the current 50-message page.
            // Keep the lookup scoped to this chat; RLS remains authoritative.
            val idsFilter = missingReplyIds.joinToString(",") { enc(it) }
            val parentResponse = request(
                "GET",
                "rest/v1/messages?select=id,body,sender_id,created_at,message_type,reply_to,edited_at,deleted_at,client_message_id,topic_id,thread_root_id,view_once,revision,expires_at,archived_sender_name,archived_reactions,is_archive_import,message_attachments(id,storage_path,file_name,mime_type,size_bytes)&chat_id=eq.${enc(chatId)}&id=in.($idsFilter)",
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






    internal suspend fun activeE2EChatIds(
        session: SupabaseSession,
        candidateChatIds: Set<String>
    ): GatewayResult<Set<String>> {
        // Query only IDs the current UI operation can expose. This avoids an arbitrary global
        // max_rows cap and keeps the security check bounded even for large accounts.
        val ids = candidateChatIds.filter { it.matches(Regex("[0-9a-fA-F-]{36}")) }.distinct()
        if (ids.isEmpty()) return GatewayResult(value = emptySet())
        val active = linkedSetOf<String>()
        for (batch in ids.chunked(100)) {
            val filter = batch.joinToString(",") { enc(it) }
            val response = request(
                "GET", "rest/v1/pulse_e2e_conversations?select=chat_id&chat_id=in.($filter)&state=eq.active&limit=${batch.size}",
                session = session
            )
            if (response.first in 200..299) {
                val rows = runCatching { JSONArray(response.second) }.getOrNull()
                    ?: return GatewayResult(error = "Не удалось проверить защищённые E2E-чаты.")
                for (index in 0 until rows.length()) {
                    rows.optJSONObject(index)?.optString("chat_id")
                        ?.takeIf { it.isNotBlank() && it != "null" }?.let(active::add)
                }
                continue
            }
            // A missing relation means the additive migration has not been applied; no active row
            // can exist in this database yet. Any other error must fail closed for plaintext reads.
            val detail = response.second.lowercase()
            if (response.first == 404 && ("pulse_e2e_conversations" in detail || "schema cache" in detail)) {
                return GatewayResult(value = emptySet())
            }
            return GatewayResult(error = "Не удалось безопасно проверить режим E2E чатов: ${errorMessage(response.second)}", statusCode = response.first)
        }
        return GatewayResult(value = active)
    }

    /** Refuse legacy plaintext message mutations unless the chat is known to be non-E2E. */
    internal suspend fun guardPlaintextMessageMutation(
        session: SupabaseSession,
        chatId: String
    ): GatewayResult<Unit> {
        val state = isE2EChatActive(session, chatId)
        if (state.error != null) return GatewayResult(error = state.error, statusCode = state.statusCode)
        if (state.value == true) return GatewayResult(
            error = "Операция заблокирована: этот клиент пока не поддерживает MLS-операции для E2E-чата.",
            statusCode = 409
        )
        return GatewayResult(value = Unit)
    }

    /** Resolve the owning chat under RLS before allowing a message-ID-only mutation. */
    internal suspend fun guardMessageMutationById(
        session: SupabaseSession,
        messageServerId: String
    ): GatewayResult<Unit> {
        val lookup = request(
            "GET", "rest/v1/messages?select=chat_id&id=eq.${enc(messageServerId)}&limit=1",
            session = session
        )
        if (lookup.first !in 200..299) {
            return GatewayResult(error = errorMessage(lookup.second), statusCode = lookup.first)
        }
        val row = runCatching { JSONArray(lookup.second).optJSONObject(0) }.getOrNull()
            ?: return GatewayResult(error = "Сообщение недоступно.")
        val chatId = row.optString("chat_id").takeIf { it.isNotBlank() && it != "null" }
            ?: return GatewayResult(error = "Не удалось определить чат сообщения.")
        return guardPlaintextMessageMutation(session, chatId)
    }

    internal suspend fun isE2EChatActive(session: SupabaseSession, chatId: String): GatewayResult<Boolean> {
        val response = request(
            "GET", "rest/v1/pulse_e2e_conversations?select=state&chat_id=eq.${enc(chatId)}&limit=1",
            session = session
        )
        if (response.first in 200..299) {
            val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
            return GatewayResult(value = row?.optString("state") == "active")
        }
        val detail = response.second.lowercase()
        if (response.first == 404 && ("pulse_e2e_conversations" in detail || "schema cache" in detail)) {
            return GatewayResult(value = false)
        }
        return GatewayResult(error = "Не удалось безопасно проверить режим E2E чата: ${errorMessage(response.second)}", statusCode = response.first)
    }










    /**
     * Supabase Storage TUS uploader. It persists the resource URL and confirmed offset
     * through the outbox callback after creation and after each acknowledged chunk.
     * A later WorkManager run HEADs the same resource and continues at server offset.
     */
    internal suspend fun uploadStorageObjectResumable(
        session: SupabaseSession,
        storagePath: String,
        mimeType: String,
        bytes: ByteArray,
        initialUploadUrl: String?,
        onProgress: (suspend (String?, Long) -> Unit)?
    ): GatewayResult<Unit> = withContext(Dispatchers.IO) {
        val endpoint = projectUrl.trimEnd('/') + "/storage/v1/upload/resumable"
        val tusClient = client.newBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.MINUTES)
            .writeTimeout(2, TimeUnit.MINUTES)
            .build()
        fun common(builder: Request.Builder): Request.Builder = builder
            .header("apikey", publishableKey)
            .header("Authorization", "Bearer ${session.accessToken}")
            .header("Tus-Resumable", "1.0.0")
        var resourceUrl = initialUploadUrl
        try {
            if (resourceUrl.isNullOrBlank()) {
                fun b64(value: String) = android.util.Base64.encodeToString(value.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
                val metadata = listOf(
                    "bucketName ${b64("pulse-media")}",
                    "objectName ${b64(storagePath)}",
                    "contentType ${b64(mimeType.ifBlank { "application/octet-stream" })}",
                    "cacheControl ${b64("3600") }"
                ).joinToString(",")
                val create = common(Request.Builder().url(endpoint))
                    .header("Upload-Length", bytes.size.toString())
                    .header("Upload-Metadata", metadata)
                    .header("x-upsert", "true")
                    .post(ByteArray(0).toRequestBody(null))
                    .build()
                tusClient.newCall(create).execute().use { response ->
                    if (response.code != 201) {
                        return@withContext GatewayResult(error = "Storage TUS не создал загрузку (${response.code}): ${response.body?.string().orEmpty().take(240)}")
                    }
                    val location = response.header("Location")
                        ?: return@withContext GatewayResult(error = "Storage TUS не вернул Location.")
                    resourceUrl = endpoint.toHttpUrl().resolve(location)?.toString()
                        ?: return@withContext GatewayResult(error = "Storage TUS вернул некорректный Location.")
                }
                onProgress?.invoke(resourceUrl, 0L)
            }
            val url = resourceUrl ?: return@withContext GatewayResult(error = "Не удалось восстановить URL загрузки.")
            var offset = 0L
            val head = common(Request.Builder().url(url)).head().build()
            tusClient.newCall(head).execute().use { response ->
                if (response.code !in 200..299) {
                    return@withContext GatewayResult(error = "Не удалось восстановить загрузку (HTTP ${response.code}). Создайте новое вложение.")
                }
                offset = response.header("Upload-Offset")?.toLongOrNull() ?: 0L
            }
            if (offset !in 0L..bytes.size.toLong()) return@withContext GatewayResult(error = "Storage вернул некорректное смещение загрузки.")
            val chunkSize = TUS_CHUNK_BYTES
            while (offset < bytes.size) {
                val end = minOf(bytes.size.toLong(), offset + chunkSize).toInt()
                val start = offset.toInt()
                val chunk = bytes.copyOfRange(start, end)
                val patch = common(Request.Builder().url(url))
                    .header("Upload-Offset", offset.toString())
                    .header("Content-Type", "application/offset+octet-stream")
                    .patch(chunk.toRequestBody("application/offset+octet-stream".toMediaType()))
                    .build()
                tusClient.newCall(patch).execute().use { response ->
                    if (response.code != 204) {
                        return@withContext GatewayResult(error = "Загрузка прервана на ${offset / 1024 / 1024} МБ (HTTP ${response.code}). Повторная попытка продолжит с подтверждённого фрагмента.")
                    }
                    offset = response.header("Upload-Offset")?.toLongOrNull() ?: end.toLong()
                }
                onProgress?.invoke(url, offset)
            }
            onProgress?.invoke(null, bytes.size.toLong())
            GatewayResult(value = Unit)
        } catch (error: Exception) {
            // The last acknowledged URL/offset was already committed by onProgress.
            // Leave it untouched so the next worker run can HEAD and resume safely.
            GatewayResult(error = "Ошибка возобновляемой загрузки: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    /** Copies an attachment the current user can access into another chat, preserving the original file type. */






























    internal fun createSocialMediaSignedUrls(
        session: SupabaseSession,
        bucket: String,
        paths: List<String>,
        expiresInSeconds: Int = 900
    ): Map<String, String> {
        if (paths.isEmpty()) return emptyMap()
        val signedUrls = linkedMapOf<String, String>()
        // Keep each Storage request small; the feed may contain up to 400 media objects.
        paths.distinct().chunked(100).forEach { batch ->
            val response = request("POST", "storage/v1/object/sign/$bucket", session = session,
                body = JSONObject().put("expiresIn", expiresInSeconds.coerceIn(60, 86_400)).put("paths", JSONArray(batch)))
            if (response.first !in 200..299) return@forEach
            val array = runCatching { JSONArray(response.second) }.getOrNull() ?: return@forEach
            for (i in 0 until array.length()) {
                val row = array.optJSONObject(i) ?: continue
                if (!row.isNull("error")) continue
                val path = row.optString("path").takeIf { it.isNotBlank() && it != "null" } ?: continue
                val signed = row.optString("signedURL").takeIf { it.isNotBlank() && it != "null" } ?: continue
                val url = when {
                    signed.startsWith("https://") || signed.startsWith("http://") -> signed
                    signed.startsWith("/") -> projectUrl.trimEnd('/') + "/storage/v1" + signed
                    else -> projectUrl.trimEnd('/') + "/storage/v1/" + signed
                }
                signedUrls[path] = url
            }
        }
        return signedUrls
    }









































    internal suspend fun createSignedChannelMediaUrls(session: SupabaseSession, paths: List<String>): GatewayResult<Map<String, String>> = withContext(Dispatchers.IO) {
        if (paths.isEmpty()) return@withContext GatewayResult(value = emptyMap())
        val requestPaths = JSONArray().apply { paths.forEach { put(it) } }
        val response = request("POST", "storage/v1/object/sign/pulse-channel-media", session = session,
            body = JSONObject().put("expiresIn", 900).put("paths", requestPaths))
        if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
        val rows = runCatching { JSONArray(response.second) }.getOrElse { return@withContext GatewayResult(error = "Storage вернул некорректный список ссылок.") }
        val result = mutableMapOf<String, String>()
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: continue
            val path = row.optString("path").takeIf { it.isNotBlank() && it != "null" } ?: continue
            val signedPath = row.optString("signedURL").takeIf { it.isNotBlank() && it != "null" } ?: continue
            val fullUrl = when {
                signedPath.startsWith("https://") -> signedPath
                signedPath.startsWith("/storage/v1/") -> projectUrl.trimEnd('/') + signedPath
                signedPath.startsWith("/") -> projectUrl.trimEnd('/') + "/storage/v1" + signedPath
                else -> projectUrl.trimEnd('/') + "/storage/v1/" + signedPath
            }
            result[path] = fullUrl
        }
        if (result.size != paths.distinct().size) return@withContext GatewayResult(error = "Не удалось получить доступ ко всем медиафайлам канала.")
        GatewayResult(value = result)
    }


    internal fun deleteChannelMediaObjects(session: SupabaseSession, paths: List<String>) {
        paths.forEach { path ->
            val encodedPath = path.split('/').joinToString("/") { enc(it) }
            request("DELETE", "storage/v1/object/pulse-channel-media/$encodedPath", session = session)
        }
    }














































    internal fun JSONObject.toCallSessionData() = CallSessionData(
        id = optString("id"), callerId = optString("caller_id"), calleeId = optString("callee_id"),
        callType = optString("call_type", "audio"), status = optString("status", "ringing"),
        offerSdp = optString("offer_sdp").takeIf { it.isNotBlank() && it != "null" },
        answerSdp = optString("answer_sdp").takeIf { it.isNotBlank() && it != "null" }
    )



    // ---------------------------------------------------------------------
    // Business workspace / commerce / analytics / history import (4.54.0).
    // All privileged operations remain behind authenticated Edge Functions.
    // ---------------------------------------------------------------------




















































    internal fun request(
        method: String,
        path: String,
        session: SupabaseSession? = null,
        body: JSONObject? = null,
        prefer: String? = null,
        accessTokenOverride: String? = null
    ): Pair<Int, String> {
        if (!isConfigured) return 0 to "Supabase не настроен. Заполните SUPABASE_URL и SUPABASE_PUBLISHABLE_KEY в secrets.properties."
        val url = projectUrl.trimEnd('/') + "/" + path.trimStart('/')
        val builder = Request.Builder()
            .url(url)
            .header("apikey", publishableKey)
            .header("Accept", "application/json")
        val bearer = accessTokenOverride ?: session?.accessToken
        if (!bearer.isNullOrBlank()) builder.header("Authorization", "Bearer $bearer")
        if (prefer != null) builder.header("Prefer", prefer)
        val requestBody = body?.toString()?.toRequestBody(jsonMediaType)
        when (method.uppercase(Locale.ROOT)) {
            "POST" -> builder.post(requestBody ?: "{}".toRequestBody(jsonMediaType))
            "PATCH" -> builder.patch(requestBody ?: "{}".toRequestBody(jsonMediaType))
            "PUT" -> builder.put(requestBody ?: "{}".toRequestBody(jsonMediaType))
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

    internal fun parseSession(raw: String): SupabaseSession? = runCatching {
        val json = JSONObject(raw)
        val user = json.getJSONObject("user")
        val access = json.getString("access_token")
        val refresh = json.getString("refresh_token")
        val userId = user.getString("id")
        require(refresh.isNotBlank())
        val claims = jwtClaims(access) ?: throw IllegalArgumentException("Supabase access token is not a JWT.")
        val tokenExpiry = claims.optLong("exp", 0L)
        val responseExpiry = json.optLong("expires_at", tokenExpiry)
        val now = System.currentTimeMillis() / 1000L
        require(AuthSessionTokenPolicy.isConsistent(userId, claims.optString("sub"), tokenExpiry, responseExpiry, now))
        SupabaseSession(
            accessToken = access,
            refreshToken = refresh,
            userId = userId,
            email = user.optString("email"),
            expiresAtEpochSeconds = AuthSessionTokenPolicy.effectiveExpiry(tokenExpiry, responseExpiry),
            sessionId = claims.optString("session_id").takeIf { it.isNotBlank() && it != "null" },
            phone = user.optString("phone").takeIf { it.isNotBlank() && it != "null" }
        )
    }.getOrNull()

    internal fun parseUserAndTokens(rawUser: String, access: String, refresh: String): SupabaseSession? = runCatching {
        val user = JSONObject(rawUser)
        val userId = user.getString("id")
        require(refresh.isNotBlank())
        val claims = jwtClaims(access) ?: throw IllegalArgumentException("Supabase callback access token is not a JWT.")
        val tokenExpiry = claims.optLong("exp", 0L)
        val now = System.currentTimeMillis() / 1000L
        require(AuthSessionTokenPolicy.isConsistent(userId, claims.optString("sub"), tokenExpiry, tokenExpiry, now))
        SupabaseSession(
            accessToken = access,
            refreshToken = refresh,
            userId = userId,
            email = user.optString("email"),
            expiresAtEpochSeconds = tokenExpiry,
            sessionId = claims.optString("session_id").takeIf { it.isNotBlank() && it != "null" },
            phone = user.optString("phone").takeIf { it.isNotBlank() && it != "null" }
        )
    }.getOrNull()

    internal fun jwtClaims(token: String): JSONObject? = runCatching {
        val payload = token.split('.').getOrNull(1) ?: return null
        val decoded = Base64.decode(payload, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        JSONObject(String(decoded, Charsets.UTF_8))
    }.getOrNull()

    internal fun isValidEmail(email: String): Boolean {
        return AuthInputPolicy.isValidEmail(email)
    }

    internal fun errorMessage(raw: String): String = runCatching {
        val json = JSONObject(raw)
        json.optString("msg").ifBlank {
            json.optString("message").ifBlank {
                json.optString("error_description").ifBlank {
                    json.optString("error").ifBlank { raw.take(240) }
                }
            }
        }
    }.getOrDefault(raw.take(240).ifBlank { "Неизвестная ошибка сервера" })

    internal fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

}
