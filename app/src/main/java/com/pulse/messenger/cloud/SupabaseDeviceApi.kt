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


suspend fun SupabaseGateway.enrollDeviceProof(
    context: Context,
    session: SupabaseSession,
    deviceName: String,
    appVersion: String
): GatewayResult<DeviceProofEnrollmentUi> = withContext(Dispatchers.IO) {
    val keyStore = try {
        com.pulse.messenger.security.DeviceProofKeyStore(context)
    } catch (error: Exception) {
        return@withContext GatewayResult(error = error.message ?: "Не удалось открыть хранилище ключа устройства.")
    }
    val deviceId: String
    val publicKey: String
    try {
        publicKey = keyStore.publicKeyBase64Url(session.userId)
        // publicKeyBase64Url may rotate the installation ID after a lost Keystore entry.
        deviceId = keyStore.installationId()
    } catch (error: Exception) {
        return@withContext GatewayResult(error = error.message ?: "Не удалось создать ключ доказательства устройства.")
    }
    val normalizedName = deviceName.trim().take(80).ifBlank { "Android device" }
    val common = JSONObject()
        .put("device_id", deviceId)
        .put("device_name", normalizedName)
        .put("platform", "android")
        .put("app_version", appVersion.take(40))
        .put("proof_public_key", publicKey)
    val challengeResponse = request(
        "POST", "functions/v1/device-enrollment", session = session,
        body = JSONObject(common.toString()).put("action", "issue")
    )
    if (challengeResponse.first !in 200..299) {
        return@withContext GatewayResult(error = errorMessage(challengeResponse.second), statusCode = challengeResponse.first)
    }
    val challenge = runCatching { JSONObject(challengeResponse.second) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Сервер вернул некорректный challenge устройства.")
    val challengeId = challenge.optString("challenge_id")
    val nonce = challenge.optString("nonce")
    if (challengeId.isBlank() || nonce.isBlank()) {
        return@withContext GatewayResult(error = "Сервер не вернул challenge_id/nonce для устройства.")
    }
    val signature = try {
        keyStore.signEnrollment(session.userId, deviceId, challengeId, nonce, publicKey)
    } catch (error: Exception) {
        return@withContext GatewayResult(error = error.message ?: "Не удалось подписать challenge ключом устройства.")
    }
    val completeBody = JSONObject(common.toString())
        .put("action", "complete")
        .put("challenge_id", challengeId)
        .put("signature", signature)
    val completeResponse = request("POST", "functions/v1/device-enrollment", session = session, body = completeBody)
    if (completeResponse.first !in 200..299) {
        return@withContext GatewayResult(error = errorMessage(completeResponse.second), statusCode = completeResponse.first)
    }
    val enrolled = runCatching { JSONObject(completeResponse.second) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Сервер вернул некорректный ответ регистрации устройства.")
    val id = enrolled.optString("device_proof_id")
    val fingerprint = enrolled.optString("proof_key_fingerprint")
    val status = enrolled.optString("status")
    if (id.isBlank() || fingerprint.length != 64 || status != "active") {
        return@withContext GatewayResult(error = "Сервер не подтвердил регистрацию устройства.")
    }
    GatewayResult(value = DeviceProofEnrollmentUi(deviceId, id, fingerprint, status), statusCode = completeResponse.first)
}


suspend fun SupabaseGateway.listDeviceProofs(session: SupabaseSession, currentDeviceId: String): GatewayResult<List<DeviceProofUi>> = withContext(Dispatchers.IO) {
    val response = request(
        "GET",
        "rest/v1/pulse_device_proofs?select=id,device_id,device_name,platform,app_version,proof_key_fingerprint,status,created_at,last_seen_at&user_id=eq.${enc(session.userId)}&order=last_seen_at.desc",
        session = session
    )
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val rows = runCatching { JSONArray(response.second) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Сервер вернул некорректный список доверенных устройств.")
    GatewayResult(value = (0 until rows.length()).mapNotNull { index ->
        val row = rows.optJSONObject(index) ?: return@mapNotNull null
        val id = row.optString("id").takeIf { it.isNotBlank() && it != "null" } ?: return@mapNotNull null
        val deviceId = row.optString("device_id")
        DeviceProofUi(
            id = id,
            deviceId = deviceId,
            deviceName = row.optString("device_name").ifBlank { "Android device" },
            platform = row.optString("platform").ifBlank { "android" },
            appVersion = row.optString("app_version").ifBlank { "unknown" },
            fingerprint = row.optString("proof_key_fingerprint"),
            status = row.optString("status"),
            createdAt = row.optString("created_at"),
            lastSeenAt = row.optString("last_seen_at"),
            isCurrent = deviceId == currentDeviceId
        )
    })
}


suspend fun SupabaseGateway.touchLinkedDevice(session: SupabaseSession, deviceProofId: String): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    if (!deviceProofId.matches(Regex("^[0-9a-fA-F-]{36}$"))) return@withContext GatewayResult(error = "Некорректный идентификатор устройства.")
    val response = request("POST", "rest/v1/rpc/pulse_touch_linked_device", session = session,
        body = JSONObject().put("p_device_proof_id", deviceProofId))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    else GatewayResult(value = response.second.trim() == "true", statusCode = response.first)
}


suspend fun SupabaseGateway.revokeDeviceProof(session: SupabaseSession, deviceProofId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!deviceProofId.matches(Regex("^[0-9a-fA-F-]{36}$"))) return@withContext GatewayResult(error = "Некорректный идентификатор устройства.")
    val response = request("POST", "rest/v1/rpc/pulse_revoke_device_proof", session = session,
        body = JSONObject().put("p_device_proof_id", deviceProofId))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    else if (response.second.trim() != "true") GatewayResult(error = "Устройство уже отозвано или не найдено.", statusCode = response.first)
    else GatewayResult(value = Unit, statusCode = response.first)
}


suspend fun SupabaseGateway.registerAuthSessionDevice(session: SupabaseSession, deviceName: String, appVersion: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (session.sessionId.isNullOrBlank()) return@withContext GatewayResult(error = "JWT не содержит session_id. Повторно войдите в аккаунт после обновления приложения.")
    val response = request("POST", "rest/v1/rpc/pulse_register_auth_session_device", session = session,
        body = JSONObject().put("p_device_name", deviceName.take(120)).put("p_platform", "android").put("p_app_version", appVersion.take(40)))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    else GatewayResult(value = Unit)
}


suspend fun SupabaseGateway.listAuthSessions(session: SupabaseSession): GatewayResult<List<AuthSessionUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_list_auth_sessions", session = session, body = JSONObject())
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val rows = runCatching { JSONArray(response.second) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Сервер вернул некорректный список устройств.")
    GatewayResult(value = (0 until rows.length()).mapNotNull { index ->
        val row = rows.optJSONObject(index) ?: return@mapNotNull null
        val id = row.optString("session_id").takeIf { it.isNotBlank() && it != "null" } ?: return@mapNotNull null
        AuthSessionUi(
            sessionId = id,
            deviceName = row.optString("device_name").takeIf { it.isNotBlank() && it != "null" } ?: "Неизвестное устройство",
            platform = row.optString("platform").takeIf { it.isNotBlank() && it != "null" } ?: "unknown",
            appVersion = row.optString("app_version").takeIf { it.isNotBlank() && it != "null" },
            createdAt = row.optString("created_at"),
            lastSeenAt = row.optString("last_seen_at"),
            isCurrent = row.optBoolean("is_current", false)
        )
    })
}


suspend fun SupabaseGateway.revokeOtherAuthSessions(session: SupabaseSession): GatewayResult<Int> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_revoke_other_auth_sessions", session = session, body = JSONObject())
    if (response.first !in 200..299) {
        GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    } else {
        val count = response.second.trim().toIntOrNull()
            ?: return@withContext GatewayResult(error = "Сервер вернул некорректный результат завершения сеансов.", statusCode = response.first)
        GatewayResult(value = count, statusCode = response.first)
    }
}


