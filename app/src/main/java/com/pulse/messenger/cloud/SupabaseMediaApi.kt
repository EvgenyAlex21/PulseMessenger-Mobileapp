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


suspend fun SupabaseGateway.downloadMusicTrackToFile(
    session: SupabaseSession, trackId: String, signedUrl: String, target: File
): GatewayResult<File> = withContext(Dispatchers.IO) {
    if (!trackId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error = "Некорректный трек.")
    val base = runCatching { java.net.URI(projectUrl) }.getOrNull()
    val media = runCatching { java.net.URI(signedUrl) }.getOrNull()
    if (base == null || media == null || media.scheme != "https" || media.host != base.host ||
        !media.rawPath.orEmpty().contains("/storage/v1/object/sign/pulse-music/")) {
        return@withContext GatewayResult(error = "Ссылка на офлайн-файл не принадлежит хранилищу Pulse Music.")
    }
    val parent = target.parentFile ?: return@withContext GatewayResult(error = "Не удалось определить каталог офлайн-хранилища.")
    if (!parent.exists() && !parent.mkdirs()) return@withContext GatewayResult(error = "Не удалось создать каталог офлайн-хранилища.")
    val part = File(parent, target.name + ".part")
    val callRequest = Request.Builder().url(signedUrl).header("apikey", publishableKey)
        .header("Authorization", "Bearer ${session.accessToken}").get().build()
    try {
        mediaUploadClient.newCall(callRequest).execute().use { response ->
            if (!response.isSuccessful) return@withContext GatewayResult(error = "Не удалось скачать трек (${response.code}).", statusCode = response.code)
            val body = response.body ?: return@withContext GatewayResult(error = "Storage вернул пустой файл.")
            val maxBytes = 100L * 1024L * 1024L
            if (body.contentLength() > maxBytes) return@withContext GatewayResult(error = "Офлайн-трек превышает лимит 100 МБ.")
            var total = 0L
            body.byteStream().use { input -> part.outputStream().buffered().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > maxBytes) throw IllegalStateException("Офлайн-трек превышает лимит 100 МБ.")
                    output.write(buffer, 0, count)
                }
                output.flush()
            } }
            if (total <= 0L) throw IllegalStateException("Storage вернул пустой файл.")
            if (target.exists() && !target.delete()) throw IllegalStateException("Не удалось заменить старую офлайн-копию.")
            if (!part.renameTo(target)) throw IllegalStateException("Не удалось завершить сохранение офлайн-файла.")
        }
        GatewayResult(value = target)
    } catch (e: Exception) {
        part.delete()
        GatewayResult(error = e.message ?: "Ошибка загрузки офлайн-трека.")
    }
}


suspend fun SupabaseGateway.uploadMusicTrack(session: SupabaseSession,title:String,artist:String,album:String?,mimeType:String,durationMs:Long,bytes:ByteArray):GatewayResult<String> = withContext(Dispatchers.IO) {
    val allowed=setOf("audio/mpeg","audio/mp4","audio/aac","audio/flac","audio/ogg","audio/opus","audio/wav","audio/x-wav","audio/webm")
    if(mimeType.lowercase(Locale.ROOT) !in allowed) return@withContext GatewayResult(error="Неподдерживаемый аудиоформат.")
    if(bytes.isEmpty()||bytes.size>100*1024*1024) return@withContext GatewayResult(error="Размер аудиофайла должен быть от 1 байта до 100 МБ.")
    val safeTitle=title.trim().take(120); val safeArtist=artist.trim().take(120)
    if(safeTitle.isBlank()||safeArtist.isBlank()) return@withContext GatewayResult(error="Укажите название и исполнителя.")
    val extension=when(mimeType.lowercase(Locale.ROOT)){"audio/mpeg"->"mp3";"audio/mp4"->"m4a";"audio/aac"->"aac";"audio/flac"->"flac";"audio/ogg","audio/opus"->"ogg";"audio/wav","audio/x-wav"->"wav";else->"webm"}
    val path="${session.userId}/${java.util.UUID.randomUUID()}.$extension"
    val upload=Request.Builder().url(projectUrl.trimEnd('/')+"/storage/v1/object/pulse-music/"+path.split('/').joinToString("/"){enc(it)})
        .header("apikey",publishableKey).header("Authorization","Bearer ${session.accessToken}")
        .header("Content-Type",mimeType).header("x-upsert","false").post(bytes.toRequestBody(mimeType.toMediaType())).build()
    val result=try{mediaUploadClient.newCall(upload).execute().use{it.code to it.body?.string().orEmpty()}}catch(e:Exception){0 to (e.message?:"Ошибка загрузки аудио")}
    if(result.first !in 200..299) return@withContext GatewayResult(error=errorMessage(result.second))
    val register=request("POST","rest/v1/music_tracks?select=id",session=session,body=JSONObject()
        .put("owner_id",session.userId).put("title",safeTitle).put("artist",safeArtist).put("album",album?.trim()?.take(120)?.takeIf{it.isNotBlank()}?:JSONObject.NULL)
        .put("mime_type",mimeType).put("duration_ms",durationMs.coerceAtLeast(0L)).put("storage_path",path).put("is_public",false).put("is_deleted",false),prefer="return=representation")
    val id=if(register.first in 200..299) runCatching{JSONArray(register.second).optJSONObject(0)?.optString("id")}.getOrNull() else null
    if(id.isNullOrBlank()){
        request("DELETE","storage/v1/object/pulse-music/"+path.split('/').joinToString("/"){enc(it)},session=session)
        return@withContext GatewayResult(error=errorMessage(register.second))
    }
    GatewayResult(value=id)
}


suspend fun SupabaseGateway.setMusicFavorite(session:SupabaseSession,trackId:String,favorite:Boolean):GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if(!trackId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный трек.")
    val filter="user_id=eq.${enc(session.userId)}&track_id=eq.${enc(trackId)}"
    val response=if(favorite) request("POST","rest/v1/music_favorites?on_conflict=user_id,track_id",session=session,body=JSONObject().put("user_id",session.userId).put("track_id",trackId),prefer="resolution=merge-duplicates,return=minimal") else request("DELETE","rest/v1/music_favorites?$filter",session=session)
    if(response.first !in 200..299) GatewayResult(error=errorMessage(response.second)) else GatewayResult(value=Unit)
}


suspend fun SupabaseGateway.createMusicPlaylist(session:SupabaseSession,title:String):GatewayResult<String> = withContext(Dispatchers.IO) {
    val safe=title.trim().take(80); if(safe.isBlank()) return@withContext GatewayResult(error="Укажите название плейлиста.")
    val response=request("POST","rest/v1/music_playlists?select=id",session=session,body=JSONObject().put("owner_id",session.userId).put("title",safe),prefer="return=representation")
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second))
    GatewayResult(value=runCatching{JSONArray(response.second).optJSONObject(0)?.optString("id")}.getOrNull())
}


suspend fun SupabaseGateway.addMusicTrackToPlaylist(session:SupabaseSession,playlistId:String,trackId:String):GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if(!playlistId.matches(Regex("[0-9a-fA-F-]{36}"))||!trackId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный плейлист или трек.")
    val response=request("POST","rest/v1/music_playlist_tracks?on_conflict=playlist_id,track_id",session=session,body=JSONObject().put("playlist_id",playlistId).put("track_id",trackId),prefer="resolution=ignore-duplicates,return=minimal")
    if(response.first !in 200..299) GatewayResult(error=errorMessage(response.second)) else GatewayResult(value=Unit)
}



