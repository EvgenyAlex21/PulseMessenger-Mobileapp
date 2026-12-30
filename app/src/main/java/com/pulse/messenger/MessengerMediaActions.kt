package com.pulse.messenger

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.media.MediaRecorder
import android.widget.Toast
import android.os.Build
import androidx.compose.runtime.MutableState
import com.pulse.messenger.cloud.SupabaseGateway
import com.pulse.messenger.cloud.SupabaseSession
import com.pulse.messenger.data.ChatUi
import com.pulse.messenger.data.DeliveryStatus
import com.pulse.messenger.data.LocalMessengerStore
import com.pulse.messenger.data.MessageUi
import com.pulse.messenger.data.PendingMessageOutbox
import com.pulse.messenger.data.PendingTextMessage
import com.pulse.messenger.data.OutboxSyncWorker
import com.pulse.messenger.media.MediaPreparation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal class MessengerMediaActions(
    private val context: Context,
    private val gateway: SupabaseGateway?,
    private val session: SupabaseSession?,
    private val cloudChatIds: Set<String>,
    private val scope: CoroutineScope,
    private val outbox: PendingMessageOutbox,
    private val chatsState: MutableState<List<ChatUi>>,
    private val selectedChatIdState: MutableState<String?>,
    private val attachmentUploadBusyState: MutableState<Boolean>,
    private val attachmentViewOnceState: MutableState<Boolean>,
    private val isRecordingVoiceState: MutableState<Boolean>,
    private val voiceRecorderState: MutableState<MediaRecorder?>,
    private val voiceOutputFileState: MutableState<File?>
) {
    private var chats: List<ChatUi>
        get() = chatsState.value
        set(value) { chatsState.value = value }
    private var attachmentUploadBusy: Boolean
        get() = attachmentUploadBusyState.value
        set(value) { attachmentUploadBusyState.value = value }
    private val attachmentViewOnce: Boolean get() = attachmentViewOnceState.value
    private var isRecordingVoice: Boolean
        get() = isRecordingVoiceState.value
        set(value) { isRecordingVoiceState.value = value }
    private var voiceRecorder: MediaRecorder?
        get() = voiceRecorderState.value
        set(value) { voiceRecorderState.value = value }
    private var voiceOutputFile: File?
        get() = voiceOutputFileState.value
        set(value) { voiceOutputFileState.value = value }
    private val selectedChatId: String? get() = selectedChatIdState.value

fun uploadSelectedUri(uri: Uri, chatId: String) {
    if (gateway == null || session == null || chatId !in cloudChatIds) {
        Toast.makeText(context, "Отправка файлов доступна в облачном чате после входа в аккаунт.", Toast.LENGTH_LONG).show()
        return
    }
    scope.launch {
        attachmentUploadBusy = true
        var preparedFile: File? = null
        try {
            val providerMime = context.contentResolver.getType(uri)
            val originalName = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: "attachment"
            val sourceMime = MediaPreparation.resolveMimeType(providerMime, originalName)
            val prepared = when {
                sourceMime.startsWith("image/") -> MediaPreparation.prepareImage(context, uri)
                sourceMime.startsWith("video/") -> MediaPreparation.prepareVideo(context, uri)
                else -> null
            }
            preparedFile = prepared?.file
            val mime = prepared?.mimeType ?: sourceMime
            val fileName = when {
                prepared == null -> originalName
                mime.startsWith("image/") -> originalName.substringBeforeLast('.', "photo") + ".jpg"
                else -> originalName.substringBeforeLast('.', "video") + "_compressed.mp4"
            }
            val declaredSize = if (prepared != null) prepared.file.length() else try {
                withContext(Dispatchers.IO) { context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } } ?: -1L
            } catch (_: Exception) { -1L }
            if (declaredSize > MediaPreparation.MAX_ATTACHMENT_BYTES) throw IllegalArgumentException("После сжатия файл всё ещё превышает лимит 30 МБ.")
            val bytes = if (prepared != null) {
                if (prepared.file.length() > MediaPreparation.MAX_ATTACHMENT_BYTES) {
                    throw IllegalArgumentException("После подготовки файл превышает лимит 30 МБ.")
                }
                withContext(Dispatchers.IO) { prepared.file.readBytes() }
            } else {
                MediaPreparation.readUriBytesBounded(context, uri, MediaPreparation.MAX_ATTACHMENT_BYTES)
            }
            if (bytes.size.toLong() > MediaPreparation.MAX_ATTACHMENT_BYTES) {
                throw IllegalArgumentException("Максимальный размер вложения — 30 МБ.")
            }
            val type = when {
                mime.startsWith("image/") -> "image"
                mime.startsWith("video/") -> "video"
                mime.startsWith("audio/") -> "audio"
                else -> "file"
            }
            val clientId = UUID.randomUUID().toString()
            val queued = PendingTextMessage(
                clientMessageId = clientId, chatId = chatId, text = "", replyToServerId = null,
                createdAtEpochMs = System.currentTimeMillis(), attachmentName = fileName,
                attachmentMimeType = mime, attachmentMessageType = type,
                viewOnce = attachmentViewOnce && type in setOf("image", "video", "audio", "voice")
            )
            withContext(Dispatchers.IO) { outbox.enqueueAttachment(session.userId, queued, bytes) }
            val preview = when (type) { "image" -> if (queued.viewOnce) "Фото · просмотр один раз" else "Фотография"; "video" -> if (queued.viewOnce) "Видео · просмотр один раз" else "Видео"; "audio" -> if (queued.viewOnce) "Аудио · просмотр один раз" else "Аудио"; else -> fileName }
            val optimistic = MessageUi(
                id = queued.createdAtEpochMs, text = preview, time = LocalMessengerStore.currentTime(),
                isMine = true, read = false, deliveryStatus = DeliveryStatus.QUEUED, messageType = type,
                clientMessageId = clientId,
                viewOnce = queued.viewOnce
            )
            chats = chats.map { current -> if (current.id == chatId) current.copy(
                lastMessage = preview, time = optimistic.time,
                messages = mergeMessageWindow(current.messages, listOf(optimistic))
            ) else current }
            OutboxSyncWorker.enqueue(context)
            Toast.makeText(context, "Файл подготовлен и отправляется в фоне.", Toast.LENGTH_SHORT).show()
        } catch (error: Exception) {
            Toast.makeText(context, error.message ?: "Ошибка подготовки файла", Toast.LENGTH_LONG).show()
        } finally {
            preparedFile?.delete()
            attachmentUploadBusy = false
        }
    }
}