suspend fun SupabaseGateway.revokeAuthSession(session: SupabaseSession, targetSessionId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (targetSessionId.isBlank() || targetSessionId == session.sessionId) {
        return@withContext GatewayResult(error = "Нельзя завершить текущую сессию этим действием.")
    }
    val response = request("POST", "rest/v1/rpc/pulse_revoke_auth_session", session = session,
        body = JSONObject().put("p_session_id", targetSessionId))
    if (response.first !in 200..299) {
        GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    } else if (response.second.trim() != "true") {
        GatewayResult(error = "Сеанс уже завершён или не найден.", statusCode = response.first)
    } else {
        GatewayResult(value = Unit, statusCode = response.first)
    }
}


suspend fun SupabaseGateway.createDevicePairing(session: SupabaseSession, sourceDeviceProofId: String): GatewayResult<DevicePairingUi> = withContext(Dispatchers.IO) {
    if (!sourceDeviceProofId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Сначала подтвердите это устройство.")
    val response = request("POST", "rest/v1/rpc/pulse_create_device_pairing", session = session,
        body = JSONObject().put("p_source_device_proof_id", sourceDeviceProofId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val json = runCatching { JSONObject(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный ответ создания QR-привязки.")
    val value = DevicePairingUi(json.optString("pairing_id"), json.optString("pair_secret"), json.optString("approval_nonce"), json.optString("expires_at"))
    if (!value.pairingId.matches(Regex("[0-9a-fA-F-]{36}")) || value.pairSecret.length != 64 || value.approvalNonce.length < 32) GatewayResult(error = "Сервер не выдал безопасный код привязки.") else GatewayResult(value = value)
}


suspend fun SupabaseGateway.requestDevicePairing(session: SupabaseSession, qrPayload: String, targetDeviceProofId: String, deviceLabel: String): GatewayResult<String> = withContext(Dispatchers.IO) {
    val uri = runCatching { android.net.Uri.parse(qrPayload.trim()) }.getOrNull()
    if (uri?.scheme != "pulse" || uri.host != "link") return@withContext GatewayResult(error = "Это не QR-код привязки Pulse.")
    val pairingId = uri.getQueryParameter("pairing_id").orEmpty()
    val secret = uri.getQueryParameter("pair_secret").orEmpty()
    if (!pairingId.matches(Regex("[0-9a-fA-F-]{36}")) || !secret.matches(Regex("[0-9a-f]{64}")) || !targetDeviceProofId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "QR-код привязки повреждён или имеет неверный формат.")
    val response = request("POST", "rest/v1/rpc/pulse_request_device_pairing", session = session,
        body = JSONObject().put("p_pairing_id", pairingId).put("p_pair_secret", secret)
            .put("p_target_device_proof_id", targetDeviceProofId).put("p_device_label", deviceLabel.take(100)))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val id = runCatching { JSONObject(response.second).optString("request_id") }.getOrNull().orEmpty()
    if (!id.matches(Regex("[0-9a-fA-F-]{36}"))) GatewayResult(error = "Сервер не подтвердил запрос привязки.") else GatewayResult(value = id)
}


suspend fun SupabaseGateway.listDevicePairingRequests(session: SupabaseSession, sourceDeviceProofId: String): GatewayResult<List<DevicePairingRequestUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_list_device_pairing_requests", session = session,
        body = JSONObject().put("p_source_device_proof_id", sourceDeviceProofId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный список запросов привязки.")
    GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row ->
        DevicePairingRequestUi(row.optString("request_id"), row.optString("pairing_id"), row.optString("target_device_proof_id"),
            row.optString("device_name"), row.optString("platform"), row.optString("app_version"), row.optString("fingerprint"), row.optString("approval_nonce"), row.optString("created_at"))
    } })
}


suspend fun SupabaseGateway.rejectDevicePairing(session: SupabaseSession, sourceDeviceProofId: String, requestId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!sourceDeviceProofId.matches(Regex("[0-9a-fA-F-]{36}")) || !requestId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный запрос привязки.")
    val response = request("POST", "rest/v1/rpc/pulse_reject_device_pairing_request", session = session,
        body = JSONObject().put("p_source_device_proof_id", sourceDeviceProofId).put("p_request_id", requestId))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
    else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Запрос уже обработан или истёк.")
}


suspend fun SupabaseGateway.approveDevicePairing(context: Context, session: SupabaseSession, sourceDeviceProofId: String, pairRequest: DevicePairingRequestUi): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!pairRequest.pairingId.matches(Regex("[0-9a-fA-F-]{36}")) || !pairRequest.requestId.matches(Regex("[0-9a-fA-F-]{36}")) ||
        !pairRequest.targetDeviceProofId.matches(Regex("[0-9a-fA-F-]{36}")) || pairRequest.approvalNonce.length !in 32..128) return@withContext GatewayResult(error = "Неверные данные запроса привязки.")
    val payload = listOf("PULSE-LINK-DEVICE-APPROVAL-v1", session.userId, pairRequest.pairingId, pairRequest.requestId, pairRequest.targetDeviceProofId, pairRequest.approvalNonce).joinToString("\n")
    val signature = try { com.pulse.messenger.security.DeviceProofKeyStore(context).signPayload(session.userId, payload) }
        catch (e: Exception) { return@withContext GatewayResult(error = e.message ?: "Не удалось подписать подтверждение старым устройством.") }
    val response = request("POST", "functions/v1/linked-device", session = session,
        body = JSONObject().put("action", "approve").put("source_device_proof_id", sourceDeviceProofId)
            .put("pairing_id", pairRequest.pairingId).put("request_id", pairRequest.requestId).put("signature", signature))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    else if (runCatching { JSONObject(response.second).optBoolean("approved") }.getOrDefault(false)) GatewayResult(value = Unit)
    else GatewayResult(error = "Сервер не подтвердил привязку нового устройства.")
}