suspend fun SupabaseGateway.listMusicPlaylists(session:SupabaseSession):GatewayResult<List<MusicPlaylistUi>> = withContext(Dispatchers.IO) {
    val response=request("GET","rest/v1/music_playlists?select=id,title,is_public,music_playlist_tracks(count)&owner_id=eq.${enc(session.userId)}&order=updated_at.desc&limit=100",session=session)
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second))
    val rows=runCatching{JSONArray(response.second)}.getOrElse{return@withContext GatewayResult(error="Не удалось разобрать плейлисты.")}
    GatewayResult(value=(0 until rows.length()).mapNotNull{rows.optJSONObject(it)?.let{row->
        val id=row.optString("id"); if(id.isBlank()) null else {
            val nested=row.optJSONArray("music_playlist_tracks")
            val count=nested?.optJSONObject(0)?.optInt("count") ?: 0
            MusicPlaylistUi(id,row.optString("title"),row.optBoolean("is_public"),count)
        }
    }})
}


suspend fun SupabaseGateway.listMusicPlaylistTracks(session:SupabaseSession,playlistId:String):GatewayResult<List<MusicTrackUi>> = withContext(Dispatchers.IO) {
    if(!playlistId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный плейлист.")
    val response=request("GET","rest/v1/music_playlist_tracks?select=position,track:music_tracks(id,owner_id,title,artist,album,mime_type,duration_ms,storage_path,is_public)&playlist_id=eq.${enc(playlistId)}&order=position.asc&limit=500",session=session)
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second))
    val rows=runCatching{JSONArray(response.second)}.getOrElse{return@withContext GatewayResult(error="Не удалось загрузить содержимое плейлиста.")}
    val parsed=(0 until rows.length()).mapNotNull{rows.optJSONObject(it)?.optJSONObject("track")}.mapNotNull{row->
        val id=row.optString("id"); val path=row.optString("storage_path"); if(id.isBlank()||path.isBlank()) null else row to path
    }
    val signed=createSocialMediaSignedUrls(session,"pulse-music",parsed.map{it.second},expiresInSeconds=6*60*60)
    val favoriteResponse=request("GET","rest/v1/music_favorites?select=track_id&user_id=eq.${enc(session.userId)}",session=session)
    val favorites=if(favoriteResponse.first in 200..299) runCatching{JSONArray(favoriteResponse.second)}.getOrNull()?.let{a->(0 until a.length()).mapNotNull{a.optJSONObject(it)?.optString("track_id")}.toSet()}?:emptySet() else emptySet()
    GatewayResult(value=parsed.mapNotNull{(row,path)->signed[path]?.let{url->MusicTrackUi(row.optString("id"),row.optString("owner_id"),row.optString("title"),row.optString("artist"),row.optString("album").takeIf{it.isNotBlank()&&it!="null"},row.optString("mime_type"),row.optLong("duration_ms"),url,row.optString("id") in favorites,row.optBoolean("is_public"))}})
}


suspend fun SupabaseGateway.setMusicTrackPublic(session:SupabaseSession,trackId:String,isPublic:Boolean):GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if(!trackId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный трек.")
    val response=request("PATCH","rest/v1/music_tracks?id=eq.${enc(trackId)}&owner_id=eq.${enc(session.userId)}",session=session,body=JSONObject().put("is_public",isPublic).put("updated_at",java.time.Instant.now().toString()),prefer="return=minimal")
    if(response.first !in 200..299) GatewayResult(error=errorMessage(response.second)) else GatewayResult(value=Unit)
}


suspend fun SupabaseGateway.removeMusicTrackFromPlaylist(session:SupabaseSession,playlistId:String,trackId:String):GatewayResult<Unit> = withContext(Dispatchers.IO) {
    if(!playlistId.matches(Regex("[0-9a-fA-F-]{36}"))||!trackId.matches(Regex("[0-9a-fA-F-]{36}"))) return@withContext GatewayResult(error="Некорректный плейлист или трек.")
    val response=request("DELETE","rest/v1/music_playlist_tracks?playlist_id=eq.${enc(playlistId)}&track_id=eq.${enc(trackId)}",session=session)
    if(response.first !in 200..299) GatewayResult(error=errorMessage(response.second)) else GatewayResult(value=Unit)
}


suspend fun SupabaseGateway.searchGifs(session:SupabaseSession, query:String):GatewayResult<List<GifSearchItem>> = withContext(Dispatchers.IO) {
    val safe=query.trim().take(80)
    if(safe.length<2) return@withContext GatewayResult(value=emptyList())
    val response=request("POST","functions/v1/gif-search",session=session,body=JSONObject().put("query",safe).put("limit",24))
    if(response.first !in 200..299) return@withContext GatewayResult(error=errorMessage(response.second))
    val array=runCatching{JSONArray(JSONObject(response.second).optJSONArray("items").toString())}.getOrElse{return@withContext GatewayResult(error="Не удалось разобрать GIF-поиск.")}
    GatewayResult(value=(0 until array.length()).mapNotNull{array.optJSONObject(it)?.let{row->
        val url=row.optString("url");val id=row.optString("id")
        if(id.isBlank()||url.isBlank()) null else GifSearchItem(id,row.optString("title"),url,row.optString("mime_type","image/gif"))
    }})
}


suspend fun SupabaseGateway.sendGifFromUrl(session:SupabaseSession,chatId:String,url:String):GatewayResult<MessageUi> = withContext(Dispatchers.IO) {
    val parsed=runCatching{url.toHttpUrl()}.getOrNull() ?: return@withContext GatewayResult(error="Некорректная ссылка GIF.")
    val host=parsed.host.lowercase(Locale.ROOT)
    if(!(host=="media.tenor.com"||host.endsWith(".tenor.com"))) return@withContext GatewayResult(error="GIF разрешено загружать только с домена Tenor.")
    val result=try{client.newCall(Request.Builder().url(parsed).get().build()).execute().use{r->
        val finalHost=r.request.url.host.lowercase(Locale.ROOT)
        if(!(finalHost=="media.tenor.com"||finalHost.endsWith(".tenor.com"))) return@use 403 to ByteArray(0)
        if(r.code !in 200..299) return@use r.code to ByteArray(0)
        val body=r.body ?: return@use r.code to ByteArray(0)
        if(body.contentLength()>20L*1024*1024) return@use 413 to ByteArray(0)
        r.code to body.bytes().takeIf{it.size<=20*1024*1024}.orEmptyBytes()
    }}catch(e:Exception){0 to ByteArray(0)}
    if(result.first !in 200..299 || result.second.isEmpty()) return@withContext GatewayResult(error="Не удалось загрузить GIF (HTTP ${result.first}).")
    val ext=if(parsed.encodedPath.lowercase(Locale.ROOT).endsWith(".mp4")) "mp4" else "gif"
    val mime=if(ext=="mp4") "video/mp4" else "image/gif"
    sendAttachment(session,chatId,"pulse-gif-${java.util.UUID.randomUUID()}.$ext",mime,result.second,if(ext=="mp4")"video" else "image")
}


