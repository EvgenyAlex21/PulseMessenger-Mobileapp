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


suspend fun SupabaseGateway.createGroupCallRoom(session: SupabaseSession, chatId: String): GatewayResult<GroupRoomCreated> = withContext(Dispatchers.IO) {
    val response = request("POST", "functions/v1/start-group-call", session = session, body = JSONObject().put("chat_id", chatId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val room = runCatching { JSONObject(response.second).getJSONObject("room") }.getOrNull()
        ?: return@withContext GatewayResult(error = "Сервер не вернул комнату конференции.")
    GatewayResult(value = GroupRoomCreated(room.optString("id"), room.optString("livekit_room")))
}


suspend fun SupabaseGateway.fetchGroupCallToken(session: SupabaseSession, roomId: String): GatewayResult<GroupRoomToken> = withContext(Dispatchers.IO) {
    val response = request("POST", "functions/v1/livekit-token", session = session, body = JSONObject().put("room_id", roomId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val json = runCatching { JSONObject(response.second) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Сервер вернул некорректный токен конференции.")
    val token = json.optString("token")
    val url = json.optString("server_url")
    val name = json.optString("room_name")
    if (token.isBlank() || url.isBlank() || name.isBlank()) return@withContext GatewayResult(error = "Не получены параметры LiveKit.")
    GatewayResult(value = GroupRoomToken(json.optString("room_id", roomId), token, url, name, json.optLong("expires_in", 600)))
}


suspend fun SupabaseGateway.manageGroupCall(
    session: SupabaseSession,
    roomId: String,
    action: String = "list",
    targetUserId: String? = null
): GatewayResult<GroupCallManagementData> = withContext(Dispatchers.IO) {
    if (action !in setOf("list", "mute", "remove", "promote_moderator", "demote_moderator")) {
        return@withContext GatewayResult(error = "Недопустимое действие модерации конференции.")
    }
    val body = JSONObject().put("room_id", roomId).put("action", action)
    targetUserId?.let { body.put("target_user_id", it) }
    val response = request("POST", "functions/v1/manage-group-call", session = session, body = body)
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val json = runCatching { JSONObject(response.second) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Сервер вернул некорректный список участников.")
    val rows = json.optJSONArray("participants") ?: JSONArray()
    val participants = (0 until rows.length()).mapNotNull { index ->
        val row = rows.optJSONObject(index) ?: return@mapNotNull null
        val id = row.optString("user_id")
        if (id.isBlank()) return@mapNotNull null
        GroupCallParticipantAdmin(
            userId = id,
            displayName = row.optString("display_name", "Участник"),
            role = row.optString("role", "participant"),
            microphoneMuted = row.optBoolean("microphone_muted", true)
        )
    }
    GatewayResult(value = GroupCallManagementData(json.optBoolean("can_manage"), json.optBoolean("can_promote"), participants))
}


suspend fun SupabaseGateway.heartbeatGroupCall(session: SupabaseSession, roomId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!roomId.matches(Regex("^[0-9a-fA-F-]{36}$"))) return@withContext GatewayResult(error = "Некорректная конференция.")
    val response = request("POST", "rest/v1/rpc/pulse_group_call_heartbeat", session = session, body = JSONObject().put("p_room_id", roomId))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
    else if (response.second.trim() == "true") GatewayResult(value = Unit)
    else GatewayResult(error = "Участие в конференции завершено или недоступно.")
}


suspend fun SupabaseGateway.leaveGroupCall(session: SupabaseSession, roomId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "functions/v1/manage-group-call", session = session,
        body = JSONObject().put("room_id", roomId).put("action", "leave"))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    GatewayResult(value = true)
}

/** Sends aggregate WebRTC quality metrics only; no media payload, address, SDP or codec data. */

suspend fun SupabaseGateway.recordCallQualitySample(
    session: SupabaseSession,
    callId: String,
    sample: WebRtcQualitySnapshot
): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (sample.transport !in setOf("p2p", "turn") || sample.connectionState !in setOf("new", "connecting", "connected", "disconnected", "failed", "closed")) {
        return@withContext GatewayResult(error = "Некорректные данные качества звонка.")
    }
    val body = JSONObject()
        .put("call_id", callId)
        .put("user_id", session.userId)
        .put("transport", sample.transport)
        .put("connection_state", sample.connectionState)
        .put("rtt_ms", sample.rttMs ?: JSONObject.NULL)
        .put("jitter_ms", sample.jitterMs ?: JSONObject.NULL)
        .put("packet_loss_pct", sample.packetLossPercent ?: JSONObject.NULL)
        .put("bitrate_kbps", sample.bitrateKbps ?: JSONObject.NULL)
        .put("video_fps", sample.videoFps ?: JSONObject.NULL)
        .put("network_type", "unknown")
    val response = request("POST", "rest/v1/call_quality_samples", session = session, body = body, prefer = "return=minimal")
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
}

/** Persists aggregate LiveKit SFU quality metrics for an authenticated room participant. */

suspend fun SupabaseGateway.recordGroupCallQualitySample(
    session: SupabaseSession,
    roomId: String,
    rttMs: Int?,
    jitterMs: Int?,
    packetLossPercent: Double?,
    connectionState: String,
    bitrateKbps: Int? = null,
    videoFps: Double? = null
): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!roomId.matches(Regex("[0-9a-fA-F-]{36}")) ||
        connectionState !in setOf("new", "connecting", "connected", "disconnected", "failed", "closed") ||
        rttMs?.let { it !in 0..60_000 } == true ||
        jitterMs?.let { it !in 0..10_000 } == true ||
        packetLossPercent?.let { !it.isFinite() || it !in 0.0..100.0 } == true ||
        bitrateKbps?.let { it !in 0..100_000 } == true ||
        videoFps?.let { !it.isFinite() || it !in 0.0..240.0 } == true) {
        return@withContext GatewayResult(error = "Некорректные данные качества группового звонка.")
    }
    val body = JSONObject()
        .put("room_id", roomId)
        .put("user_id", session.userId)
        .put("transport", "livekit")
        .put("connection_state", connectionState)
        .put("rtt_ms", rttMs ?: JSONObject.NULL)
        .put("jitter_ms", jitterMs ?: JSONObject.NULL)
        .put("packet_loss_pct", packetLossPercent ?: JSONObject.NULL)
        .put("bitrate_kbps", bitrateKbps ?: JSONObject.NULL)
        .put("video_fps", videoFps ?: JSONObject.NULL)
    val response = request("POST", "rest/v1/group_call_quality_samples", session = session, body = body, prefer = "return=minimal")
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
}


suspend fun SupabaseGateway.fetchTurnCredentials(session: SupabaseSession): GatewayResult<TurnCredentials> = withContext(Dispatchers.IO) {
    val response = request("POST", "functions/v1/turn-credentials", session = session, body = JSONObject())
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val json = runCatching { JSONObject(response.second) }.getOrNull()
        ?: return@withContext GatewayResult(error = "TURN-сервис вернул некорректный ответ.")
    val urlsJson = json.optJSONArray("urls") ?: JSONArray()
    val urls = buildList {
        for (i in 0 until urlsJson.length()) {
            val url = urlsJson.optString(i).trim()
            if (url.startsWith("turn:") || url.startsWith("turns:")) add(url)
        }
    }.distinct()
    val username = json.optString("username")
    val credential = json.optString("credential")
    val ttl = json.optLong("ttl", 3600L).coerceIn(300L, 86400L)
    if (urls.isEmpty() || username.isBlank() || credential.isBlank()) {
        return@withContext GatewayResult(error = "TURN-сервис не выдал временные учётные данные.")
    }
    GatewayResult(value = TurnCredentials(urls, username, credential, ttl))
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


suspend fun SupabaseGateway.loadCallHistory(session: SupabaseSession): GatewayResult<List<CallHistoryItem>> = withContext(Dispatchers.IO) {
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


suspend fun SupabaseGateway.createCallSession(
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


suspend fun SupabaseGateway.findIncomingCall(session: SupabaseSession, requestedCallId: String? = null): GatewayResult<CallSessionData?> = withContext(Dispatchers.IO) {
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


suspend fun SupabaseGateway.getCallSession(session: SupabaseSession, callId: String): GatewayResult<CallSessionData> = withContext(Dispatchers.IO) {
    val response = request(
        "GET", "rest/v1/call_sessions?select=id,caller_id,callee_id,call_type,status,offer_sdp,answer_sdp" +
            "&id=eq.${enc(callId)}&limit=1", session = session
    )
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Вызов не найден или уже недоступен.")
    GatewayResult(value = row.toCallSessionData())
}


suspend fun SupabaseGateway.heartbeatCallSession(session: SupabaseSession, callId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!callId.matches(Regex("^[0-9a-fA-F-]{36}$"))) return@withContext GatewayResult(error = "Некорректный вызов.")
    val response = request("POST", "rest/v1/rpc/pulse_call_heartbeat", session = session, body = JSONObject().put("p_call_id", callId))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
    else if (response.second.trim() == "true") GatewayResult(value = Unit)
    else GatewayResult(error = "Сеанс звонка завершён или потерял участника.")
}


suspend fun SupabaseGateway.updateCallSession(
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


suspend fun SupabaseGateway.sendCallIceCandidate(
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

/** Sends an authenticated renegotiation event used only for ICE recovery after a network change. */

suspend fun SupabaseGateway.sendCallNegotiationEvent(
    session: SupabaseSession,
    callId: String,
    targetId: String,
    eventType: String,
    negotiationId: String,
    sdp: String? = null
): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (eventType !in setOf("restart_request", "relay_restart_request", "offer", "answer")) return@withContext GatewayResult(error = "Недопустимый сигнал звонка.")
    if ((eventType == "offer" || eventType == "answer") && sdp.isNullOrBlank()) return@withContext GatewayResult(error = "Пустое SDP-предложение.")
    val body = JSONObject().put("call_id", callId).put("sender_id", session.userId)
        .put("target_id", targetId).put("event_type", eventType).put("negotiation_id", negotiationId)
    if (sdp != null) body.put("sdp", sdp)
    val response = request("POST", "rest/v1/call_signaling_events", session = session, body = body, prefer = "return=minimal")
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
}

/** Fetches only events addressed to the signed-in participant. */

suspend fun SupabaseGateway.loadCallNegotiationEvents(
    session: SupabaseSession,
    callId: String,
    afterId: Long
): GatewayResult<List<CallNegotiationEvent>> = withContext(Dispatchers.IO) {
    val response = request(
        "GET", "rest/v1/call_signaling_events?select=id,sender_id,event_type,negotiation_id,sdp" +
            "&call_id=eq.${enc(callId)}&target_id=eq.${enc(session.userId)}&id=gt.$afterId&order=id.asc&limit=100",
        session = session
    )
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Сервер вернул некорректные сигналы звонка.")
    GatewayResult(value = (0 until rows.length()).mapNotNull { index ->
        val row = rows.optJSONObject(index) ?: return@mapNotNull null
        CallNegotiationEvent(
            row.optLong("id"), row.optString("sender_id"), row.optString("event_type"),
            row.optString("negotiation_id"), row.optString("sdp").takeIf { it.isNotBlank() && it != "null" }
        )
    })
}


suspend fun SupabaseGateway.loadCallIceCandidates(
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


fun SupabaseGateway.observeChatMessages(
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
                // Realtime postgres_changes contains only the inserted row, not PostgREST relations.
                // Fetch the keyboard via a membership-checked RPC only for bot-authored messages.
                val messageId = record.optString("id")
                if (!record.isNull("bot_id") && messageId.matches(Regex("[0-9a-fA-F-]{36}"))) {
                    val markupResponse = request("POST", "rest/v1/rpc/pulse_get_message_bot_markup", session = session, body = JSONObject().put("p_message_id", messageId))
                    if (markupResponse.first in 200..299) {
                        val markup = runCatching { JSONObject(markupResponse.second) }.getOrNull()
                        if (markup != null && markup.length() > 0) record.put("pulse_bot_message_markup", JSONArray().put(JSONObject().put("reply_markup", markup)))
                    }
                }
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


fun SupabaseGateway.sendTyping(socket: WebSocket?, chatId: String, userId: String, typing: Boolean) {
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