suspend fun SupabaseGateway.devicePairingStatus(session: SupabaseSession, pairingId: String, targetDeviceProofId: String): GatewayResult<String> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_device_pairing_status", session = session,
        body = JSONObject().put("p_pairing_id", pairingId).put("p_target_device_proof_id", targetDeviceProofId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val status = runCatching { JSONObject(response.second).optString("status") }.getOrNull()
    if (status !in setOf("pending", "approved", "rejected", "expired")) GatewayResult(error = "Неизвестное состояние привязки.") else GatewayResult(value = status!!)
}


suspend fun SupabaseGateway.listLinkedDevices(session: SupabaseSession): GatewayResult<List<LinkedDeviceUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_list_linked_devices", session = session, body = JSONObject())
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный список связанных устройств.")
    GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> LinkedDeviceUi(
        row.optString("id"), row.optString("device_proof_id"), row.optString("device_name"), row.optString("platform"), row.optString("app_version"),
        row.optString("fingerprint"), row.optString("linked_at"), row.optString("last_seen_at"), row.optBoolean("is_current"), row.optString("status")
    ) } })
}


suspend fun SupabaseGateway.revokeLinkedDevice(session: SupabaseSession, linkedDeviceId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!linkedDeviceId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный идентификатор устройства.")
    val response = request("POST", "rest/v1/rpc/pulse_revoke_linked_device", session = session, body = JSONObject().put("p_linked_device_id", linkedDeviceId))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
    else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Связанное устройство уже отключено или не найдено.")
}