suspend fun SupabaseGateway.renameStickerPack(session:SupabaseSession,packId:String,title:String,description:String):GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val response=request("POST","rest/v1/rpc/rename_sticker_pack",session=session,body=JSONObject().put("p_pack_id",packId).put("p_title",title.trim().take(80)).put("p_description",description.trim().take(300)))
    if(response.first !in 200..299) GatewayResult(error=errorMessage(response.second)) else GatewayResult(value=Unit)
}


suspend fun SupabaseGateway.deleteSticker(session:SupabaseSession,stickerId:String):GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val media=request("POST","rest/v1/rpc/get_sticker_media",session=session,body=JSONObject().put("p_sticker_id",stickerId))
    if(media.first !in 200..299) return@withContext GatewayResult(error=errorMessage(media.second))
    val path=runCatching{JSONArray(media.second).optJSONObject(0)?.optString("storage_path")}.getOrNull().orEmpty()
    val deleted=request("POST","rest/v1/rpc/delete_sticker",session=session,body=JSONObject().put("p_sticker_id",stickerId))
    if(deleted.first !in 200..299) return@withContext GatewayResult(error=errorMessage(deleted.second))
    if(path.isNotBlank()) request("DELETE","storage/v1/object/pulse-stickers/"+path.split('/').joinToString("/"){enc(it)},session=session)
    GatewayResult(value=Unit)
}


suspend fun SupabaseGateway.setStickerPackInstalled(session:SupabaseSession,packId:String,installed:Boolean):GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val r=request("POST","rest/v1/rpc/set_sticker_pack_installed",session=session,body=JSONObject().put("p_pack_id",packId).put("p_installed",installed))
    if(r.first !in 200..299) GatewayResult(error=errorMessage(r.second)) else GatewayResult(value=true)
}


suspend fun SupabaseGateway.setStickerFavorite(session:SupabaseSession,stickerId:String,favorite:Boolean):GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val r=request("POST","rest/v1/rpc/set_sticker_favorite",session=session,body=JSONObject().put("p_sticker_id",stickerId).put("p_favorite",favorite))
    if(r.first !in 200..299) GatewayResult(error=errorMessage(r.second)) else GatewayResult(value=true)
}


suspend fun SupabaseGateway.recordStickerUsed(session:SupabaseSession,stickerId:String):GatewayResult<Boolean> = withContext(Dispatchers.IO) {
    val r=request("POST","rest/v1/rpc/record_sticker_used",session=session,body=JSONObject().put("p_sticker_id",stickerId))
    if(r.first !in 200..299) GatewayResult(error=errorMessage(r.second)) else GatewayResult(value=true)
}


suspend fun SupabaseGateway.loadStickerMedia(session:SupabaseSession,stickerId:String):GatewayResult<StickerMediaUi> = withContext(Dispatchers.IO) {
    val r=request("POST","rest/v1/rpc/get_sticker_media",session=session,body=JSONObject().put("p_sticker_id",stickerId))
    if(r.first !in 200..299) return@withContext GatewayResult(error=errorMessage(r.second))
    val row=runCatching { JSONArray(r.second).optJSONObject(0) }.getOrNull() ?: return@withContext GatewayResult(error="Стикер недоступен.")
    val path=row.optString("storage_path")
    val url=createSocialMediaSignedUrls(session,"pulse-stickers",listOf(path))[path]
        ?: return@withContext GatewayResult(error="Не удалось получить ссылку на стикер.")
    GatewayResult(value=StickerMediaUi(url,row.optString("mime_type"),row.optInt("width",512),row.optInt("height",512)))
}

/** Sends an installed/public pack asset or a built-in emoji as a typed sticker message. */

suspend fun SupabaseGateway.sendStickerMessage(
    session: SupabaseSession,
    chatId: String,
    sticker: String,
    clientMessageId: String = java.util.UUID.randomUUID().toString()
): GatewayResult<MessageUi> = withContext(Dispatchers.IO) {
    if (sticker.isBlank() || sticker.length > 128 || sticker.any { it.isISOControl() }) {
        return@withContext GatewayResult(error = "Некорректный стикер.")
    }
    val assetPrefix = "pulse-sticker:"
    val stickerAssetId = sticker.removePrefix(assetPrefix).takeIf { sticker.startsWith(assetPrefix) }
    if (sticker.startsWith(assetPrefix)) {
        val uuid = runCatching { java.util.UUID.fromString(stickerAssetId) }.getOrNull()
            ?: return@withContext GatewayResult(error = "Некорректный идентификатор стикера.")
        val permitted = request("POST", "rest/v1/rpc/get_sendable_sticker", session=session,
            body=JSONObject().put("p_sticker_id",uuid.toString()))
        if (permitted.first !in 200..299 || !permitted.second.trim().equals("true",true))
            return@withContext GatewayResult(error = "Этот стикер нельзя отправить: используйте публичный пак.")
    }
    val e2eState = guardPlaintextMessageMutation(session, chatId)
    if (e2eState.error != null) return@withContext GatewayResult(error = "Отправка стикеров заблокирована: ${e2eState.error}", statusCode = e2eState.statusCode)
    val safeClientId = clientMessageId.replace(Regex("[^A-Za-z0-9-]"), "")
    if (safeClientId.length < 20) return@withContext GatewayResult(error = "Некорректный идентификатор сообщения.")
    val body = JSONObject().put("chat_id", chatId).put("sender_id", session.userId)
        .put("body", sticker).put("message_type", "sticker").put("client_message_id", safeClientId)
    val response = request(
        "POST", "rest/v1/messages?on_conflict=chat_id,sender_id,client_message_id&select=id,body,sender_id,created_at,message_type,client_message_id",
        session = session, body = body, prefer = "resolution=ignore-duplicates,return=representation"
    )
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    var row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
    if (row == null) {
        val existing = request(
            "GET", "rest/v1/messages?select=id,body,sender_id,created_at,message_type,client_message_id&chat_id=eq.${enc(chatId)}&sender_id=eq.${enc(session.userId)}&client_message_id=eq.${enc(safeClientId)}&limit=1",
            session = session
        )
        if (existing.first in 200..299) row = runCatching { JSONArray(existing.second).optJSONObject(0) }.getOrNull()
    }
    val resolved = row ?: return@withContext GatewayResult(error = "Стикер не подтверждён сервером.")
    stickerAssetId?.let { recordStickerUsed(session, it) }
    GatewayResult(value = resolved.toCloudMessage(session.userId, messageSequence.getAndIncrement()))
}

/** Shares a one-time location point. E2E chats fail closed until the MLS client can encrypt coordinates. */