fun uploadAlbumUris(uris: List<Uri>, chatId: String) {
    if (uris.size == 1) { uploadSelectedUri(uris.first(), chatId); return }
    if (uris.size !in 2..10) {
        Toast.makeText(context, "Выберите от 2 до 10 фото или видео.", Toast.LENGTH_LONG).show()
        return
    }
    if (gateway == null || session == null || chatId !in cloudChatIds) {
        Toast.makeText(context, "Альбомы доступны только в облачном чате.", Toast.LENGTH_LONG).show()
        return
    }
    scope.launch {
        attachmentUploadBusy = true
        val temporaryFiles = mutableListOf<File>()
        try {
            val zipped = ByteArrayOutputStream()
            ZipOutputStream(zipped).use { zip ->
                uris.forEachIndexed { index, uri ->
                    val providerMime = context.contentResolver.getType(uri)
                    val originalName = runCatching {
                        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                            if (cursor.moveToFirst()) cursor.getString(0) else null
                        }
                    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "media_${index + 1}"
                    val sourceMime = MediaPreparation.resolveMimeType(providerMime, originalName)
                    val prepared = when {
                        sourceMime.startsWith("image/") -> MediaPreparation.prepareImage(context, uri)
                        sourceMime.startsWith("video/") -> MediaPreparation.prepareVideo(context, uri)
                        else -> throw IllegalArgumentException("Альбомы поддерживают только фото и видео поддерживаемых Android форматов.")
                    }
                    temporaryFiles += prepared.file
                    val ext = if (prepared.mimeType == "image/jpeg") "jpg" else "mp4"
                    val safeName = originalName.substringBeforeLast('.', "media_${index + 1}").replace(Regex("[^\\p{L}\\p{N}._-]"), "_").take(60)
                    if (prepared.file.length() > MediaPreparation.MAX_ATTACHMENT_BYTES ||
                        zipped.size().toLong() + prepared.file.length() > MediaPreparation.MAX_ATTACHMENT_BYTES) {
                        throw IllegalArgumentException("Суммарный размер альбома превышает лимит 30 МБ.")
                    }
                    val bytes = withContext(Dispatchers.IO) { prepared.file.readBytes() }
                    if (zipped.size().toLong() + bytes.size.toLong() > MediaPreparation.MAX_ATTACHMENT_BYTES) {
                        throw IllegalArgumentException("Суммарный размер альбома превышает лимит 30 МБ.")
                    }
                    zip.putNextEntry(ZipEntry("${index + 1}_${safeName}.$ext"))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
            val archive = zipped.toByteArray()
            if (archive.size.toLong() > MediaPreparation.MAX_ATTACHMENT_BYTES) throw IllegalArgumentException("Сжатый альбом превышает лимит 30 МБ.")
            val clientId = UUID.randomUUID().toString()
            val queued = PendingTextMessage(
                clientMessageId = clientId, chatId = chatId, text = "", replyToServerId = null,
                createdAtEpochMs = System.currentTimeMillis(), attachmentName = "pulse_album.zip",
                attachmentMimeType = "application/zip", attachmentMessageType = "album"
            )
            withContext(Dispatchers.IO) { outbox.enqueueAttachment(session.userId, queued, archive) }
            val optimistic = MessageUi(
                id = queued.createdAtEpochMs, text = "Альбом · ${uris.size} файла", time = LocalMessengerStore.currentTime(),
                isMine = true, read = false, deliveryStatus = DeliveryStatus.QUEUED, messageType = "album", clientMessageId = clientId
            )
            chats = chats.map { current -> if (current.id == chatId) current.copy(
                lastMessage = optimistic.text, time = optimistic.time,
                messages = mergeMessageWindow(current.messages, listOf(optimistic))
            ) else current }
            OutboxSyncWorker.enqueue(context)
            Toast.makeText(context, "Альбом сохранён и отправляется как одно сообщение.", Toast.LENGTH_SHORT).show()
        } catch (error: Exception) {
            Toast.makeText(context, error.message ?: "Не удалось подготовить альбом", Toast.LENGTH_LONG).show()
        } finally {
            temporaryFiles.forEach { it.delete() }
            attachmentUploadBusy = false
        }
    }
}

fun startVoiceRecording() {
    try {
        val output = File(context.cacheDir, "pulse_voice_${System.currentTimeMillis()}.m4a")
        val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
        voiceRecorder = recorder
        voiceOutputFile = output
        recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
        recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        recorder.setAudioEncodingBitRate(96_000)
        recorder.setAudioSamplingRate(44_100)
        recorder.setOutputFile(output.absolutePath)
        recorder.prepare()
        recorder.start()
        isRecordingVoice = true
        Toast.makeText(context, "Идёт запись голосового сообщения…", Toast.LENGTH_SHORT).show()
    } catch (error: Exception) {
        runCatching { voiceRecorder?.release() }
        voiceOutputFile?.delete()
        voiceRecorder = null
        voiceOutputFile = null
        isRecordingVoice = false
        Toast.makeText(context, "Не удалось начать запись: ${error.message}", Toast.LENGTH_LONG).show()
    }
}

fun stopVoiceRecordingAndSend() {
    val output = voiceOutputFile
    val recorder = voiceRecorder
    voiceRecorder = null
    voiceOutputFile = null
    isRecordingVoice = false
    try {
        recorder?.stop()
    } catch (_: RuntimeException) {
        Toast.makeText(context, "Запись слишком короткая и не сохранена", Toast.LENGTH_SHORT).show()
        output?.delete()
    } finally {
        runCatching { recorder?.release() }
    }
    val chatId = selectedChatId
    if (output != null && output.exists() && output.length() > 0 && chatId != null) {
        if (gateway != null && session != null && chatId in cloudChatIds) {
            scope.launch {
                attachmentUploadBusy = true
                try {
                    val voiceBytes = withContext(Dispatchers.IO) { output.readBytes() }
                    val clientId = UUID.randomUUID().toString()
                    val queued = PendingTextMessage(
                        clientMessageId = clientId, chatId = chatId, text = "", replyToServerId = null,
                        createdAtEpochMs = System.currentTimeMillis(), attachmentName = output.name,
                        attachmentMimeType = "audio/mp4", attachmentMessageType = "voice"
                    )
                    withContext(Dispatchers.IO) { outbox.enqueueAttachment(session.userId, queued, voiceBytes) }
                    val optimistic = MessageUi(
                        id = queued.createdAtEpochMs, text = "Голосовое сообщение", time = LocalMessengerStore.currentTime(),
                        isMine = true, read = false, deliveryStatus = DeliveryStatus.QUEUED,
                        messageType = "voice", clientMessageId = clientId
                    )
                    chats = chats.map { current -> if (current.id == chatId) current.copy(
                        lastMessage = "Голосовое сообщение", time = optimistic.time,
                        messages = mergeMessageWindow(current.messages, listOf(optimistic))
                    ) else current }
                    OutboxSyncWorker.enqueue(context)
                    Toast.makeText(context, "Голосовое сообщение сохранено в зашифрованную очередь и отправляется в фоне.", Toast.LENGTH_SHORT).show()
                } catch (error: Exception) {
                    Toast.makeText(context, "Не удалось сохранить голосовое сообщение: ${error.message}", Toast.LENGTH_LONG).show()
                } finally {
                    attachmentUploadBusy = false
                    output.delete()
                }
            }
        } else {
            Toast.makeText(context, "Голосовые сообщения требуют входа и облачного чата.", Toast.LENGTH_LONG).show()
            output.delete()
        }
    }
}
}