suspend fun SupabaseGateway.assertCurrentLinkedDeviceActive(session: SupabaseSession): GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_assert_current_linked_device_active", session = session, body = JSONObject())
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    else GatewayResult(value = response.second.trim() == "true", statusCode = response.first)
}


suspend fun SupabaseGateway.registerDeviceSyncKey(context: Context, session: SupabaseSession, deviceProofId: String, publicKey: String, fingerprint: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!deviceProofId.matches(Regex("[0-9a-fA-F-]{36}")) || publicKey.length !in 80..512 || !publicKey.matches(Regex("[A-Za-z0-9_-]+")) || !fingerprint.matches(Regex("[0-9a-f]{64}"))) return@withContext GatewayResult(error = "Некорректный ключ синхронизации устройства.")
    val payload = listOf("PULSE-DEVICE-SYNC-KEY-REGISTRATION-v1", session.userId, deviceProofId, fingerprint, publicKey).joinToString("\n")
    val signature = try { com.pulse.messenger.security.DeviceProofKeyStore(context).signPayload(session.userId, payload) }
        catch (error: Exception) { return@withContext GatewayResult(error = error.message ?: "Не удалось подписать ключ синхронизации.") }
    val response = request("POST", "functions/v1/linked-device", session = session, body = JSONObject()
        .put("action", "register_sync_key").put("device_proof_id", deviceProofId).put("sync_public_key", publicKey)
        .put("sync_key_fingerprint", fingerprint).put("signature", signature))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    else if (runCatching { JSONObject(response.second).optBoolean("registered") }.getOrDefault(false)) GatewayResult(value = Unit)
    else GatewayResult(error = "Сервер не подтвердил регистрацию подписанного ключа.")
}