suspend fun SupabaseGateway.sendLocationMessage(
    session: SupabaseSession,
    chatId: String,
    latitude: Double,
    longitude: Double,
    accuracyMeters: Double? = null,
    label: String? = null,
    clientMessageId: String = java.util.UUID.randomUUID().toString()
): GatewayResult<MessageUi> = withContext(Dispatchers.IO) {
    if (!latitude.isFinite() || latitude !in -90.0..90.0 || !longitude.isFinite() || longitude !in -180.0..180.0 ||
        (accuracyMeters != null && (!accuracyMeters.isFinite() || accuracyMeters !in 0.0..100_000.0))) {
        return@withContext GatewayResult(error = "Координаты или точность геолокации некорректны.")
    }
    val e2eState = guardPlaintextMessageMutation(session, chatId)
    if (e2eState.error != null) return@withContext GatewayResult(error = "Отправка геолокации заблокирована: ${e2eState.error}", statusCode = e2eState.statusCode)
    val safeClientId = clientMessageId.replace(Regex("[^A-Za-z0-9-]"), "")
    if (safeClientId.length < 20) return@withContext GatewayResult(error = "Некорректный идентификатор сообщения.")
    val messageBody = JSONObject()
        .put("chat_id", chatId).put("sender_id", session.userId)
        .put("body", JSONObject.NULL).put("message_type", "location")
        .put("client_message_id", safeClientId)
    val inserted = request(
        "POST", "rest/v1/messages?on_conflict=chat_id,sender_id,client_message_id&select=id,created_at",
        session = session, body = messageBody,
        prefer = "resolution=ignore-duplicates,return=representation"
    )
    if (inserted.first !in 200..299) return@withContext GatewayResult(error = errorMessage(inserted.second), statusCode = inserted.first)
    var row = runCatching { JSONArray(inserted.second).optJSONObject(0) }.getOrNull()
    if (row == null) {
        val existing = request(
            "GET", "rest/v1/messages?select=id,created_at&chat_id=eq.${enc(chatId)}&sender_id=eq.${enc(session.userId)}&client_message_id=eq.${enc(safeClientId)}&limit=1",
            session = session
        )
        if (existing.first in 200..299) row = runCatching { JSONArray(existing.second).optJSONObject(0) }.getOrNull()
    }
    val messageId = row?.optString("id")?.takeIf { it.isNotBlank() }
        ?: return@withContext GatewayResult(error = "Сообщение геолокации не подтверждено сервером.")
    val locationBody = JSONObject()
        .put("message_id", messageId).put("chat_id", chatId).put("sender_id", session.userId)
        .put("latitude", latitude).put("longitude", longitude)
        .put("accuracy_m", accuracyMeters ?: JSONObject.NULL)
        .put("label", label?.trim()?.take(160)?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
    val locationResult = request(
        "POST", "rest/v1/message_locations?on_conflict=message_id",
        session = session, body = locationBody,
        prefer = "resolution=merge-duplicates,return=minimal"
    )
    if (locationResult.first !in 200..299) {
        request("DELETE", "rest/v1/messages?id=eq.${enc(messageId)}&sender_id=eq.${enc(session.userId)}", session = session)
        return@withContext GatewayResult(error = "Не удалось сохранить координаты: ${errorMessage(locationResult.second)}")
    }
    val createdAt = row?.optString("created_at").orEmpty().ifBlank { java.time.Instant.now().toString() }
    GatewayResult(value = MessageUi(
        id = messageSequence.getAndIncrement(), text = "Местоположение", time = formatCloudTime(createdAt),
        isMine = true, read = false, deliveryStatus = DeliveryStatus.SENT, messageType = "location",
        serverId = messageId, clientMessageId = safeClientId, createdAt = createdAt,
        locationLatitude = latitude, locationLongitude = longitude, locationAccuracyMeters = accuracyMeters,
        locationLabel = label
    ))
}


suspend fun SupabaseGateway.shouldMaskChatNotification(session:SupabaseSession,chatId:String):Boolean = withContext(Dispatchers.IO) {
    val response=request("GET","rest/v1/chat_user_settings?select=is_hidden,hide_notification_content&user_id=eq.${enc(session.userId)}&chat_id=eq.${enc(chatId)}&limit=1",session=session)
    if(response.first !in 200..299) return@withContext true // fail closed: do not leak private chat content.
    val row=runCatching{JSONArray(response.second).optJSONObject(0)}.getOrNull() ?: return@withContext false
    row.optBoolean("is_hidden") || row.optBoolean("hide_notification_content")
}


suspend fun SupabaseGateway.updateChatUserSettings(
    session: SupabaseSession,
    chatId: String,
    archived: Boolean,
    favorite: Boolean,
    folderName: String?,
    pinned: Boolean,
    hidden: Boolean = false,
    hideNotificationContent: Boolean = hidden
): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val folder = folderName?.trim()?.take(32)?.takeIf { it.isNotBlank() }
    val body = JSONObject()
        .put("user_id", session.userId)
        .put("chat_id", chatId)
        .put("is_archived", archived)
        .put("is_favorite", favorite)
        .put("folder_name", folder ?: JSONObject.NULL)
        .put("is_pinned", pinned)
        .put("is_hidden", hidden)
        .put("hide_notification_content", hideNotificationContent)
        .put("updated_at", java.time.Instant.now().toString())
    val response = request(
        "POST", "rest/v1/chat_user_settings?on_conflict=user_id,chat_id",
        session = session,
        body = body,
        prefer = "resolution=merge-duplicates,return=minimal"
    )
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
    else GatewayResult(value = Unit)
}


