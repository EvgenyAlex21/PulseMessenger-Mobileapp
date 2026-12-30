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


suspend fun SupabaseGateway.copyStorageObjectTo(
    session: SupabaseSession,
    bucket: String,
    storagePath: String,
    output: java.io.OutputStream,
    maxBytes: Long
): GatewayResult<Long> = withContext(Dispatchers.IO) {
    val allowedBuckets = setOf("pulse-media", "pulse-social-media", "pulse-social-media-v2", "pulse-channel-media", "pulse-stories", "pulse-avatars", "pulse-stickers")
    if (bucket !in allowedBuckets || storagePath.isBlank() || storagePath.startsWith("/") ||
        storagePath.split('/').any { it.isBlank() || it == "." || it == ".." } || maxBytes <= 0L) {
        return@withContext GatewayResult(error = "Недопустимый путь медиафайла резервной копии.")
    }
    val encoded = storagePath.split('/').joinToString("/") { enc(it) }
    val url = projectUrl.trimEnd('/') + "/storage/v1/object/$bucket/$encoded"
    try {
        val request = Request.Builder().url(url)
            .header("apikey", publishableKey)
            .header("Authorization", "Bearer ${session.accessToken}")
            .get().build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                return@withContext GatewayResult(error = "Не удалось получить медиафайл из $bucket (HTTP ${response.code}).")
            }
            val body = response.body ?: return@withContext GatewayResult(error = "Storage вернул пустой ответ для $storagePath.")
            if (body.contentLength() > maxBytes) {
                return@withContext GatewayResult(error = "Медиафайл $storagePath превышает лимит ${maxBytes / 1024 / 1024} МБ.")
            }
            var copied = 0L
            body.byteStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count == 0) continue
                    copied += count
                    if (copied > maxBytes) return@withContext GatewayResult(error = "Медиафайл $storagePath превысил допустимый размер.")
                    output.write(buffer, 0, count)
                }
            }
            GatewayResult(value = copied)
        }
    } catch (error: Exception) {
        GatewayResult(error = "Ошибка скачивания медиафайла $storagePath: ${error.message ?: error.javaClass.simpleName}")
    }
}

/** Downloads a complete account-data snapshot from the authenticated Edge Function. */

suspend fun SupabaseGateway.exportAccountData(session: SupabaseSession): GatewayResult<JSONObject> = withContext(Dispatchers.IO) {
    val response = request(
        "POST", "functions/v1/account-management", session = session,
        body = JSONObject().put("action", "export")
    )
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val payload = runCatching { JSONObject(response.second) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Сервер вернул некорректный файл экспорта.")
    if (payload.optString("kind") != "pulse-account-backup" || payload.optInt("schema_version") != 1) {
        return@withContext GatewayResult(error = "Формат экспорта не поддерживается этой версией приложения.")
    }
    GatewayResult(value = payload)
}

/** Restores only account-owned preferences into the same signed-in account. */

suspend fun SupabaseGateway.restoreAccountData(session: SupabaseSession, backup: JSONObject): GatewayResult<JSONObject> = withContext(Dispatchers.IO) {
    val sourceData = backup.optJSONObject("data")
        ?: return@withContext GatewayResult(error = "В архиве отсутствует раздел персональных настроек.")
    val safeData = JSONObject()
    listOf(
        "profile", "presence", "chat_user_settings", "saved_searches", "recent_searches",
        "notification_preferences", "notification_quiet_hours", "blocked_users"
    ).forEach { key -> if (sourceData.has(key)) safeData.put(key, sourceData.opt(key)) }
    val safeBackup = JSONObject()
        .put("kind", backup.optString("kind"))
        .put("schema_version", backup.optInt("schema_version"))
        .put("user_id", backup.optString("user_id"))
        .put("data", safeData)
    val response = request(
        "POST", "functions/v1/account-management", session = session,
        body = JSONObject().put("action", "restore").put("backup", safeBackup)
    )
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second))
    val payload = runCatching { JSONObject(response.second) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Сервер вернул некорректный ответ восстановления.")
    GatewayResult(value = payload)
}

/** Uploads one bounded archive object into the caller's private, temporary staging folder. */

suspend fun SupabaseGateway.uploadBackupStagingObject(
    session: SupabaseSession, stagingPath: String, file: File, mimeType: String
): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!stagingPath.startsWith("${session.userId}/") || stagingPath.startsWith("/") ||
        stagingPath.split('/').any { it.isBlank() || it == "." || it == ".." } ||
        !file.isFile || file.length() !in 1..(32L * 1024L * 1024L) || mimeType.length > 120) {
        return@withContext GatewayResult(error = "Недопустимый объект staging-архива.")
    }
    val encoded = stagingPath.split('/').joinToString("/") { enc(it) }
    val url = projectUrl.trimEnd('/') + "/storage/v1/object/pulse-backup-staging/$encoded"
    val request = Request.Builder().url(url)
        .header("apikey", publishableKey)
        .header("Authorization", "Bearer ${session.accessToken}")
        .header("Content-Type", mimeType.ifBlank { "application/octet-stream" })
        .header("x-upsert", "false")
        .post(file.asRequestBody((mimeType.ifBlank { "application/octet-stream" }).toMediaType()))
        .build()
    try {
        mediaUploadClient.newCall(request).execute().use { response ->
            if (response.isSuccessful) GatewayResult(value = Unit)
            else GatewayResult(error = "Не удалось загрузить временный объект резервной копии (HTTP ${response.code}): ${response.body?.string().orEmpty().take(500)}", statusCode = response.code)
        }
    } catch (error: Exception) {
        GatewayResult(error = "Ошибка загрузки временного объекта: ${error.message ?: error.javaClass.simpleName}")
    }
}

/** Restores a portable backup into isolated, read-only archive chats under the current account. */

suspend fun SupabaseGateway.restoreFullAccountArchive(
    session: SupabaseSession, restoreId: String, snapshotPath: String, stagedMedia: JSONArray
): GatewayResult<JSONObject> = withContext(Dispatchers.IO) {
    if (!restoreId.matches(Regex("[0-9a-fA-F-]{36}")) ||
        !snapshotPath.startsWith("${session.userId}/$restoreId/") || stagedMedia.length() > 10_000 ||
        stagedMedia.toString().length > 8 * 1024 * 1024) {
        return@withContext GatewayResult(error = "Некорректный манифест полного восстановления.")
    }
    val response = request("POST", "functions/v1/account-management", session = session,
        body = JSONObject().put("action", "restore_full_archive").put("restore_id", restoreId)
            .put("snapshot_path", snapshotPath).put("staged_media", stagedMedia))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    GatewayResult(value = runCatching { JSONObject(response.second) }.getOrNull()
        ?: return@withContext GatewayResult(error = "Сервер вернул некорректный ответ полного восстановления."))
}

/** Removes only a pre-restore upload folder. Server refuses cleanup after restore processing starts. */

suspend fun SupabaseGateway.abortFullAccountRestoreStaging(session: SupabaseSession, restoreId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if (!restoreId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный идентификатор восстановления.")
    val response = request("POST", "functions/v1/account-management", session = session,
        body = JSONObject().put("action", "abort_restore_staging").put("restore_id", restoreId))
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    GatewayResult(value = Unit)
}

/** Deletes the authenticated Supabase user. The Edge Function enforces recent re-authentication. */