suspend fun SupabaseGateway.listDeviceSyncTargets(session: SupabaseSession): GatewayResult<List<DeviceSyncTargetUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_list_device_sync_targets", session = session, body = JSONObject())
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный список устройств синхронизации.")
    GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> DeviceSyncTargetUi(
        row.optString("linked_device_id"), row.optString("device_proof_id"), row.optString("device_name"), row.optString("platform"),
        row.optString("app_version"), row.optString("sync_public_key"), row.optString("sync_key_fingerprint"), row.optString("proof_public_key"), row.optString("sync_key_signature"), row.optBoolean("is_current"), row.optString("last_seen_at")
    ) } }.filter { it.linkedDeviceId.matches(Regex("[0-9a-fA-F-]{36}")) && it.deviceProofId.matches(Regex("[0-9a-fA-F-]{36}")) && it.syncPublicKey.isNotBlank() && it.proofPublicKey.isNotBlank() && it.syncKeySignature.isNotBlank() })
}


suspend fun SupabaseGateway.putDeviceSyncEnvelope(session: SupabaseSession, targetLinkedDeviceId: String, kind: String, revision: Long, ciphertext: String, payloadHash: String): GatewayResult<String> = withContext(Dispatchers.IO) {
    if (!targetLinkedDeviceId.matches(Regex("[0-9a-fA-F-]{36}")) || kind !in setOf("preferences", "drafts", "local_index", "other") || revision <= 0 || ciphertext.length !in 1..524288 || !payloadHash.matches(Regex("[0-9a-f]{64}"))) return@withContext GatewayResult(error = "Некорректный ECDH-конверт синхронизации.")
    val response = request("POST", "rest/v1/rpc/pulse_put_device_sync_envelope", session = session, body = JSONObject()
        .put("p_recipient_linked_device_id", targetLinkedDeviceId).put("p_sync_kind", kind).put("p_revision", revision)
        .put("p_encrypted_payload", ciphertext).put("p_payload_sha256", payloadHash))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    else response.second.trim().trim('"').takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) }?.let { GatewayResult(value = it) } ?: GatewayResult(error = "Сервер не сохранил конверт синхронизации.")
}


suspend fun SupabaseGateway.listPendingDeviceSyncEnvelopes(session: SupabaseSession): GatewayResult<List<DeviceSyncEnvelopeUi>> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/pulse_list_pending_device_sync_envelopes", session = session, body = JSONObject())
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    val rows = runCatching { JSONArray(response.second) }.getOrNull() ?: return@withContext GatewayResult(error = "Некорректный inbox синхронизации.")
    GatewayResult(value = (0 until rows.length()).mapNotNull { i -> rows.optJSONObject(i)?.let { row -> DeviceSyncEnvelopeUi(
        row.optString("id"), row.optString("sender_device_proof_id"), row.optString("sender_device_name"), row.optString("sender_sync_public_key"),
        row.optString("sender_proof_public_key"), row.optString("sender_sync_key_signature"), row.optString("sync_kind"), row.optLong("revision"), row.optString("encrypted_payload"), row.optString("payload_sha256")
    ) } }.filter { it.id.matches(Regex("[0-9a-fA-F-]{36}")) && it.senderDeviceProofId.matches(Regex("[0-9a-fA-F-]{36}")) })
}


suspend fun SupabaseGateway.ackDeviceSyncEnvelope(session: SupabaseSession, envelopeId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!envelopeId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный конверт синхронизации.")
    val response = request("POST", "rest/v1/rpc/pulse_ack_device_sync_envelope", session = session, body = JSONObject().put("p_envelope_id", envelopeId))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    else if (response.second.trim() == "true") GatewayResult(value = Unit) else GatewayResult(error = "Сервер не подтвердил приём конверта.")
}