suspend fun SupabaseGateway.loadChats(session: SupabaseSession): GatewayResult<List<ChatUi>> = withContext(Dispatchers.IO) {
    // Fetch chat metadata first. Message previews are loaded only after the E2E state is
    // known, through a server RPC that excludes active protected conversations in SQL.
    val path = "rest/v1/chats?select=id,type,title,created_at,is_backup_archive,sync_revision,chat_members(user_id,role)&order=created_at.desc"
    val chatsResponse = request("GET", path, session = session)
    if (chatsResponse.first !in 200..299) {
        return@withContext GatewayResult(error = errorMessage(chatsResponse.second), statusCode = chatsResponse.first)
    }
    val array = runCatching { JSONArray(chatsResponse.second) }.getOrElse {
        return@withContext GatewayResult(error = "Не удалось разобрать список чатов.")
    }
    val inboxChatIds = (0 until array.length()).mapNotNull { index ->
        array.optJSONObject(index)?.optString("id")?.takeIf { it.isNotBlank() && it != "null" }
    }.toSet()
    val activeE2eResult = activeE2EChatIds(session, inboxChatIds)
    val activeE2eChats = activeE2eResult.value
        ?: return@withContext GatewayResult(error = activeE2eResult.error ?: "Не удалось проверить режим E2E.", statusCode = activeE2eResult.statusCode)
    val unprotectedIds = inboxChatIds.filterNot { it in activeE2eChats }
    val previewsByChat = mutableMapOf<String, JSONObject>()
    for (batch in unprotectedIds.chunked(100)) {
        if (batch.isEmpty()) continue
        val previewResponse = request(
            "POST", "rest/v1/rpc/pulse_chat_inbox_previews", session = session,
            body = JSONObject().put("p_chat_ids", JSONArray().apply { batch.forEach { id -> put(id) } })
        )
        if (previewResponse.first in 200..299) {
            val previewRows = runCatching { JSONArray(previewResponse.second) }.getOrNull()
                ?: return@withContext GatewayResult(error = "Не удалось разобрать предварительные сообщения чатов.")
            for (index in 0 until previewRows.length()) {
                val preview = previewRows.optJSONObject(index) ?: continue
                val chatId = preview.optString("chat_id").takeIf { it.isNotBlank() && it != "null" } ?: continue
                previewsByChat[chatId] = preview
            }
        } else {
            val detail = previewResponse.second.lowercase()
            // Older staged databases may not have this privacy RPC yet. Do not fall back
            // to a nested messages select, because that would fetch E2E plaintext previews.
            if (previewResponse.first != 404 || !("pulse_chat_inbox_previews" in detail || "schema cache" in detail)) {
                return@withContext GatewayResult(error = "Не удалось безопасно загрузить предпросмотр чатов: ${errorMessage(previewResponse.second)}", statusCode = previewResponse.first)
            }
            break
        }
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
        val chatId = row.optString("id")
        val latest = previewsByChat[chatId]
        val protectedByE2e = chatId in activeE2eChats
        val latestBody = latest?.optString("body")?.takeIf { it.isNotBlank() && it != "null" }
        val latestText = if (protectedByE2e) "Сообщения защищены E2E — обновите Pulse" else latestBody ?: when (latest?.optString("message_type")) {
            "image" -> "Фотография"
            "video" -> "Видео"
            "audio" -> "Аудио"
            "voice" -> "Голосовое сообщение"
            "file" -> "Файл"
            "location" -> "Местоположение"
            "sticker" -> "Стикер"
            else -> "Нет сообщений"
        }
        val latestTime = latest?.optString("created_at")?.let(::formatCloudTime) ?: formatCloudTime(row.optString("created_at"))
        val latestMessage = if (protectedByE2e) null else latest?.toCloudMessage(session.userId, messageSequence.getAndIncrement())
        result += ChatUi(
            id = chatId,
            title = title,
            initials = title.split(" ").take(2).mapNotNull { it.firstOrNull()?.toString() }.joinToString("").uppercase().ifBlank { "Ч" },
            subtitle = if (kind == ChatKind.PERSONAL) "Личный чат" else if (kind == ChatKind.GROUP) "Группа" else "Канал",
            lastMessage = latestText,
            time = latestTime,
            kind = kind,
            messages = latestMessage?.let(::listOf) ?: emptyList(),
            otherUserId = otherUserId,
            isBackupArchive = row.optBoolean("is_backup_archive", false),
            syncRevision = row.optLong("sync_revision", 0L),
            isE2EProtected = protectedByE2e
        )
    }
    // Per-user chat organization is stored separately from shared chat metadata.
    // If the migration is not installed yet, keep the inbox usable with default settings.
    val settingsResponse = request(
        "GET", "rest/v1/chat_user_settings?select=chat_id,is_archived,is_favorite,folder_name,is_pinned,is_hidden,hide_notification_content&user_id=eq.${enc(session.userId)}",
        session = session
    )
    if (settingsResponse.first in 200..299) {
        val settingsRows = runCatching { JSONArray(settingsResponse.second) }.getOrNull()
        if (settingsRows != null) {
            val settingsByChat = mutableMapOf<String, JSONObject>()
            for (index in 0 until settingsRows.length()) {
                val settings = settingsRows.optJSONObject(index) ?: continue
                settingsByChat[settings.optString("chat_id")] = settings
            }
            for (index in result.indices) {
                val chat = result[index]
                val settings = settingsByChat[chat.id] ?: continue
                result[index] = chat.copy(
                    archived = settings.optBoolean("is_archived"),
                    favorite = settings.optBoolean("is_favorite"),
                    folderName = settings.optString("folder_name").takeIf { it.isNotBlank() && it != "null" },
                    pinned = settings.optBoolean("is_pinned"),
                    hidden = settings.optBoolean("is_hidden"),
                    hideNotificationContent = settings.optBoolean("hide_notification_content")
                )
            }
        }
    }
    result.sortWith(compareByDescending<ChatUi> { it.pinned })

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


suspend fun SupabaseGateway.loadMessages(
    session: SupabaseSession,
    chatId: String,
    pageSize: Int = 50
): GatewayResult<List<MessageUi>> =
    loadMessagePage(session, chatId, beforeCreatedAt = null, beforeMessageId = null, pageSize = pageSize.coerceIn(10, 100))


suspend fun SupabaseGateway.searchChatMessages(
    session: SupabaseSession,
    chatId: String,
    query: String,
    limit: Int = 100
): GatewayResult<List<MessageUi>> = withContext(Dispatchers.IO) {
    val normalized = query.trim()
    if (normalized.length < 2) {
        return@withContext GatewayResult(error = "Введите минимум два символа для поиска.")
    }
    val e2eState = isE2EChatActive(session, chatId)
    if (e2eState.error != null) return@withContext GatewayResult(error = e2eState.error, statusCode = e2eState.statusCode)
    if (e2eState.value == true) return@withContext GatewayResult(error = "Поиск по этому чату недоступен: сообщения защищены E2E и этот клиент пока не поддерживает их расшифровку.", statusCode = 409)
    val escaped = normalized.replace("%", "\\%").replace("_", "\\_")
    val response = request(
        "GET",
        "rest/v1/messages?select=id,body,sender_id,created_at,message_type,reply_to,edited_at,deleted_at,client_message_id,topic_id,thread_root_id,view_once,revision,expires_at,archived_sender_name,archived_reactions,is_archive_import,message_attachments(id,storage_path,file_name,mime_type,size_bytes),message_receipts(user_id,delivered_at,read_at),message_reactions(user_id,reaction),pinned_messages(id),message_locations(latitude,longitude,accuracy_m,label),pulse_bot_message_markup(reply_markup)&chat_id=eq.${enc(chatId)}&body=ilike.*${enc(escaped)}*&order=created_at.desc&limit=${limit.coerceIn(1, 200)}",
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



suspend fun SupabaseGateway.loadMessageById(
    session: SupabaseSession,
    chatId: String,
    messageId: String
): GatewayResult<MessageUi> = withContext(Dispatchers.IO) {
    val e2eState = isE2EChatActive(session, chatId)
    if (e2eState.error != null) return@withContext GatewayResult(error = e2eState.error, statusCode = e2eState.statusCode)
    if (e2eState.value == true) return@withContext GatewayResult(error = "Сообщение защищено E2E и недоступно этому клиенту для расшифровки.", statusCode = 409)
    val response = request(
        "GET",
        "rest/v1/messages?select=id,body,sender_id,created_at,message_type,reply_to,edited_at,deleted_at,client_message_id,topic_id,thread_root_id,view_once,revision,expires_at,archived_sender_name,archived_reactions,is_archive_import,message_attachments(id,storage_path,file_name,mime_type,size_bytes),message_receipts(user_id,delivered_at,read_at),message_reactions(user_id,reaction),pinned_messages(id),message_locations(latitude,longitude,accuracy_m,label),pulse_bot_message_markup(reply_markup)&chat_id=eq.${enc(chatId)}&id=eq.${enc(messageId)}&limit=1",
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


suspend fun SupabaseGateway.loadOlderMessages(
    session: SupabaseSession,
    chatId: String,
    beforeCreatedAt: String,
    pageSize: Int = 50
): GatewayResult<List<MessageUi>> =
    loadMessagePage(session, chatId, beforeCreatedAt, null, pageSize.coerceIn(10, 100))

/** Stable keyset cursor; the UUID tie-breaker prevents skipping messages with equal timestamps. */

suspend fun SupabaseGateway.loadOlderMessages(
    session: SupabaseSession,
    chatId: String,
    cursor: MessageHistoryCursor,
    pageSize: Int = 50
): GatewayResult<List<MessageUi>> =
    loadMessagePage(session, chatId, cursor.createdAt, cursor.messageId, pageSize.coerceIn(10, 100))


suspend fun SupabaseGateway.markChatRead(session: SupabaseSession, chatId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val receipt = request("POST", "rest/v1/rpc/mark_chat_read", session = session, body = JSONObject().put("p_chat_id", chatId))
    if (receipt.first !in 200..299) return@withContext GatewayResult(error = errorMessage(receipt.second))
    val readAt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }
        .format(Date())
    val member = request(
        "PATCH",
        "rest/v1/chat_members?chat_id=eq.${enc(chatId)}&user_id=eq.${enc(session.userId)}",
        session = session,
        body = JSONObject().put("last_read_at", readAt),
        prefer = "return=minimal"
    )
    if (member.first !in 200..299) GatewayResult(error = errorMessage(member.second)) else GatewayResult(value = Unit)
}


suspend fun SupabaseGateway.markChatDelivered(session: SupabaseSession, chatId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/mark_chat_delivered", session = session, body = JSONObject().put("p_chat_id", chatId))
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
}


suspend fun SupabaseGateway.markAllChatsDelivered(session: SupabaseSession): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val response = request("POST", "rest/v1/rpc/mark_all_chats_delivered", session = session)
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
}


suspend fun SupabaseGateway.registerPushToken(session: SupabaseSession, token: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val response = request(
        "POST", "rest/v1/push_tokens?on_conflict=token", session = session,
        body = JSONObject().put("token", token).put("user_id", session.userId).put("platform", "android"),
        prefer = "resolution=merge-duplicates,return=minimal"
    )
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
}


suspend fun SupabaseGateway.removePushToken(session: SupabaseSession, token: String) = withContext(Dispatchers.IO) {
    request("DELETE", "rest/v1/push_tokens?token=eq.${enc(token)}&user_id=eq.${enc(session.userId)}", session = session)
}


suspend fun SupabaseGateway.sendMessage(
    session: SupabaseSession,
    chatId: String,
    text: String,
    replyToServerId: String? = null,
    clientMessageId: String? = null,
    topicId: String? = null,
    threadRootId: String? = null
): GatewayResult<MessageUi> = withContext(Dispatchers.IO) {
    val e2eState = isE2EChatActive(session, chatId)
    if (e2eState.error != null) return@withContext GatewayResult(error = e2eState.error, statusCode = e2eState.statusCode)
    if (e2eState.value == true) return@withContext GatewayResult(error = "В этом чате включено E2E. Отправка обычного текста заблокирована до подключения криптографического клиента.", statusCode = 409)
    val stableClientId = clientMessageId ?: java.util.UUID.randomUUID().toString()
    val body = JSONObject()
        .put("chat_id", chatId)
        .put("sender_id", session.userId)
        .put("body", text)
        .put("message_type", "text")
        .put("client_message_id", stableClientId)
    if (!replyToServerId.isNullOrBlank()) body.put("reply_to", replyToServerId)
    if (!topicId.isNullOrBlank()) body.put("topic_id", topicId)
    if (!threadRootId.isNullOrBlank()) body.put("thread_root_id", threadRootId)
    val response = request(
        "POST",
        "rest/v1/messages?on_conflict=chat_id,sender_id,client_message_id&select=id,body,sender_id,created_at,message_type,reply_to,client_message_id,topic_id,thread_root_id",
        session = session,
        body = body,
        prefer = "resolution=ignore-duplicates,return=representation"
    )
    if (response.first !in 200..299) return@withContext GatewayResult(error = errorMessage(response.second), statusCode = response.first)
    var row = runCatching { JSONArray(response.second).optJSONObject(0) }.getOrNull()
    if (row == null) {
        val existing = request("GET", "rest/v1/messages?select=id,body,sender_id,created_at,message_type,reply_to,client_message_id,topic_id,thread_root_id&chat_id=eq.${enc(chatId)}&sender_id=eq.${enc(session.userId)}&client_message_id=eq.${enc(stableClientId)}&limit=1", session = session)
        if (existing.first in 200..299) row = runCatching { JSONArray(existing.second).optJSONObject(0) }.getOrNull()
    }
    row ?: return@withContext GatewayResult(error = "Сервер не вернул сообщение после идемпотентной отправки.")
    GatewayResult(value = row.toCloudMessage(session.userId, messageSequence.getAndIncrement()))
}


suspend fun SupabaseGateway.editMessage(session: SupabaseSession, messageServerId: String, text: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val guard = guardMessageMutationById(session, messageServerId)
    if (guard.error != null) return@withContext guard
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


suspend fun SupabaseGateway.moderateDeleteGroupMessage(
    session: SupabaseSession, chatId: String, messageServerId: String
): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val guard = guardPlaintextMessageMutation(session, chatId)
    if (guard.error != null) return@withContext guard
    val response = request(
        "POST", "rest/v1/rpc/moderate_delete_group_message", session = session,
        body = JSONObject().put("p_chat_id", chatId).put("p_message_id", messageServerId)
    )
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second))
    else GatewayResult(value = Unit)
}


suspend fun SupabaseGateway.deleteMessage(session: SupabaseSession, messageServerId: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val guard = guardMessageMutationById(session, messageServerId)
    if (guard.error != null) return@withContext guard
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


suspend fun SupabaseGateway.toggleReaction(session: SupabaseSession, messageServerId: String, emoji: String): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val guard = guardMessageMutationById(session, messageServerId)
    if (guard.error != null) return@withContext guard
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

/** Sets a reaction to an explicit state; safe to retry after an ambiguous network timeout. */

suspend fun SupabaseGateway.setReactionState(session: SupabaseSession, messageServerId: String, emoji: String, reacted: Boolean): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val guard = guardMessageMutationById(session, messageServerId)
    if (guard.error != null) return@withContext guard
    if (emoji.length !in 1..16) return@withContext GatewayResult(error = "Некорректная реакция.")
    val filter = "message_id=eq.${enc(messageServerId)}&user_id=eq.${enc(session.userId)}&reaction=eq.${enc(emoji)}"
    val response = if (reacted) {
        request(
            "POST", "rest/v1/message_reactions?on_conflict=message_id,user_id,reaction",
            session = session,
            body = JSONObject().put("message_id", messageServerId).put("user_id", session.userId).put("reaction", emoji),
            prefer = "resolution=ignore-duplicates,return=minimal"
        )
    } else request("DELETE", "rest/v1/message_reactions?$filter", session = session)
    if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
}


suspend fun SupabaseGateway.setPinned(session: SupabaseSession, chatId: String, messageServerId: String, pinned: Boolean): GatewayResult<Unit> = withContext(Dispatchers.IO) {
    val guard = guardPlaintextMessageMutation(session, chatId)
    if (guard.error != null) return@withContext guard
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
                "POST", "rest/v1/pinned_messages?on_conflict=message_id", session = session,
                body = JSONObject().put("chat_id", chatId).put("message_id", messageServerId).put("pinned_by", session.userId),
                prefer = "resolution=ignore-duplicates,return=minimal"
            )
        } else request("DELETE", "rest/v1/pinned_messages?$filter", session = session)
        if (response.first !in 200..299) GatewayResult(error = errorMessage(response.second)) else GatewayResult(value = Unit)
    }
}

/** Uploads a file to the private Storage bucket, then creates the message and attachment row. */

suspend fun SupabaseGateway.sendAttachment(
    session: SupabaseSession,
    chatId: String,
    fileName: String,
    mimeType: String,
    bytes: ByteArray,
    messageType: String,
    viewOnce: Boolean = false,
    clientMessageId: String = java.util.UUID.randomUUID().toString(),
    topicId: String? = null,
    threadRootId: String? = null,
    resumableUploadUrl: String? = null,
    onUploadProgress: (suspend (String?, Long) -> Unit)? = null
): GatewayResult<MessageUi> = withContext(Dispatchers.IO) {
    val e2eState = isE2EChatActive(session, chatId)
    if (e2eState.error != null) return@withContext GatewayResult(error = e2eState.error, statusCode = e2eState.statusCode)
    if (e2eState.value == true) return@withContext GatewayResult(error = "Загрузка открытого файла заблокирована: в чате включено E2E, но клиентское шифрование медиа ещё не подключено.", statusCode = 409)
    if (bytes.isEmpty()) return@withContext GatewayResult(error = "Файл пустой.")
    if (bytes.size > 30 * 1024 * 1024) return@withContext GatewayResult(error = "Максимальный размер файла — 30 МБ.")
    if (messageType !in setOf("image", "video", "audio", "file", "voice")) {
        return@withContext GatewayResult(error = "Неподдерживаемый тип вложения.")
    }
    val safeName = fileName.substringAfterLast('/').substringAfterLast('\\')
        .replace(Regex("[^\\p{L}\\p{N}._-]"), "_").take(90).ifBlank { "attachment" }
    val extension = safeName.substringAfterLast('.', "").takeIf { it.isNotBlank() }?.let { ".$it" }.orEmpty()
    val safeClientId = clientMessageId.replace(Regex("[^A-Za-z0-9-]"), "")
    if (safeClientId.length < 20) return@withContext GatewayResult(error = "Некорректный идентификатор сообщения.")
    val storagePath = "$chatId/$safeClientId$extension"
    val encodedPath = storagePath.split('/').joinToString("/") { enc(it) }
    val uploadUrl = projectUrl.trimEnd('/') + "/storage/v1/object/pulse-media/$encodedPath"
    // A previous attempt may have uploaded the deterministic object and failed before
    // inserting its message row. Check membership-protected Storage first so retrying
    // does not require UPDATE permission or create a duplicate object.
    fun storageRequest(method: String) = Request.Builder()
        .url(uploadUrl)
        .header("apikey", publishableKey)
        .header("Authorization", "Bearer ${session.accessToken}")
        .header("Content-Type", mimeType.ifBlank { "application/octet-stream" })
        .let { builder -> if (method == "HEAD") builder.head() else builder.post(bytes.toRequestBody((mimeType.ifBlank { "application/octet-stream" }).toMediaType())) }
        .build()
    val existingObject = try {
        client.newCall(storageRequest("HEAD")).execute().use { it.code in 200..299 }
    } catch (_: Exception) { false }
    if (!existingObject) {
        if (bytes.size > SupabaseGateway.TUS_THRESHOLD_BYTES || !resumableUploadUrl.isNullOrBlank()) {
            val tusResult = uploadStorageObjectResumable(
                session = session,
                storagePath = storagePath,
                mimeType = mimeType,
                bytes = bytes,
                initialUploadUrl = resumableUploadUrl,
                onProgress = onUploadProgress
            )
            if (tusResult.error != null) return@withContext GatewayResult(error = tusResult.error)
        } else {
            val uploadResult = try {
                client.newCall(storageRequest("POST")).execute().use { it.code to (it.body?.string().orEmpty()) }
            } catch (error: Exception) {
                0 to (error.message ?: "Ошибка загрузки файла")
            }
            if (uploadResult.first !in 200..299) {
                val appearedAfterRace = try {
                    client.newCall(storageRequest("HEAD")).execute().use { it.code in 200..299 }
                } catch (_: Exception) { false }
                if (!appearedAfterRace) return@withContext GatewayResult(error = errorMessage(uploadResult.second), statusCode = uploadResult.first)
            }
        }
    }

    if (viewOnce && messageType !in setOf("image", "video", "audio", "voice")) {
        return@withContext GatewayResult(error = "Режим «Просмотр один раз» доступен только для фото, видео и аудио.")
    }
    val messageBody = JSONObject()
        .put("chat_id", chatId)
        .put("sender_id", session.userId)
        .put("body", JSONObject.NULL)
        .put("message_type", messageType)
        .put("view_once", viewOnce)
        .put("client_message_id", safeClientId)
    if (!topicId.isNullOrBlank()) messageBody.put("topic_id", topicId)
    if (!threadRootId.isNullOrBlank()) messageBody.put("thread_root_id", threadRootId)
    val messageResponse = request(
        "POST", "rest/v1/messages?on_conflict=chat_id,sender_id,client_message_id&select=id,body,sender_id,created_at,message_type,client_message_id,topic_id,thread_root_id",
        session = session, body = messageBody,
        prefer = "resolution=ignore-duplicates,return=representation"
    )
    if (messageResponse.first !in 200..299) {
        return@withContext GatewayResult(error = errorMessage(messageResponse.second), statusCode = messageResponse.first)
    }
    var messageRow = runCatching { JSONArray(messageResponse.second).optJSONObject(0) }.getOrNull()
    if (messageRow == null) {
        val existing = request("GET", "rest/v1/messages?select=id,body,sender_id,created_at,message_type,client_message_id,topic_id,thread_root_id&chat_id=eq.${enc(chatId)}&sender_id=eq.${enc(session.userId)}&client_message_id=eq.${enc(safeClientId)}&limit=1", session = session)
        if (existing.first in 200..299) messageRow = runCatching { JSONArray(existing.second).optJSONObject(0) }.getOrNull()
    }
    val resolvedMessageRow = messageRow
        ?: return@withContext GatewayResult(error = "Файл загружен, но запись сообщения пока не подтверждена. Повторите отправку.")
    val messageUuid = resolvedMessageRow.optString("id")
    val attachmentBody = JSONObject()
        .put("message_id", messageUuid)
        .put("storage_path", storagePath)
        .put("file_name", safeName)
        .put("mime_type", mimeType)
        .put("size_bytes", bytes.size)
    val attachmentResponse = request(
        "POST", "rest/v1/message_attachments?on_conflict=message_id,storage_path",
        session = session, body = attachmentBody,
        prefer = "resolution=merge-duplicates,return=minimal"
    )
    if (attachmentResponse.first !in 200..299) {
        return@withContext GatewayResult(error = "Файл загружен, но не удалось сохранить его связь с сообщением: ${errorMessage(attachmentResponse.second)}", statusCode = attachmentResponse.first)
    }
    val attachment = AttachmentUi(
        id = "", storagePath = storagePath, fileName = safeName,
        mimeType = mimeType, sizeBytes = bytes.size.toLong()
    )
    GatewayResult(value = resolvedMessageRow.toCloudMessage(session.userId, messageSequence.getAndIncrement()).copy(attachment = attachment))
}

/** Uploads several media objects and creates exactly one message row for their album. */

suspend fun SupabaseGateway.sendAlbum(
    session: SupabaseSession,
    chatId: String,
    zipBytes: ByteArray,
    clientMessageId: String,
    initialUploadStates: Map<String, PendingAlbumUploadState> = emptyMap(),
    onUploadProgress: (suspend (String, String?, Long) -> Unit)? = null
): GatewayResult<MessageUi> = withContext(Dispatchers.IO) {
    val e2eState = isE2EChatActive(session, chatId)
    if (e2eState.error != null) return@withContext GatewayResult(error = e2eState.error, statusCode = e2eState.statusCode)
    if (e2eState.value == true) return@withContext GatewayResult(error = "Загрузка альбома заблокирована: клиентское E2E-шифрование медиа ещё не подключено.", statusCode = 409)
    if (zipBytes.isEmpty() || zipBytes.size > 30 * 1024 * 1024) return@withContext GatewayResult(error = "Альбом должен занимать не более 30 МБ.")
    val safeClientId = clientMessageId.replace(Regex("[^A-Za-z0-9-]"), "")
    if (safeClientId.length < 20) return@withContext GatewayResult(error = "Некорректный идентификатор альбома.")
    val entries = mutableListOf<Triple<String, String, ByteArray>>()
    var total = 0L
    try {
        java.util.zip.ZipInputStream(zipBytes.inputStream()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                if (entry.isDirectory) continue
                if (entries.size >= 10) return@withContext GatewayResult(error = "В одном альбоме может быть не более 10 файлов.")
                val safeName = entry.name.substringAfterLast('/').substringAfterLast('\\')
                    .replace(Regex("[^\\p{L}\\p{N}._-]"), "_").take(90).ifBlank { "media_${entries.size + 1}" }
                val bytes = input.readBytes()
                total += bytes.size
                if (bytes.isEmpty() || total > 30L * 1024L * 1024L) return@withContext GatewayResult(error = "Размер альбома превышает 30 МБ или содержит пустой файл.")
                val mime = when (safeName.substringAfterLast('.', "").lowercase()) {
                    "jpg", "jpeg" -> "image/jpeg"
                    "png" -> "image/png"
                    "webp" -> "image/webp"
                    "mp4", "m4v" -> "video/mp4"
                    "mov" -> "video/quicktime"
                    else -> "application/octet-stream"
                }
                if (!mime.startsWith("image/") && !mime.startsWith("video/")) return@withContext GatewayResult(error = "Альбомы поддерживают только фото и видео.")
                entries += Triple(safeName, mime, bytes)
                input.closeEntry()
            }
        }
    } catch (error: Exception) {
        return@withContext GatewayResult(error = "Не удалось прочитать альбом: ${error.message}")
    }
    if (entries.size !in 2..10) return@withContext GatewayResult(error = "Для альбома выберите от 2 до 10 фото или видео.")

    val attachmentUi = mutableListOf<AttachmentUi>()
    entries.forEachIndexed { index, (name, mime, bytes) ->
        val path = "$chatId/$safeClientId/${index + 1}_$name"
        val encoded = path.split('/').joinToString("/") { enc(it) }
        val url = projectUrl.trimEnd('/') + "/storage/v1/object/pulse-media/$encoded"
        val exists = runCatching { client.newCall(Request.Builder().url(url).header("apikey", publishableKey).header("Authorization", "Bearer ${session.accessToken}").head().build()).execute().use { it.code in 200..299 } }.getOrDefault(false)
        if (!exists) {
            val previous = initialUploadStates[path]
            if (bytes.size > SupabaseGateway.TUS_THRESHOLD_BYTES || previous != null) {
                val uploaded = uploadStorageObjectResumable(
                    session = session,
                    storagePath = path,
                    mimeType = mime,
                    bytes = bytes,
                    initialUploadUrl = previous?.uploadUrl,
                    onProgress = { uploadUrl, offset -> onUploadProgress?.invoke(path, uploadUrl, offset) }
                )
                if (uploaded.error != null) {
                    return@withContext GatewayResult(error = "Не удалось загрузить ${index + 1}-й файл альбома: ${uploaded.error}")
                }
            } else {
                val upload = runCatching {
                    client.newCall(Request.Builder().url(url).header("apikey", publishableKey).header("Authorization", "Bearer ${session.accessToken}")
                        .header("Content-Type", mime).header("x-upsert", "true").post(bytes.toRequestBody(mime.toMediaType())).build())
                        .execute().use { it.code to it.body?.string().orEmpty() }
                }.getOrElse { 0 to (it.message ?: "Ошибка загрузки") }
                if (upload.first !in 200..299) return@withContext GatewayResult(error = "Не удалось загрузить ${index + 1}-й файл альбома: ${errorMessage(upload.second)}")
            }
        }
        attachmentUi += AttachmentUi("", path, name, mime, bytes.size.toLong())
    }

    val body = JSONObject().put("chat_id", chatId).put("sender_id", session.userId).put("body", JSONObject.NULL)
        .put("message_type", "album").put("client_message_id", safeClientId)
    val inserted = request("POST", "rest/v1/messages?on_conflict=chat_id,sender_id,client_message_id&select=id,body,sender_id,created_at,message_type,client_message_id",
        session = session, body = body, prefer = "resolution=ignore-duplicates,return=representation")
    if (inserted.first !in 200..299) return@withContext GatewayResult(error = errorMessage(inserted.second), statusCode = inserted.first)
    var row = runCatching { JSONArray(inserted.second).optJSONObject(0) }.getOrNull()
    if (row == null) {
        val existing = request("GET", "rest/v1/messages?select=id,body,sender_id,created_at,message_type,client_message_id&chat_id=eq.${enc(chatId)}&sender_id=eq.${enc(session.userId)}&client_message_id=eq.${enc(safeClientId)}&limit=1", session = session)
        row = runCatching { JSONArray(existing.second).optJSONObject(0) }.getOrNull()
    }
    val resolved = row ?: return@withContext GatewayResult(error = "Файлы загружены, но сообщение альбома не подтверждено.")
    val messageId = resolved.optString("id")
    // The gateway's REST helper intentionally accepts a single JSONObject. Insert each
    // attachment independently; the deterministic storage path makes retries idempotent.
    for (attachment in attachmentUi) {
        val rowBody = JSONObject().put("message_id", messageId)
            .put("storage_path", attachment.storagePath)
            .put("file_name", attachment.fileName)
            .put("mime_type", attachment.mimeType)
            .put("size_bytes", attachment.sizeBytes)
        val attached = request("POST", "rest/v1/message_attachments?on_conflict=message_id,storage_path", session = session,
            body = rowBody, prefer = "resolution=merge-duplicates,return=minimal")
        if (attached.first !in 200..299) return@withContext GatewayResult(error = "Альбом загружен, но не удалось сохранить его состав: ${errorMessage(attached.second)}", statusCode = attached.first)
    }
    val message = resolved.toCloudMessage(session.userId, messageSequence.getAndIncrement()).copy(
        text = "Альбом · ${attachmentUi.size} файла", attachment = attachmentUi.firstOrNull(), attachments = attachmentUi
    )
    GatewayResult(value = message)
}


suspend fun SupabaseGateway.forwardAttachment(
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

suspend fun SupabaseGateway.createSignedAttachmentUrl(session: SupabaseSession, storagePath: String): GatewayResult<String> = withContext(Dispatchers.IO) {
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


suspend fun SupabaseGateway.searchProfiles(session: SupabaseSession, query: String): GatewayResult<List<CloudProfile>> = withContext(Dispatchers.IO) {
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

/** Loads account-wide notification categories; Supabase RPC makes them consistent across devices. */
