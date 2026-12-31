package com.pulse.messenger

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.compose.runtime.MutableState
import com.pulse.messenger.calls.CallController
import com.pulse.messenger.cloud.*
import com.pulse.messenger.data.AttachmentUi
import com.pulse.messenger.data.ChatUi
import com.pulse.messenger.data.DeliveryStatus
import com.pulse.messenger.data.EncryptedConversationCache
import com.pulse.messenger.data.LocalMessengerStore
import com.pulse.messenger.data.MessageReaction
import com.pulse.messenger.data.MessageUi
import com.pulse.messenger.data.PendingChatMutation
import com.pulse.messenger.data.PendingMessageOutbox
import com.pulse.messenger.data.PendingTextMessage
import com.pulse.messenger.data.OutboxSyncWorker
import com.pulse.messenger.location.awaitCurrentLocation
import com.pulse.messenger.media.MediaCacheManager
import com.pulse.messenger.media.MediaPreparation
import com.pulse.messenger.music.PulseMusicService
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.telephony.TelephonyManager
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.WebSocket

/**
 * Side-effect handlers used by ChatScreen. Keeping these operations out of the root
 * MessengerApp composable prevents one enormous Compose body from containing the
 * chat, media, offline queue and view-once control-flow graphs at the same time.
 */
internal class MessengerChatActions(
    private val context: Context,
    private val scope: CoroutineScope,
    private val chat: ChatUi,
    private val gateway: SupabaseGateway?,
    private val session: SupabaseSession?,
    private val cloudChatIds: Set<String>,
    private val outbox: PendingMessageOutbox,
    private val conversationCache: EncryptedConversationCache,
    private val mediaCache: MediaCacheManager,
    private val chats: MutableState<List<ChatUi>>,
    private val loadingOlderChatId: MutableState<String?>,
    private val hasOlderMessages: MutableState<Map<String, Boolean>>,
    private val groupCallCredentials: MutableState<GroupRoomToken?>,
    private val groupCallTitle: MutableState<String>,
    private val showAttachmentDialog: MutableState<Boolean>,
    private val forwardMessage: MutableState<MessageUi?>,
    private val ocrBusy: MutableState<Boolean>,
    private val ocrResult: MutableState<String?>,
    private val mediaCacheUsage: MutableState<Long>,
    private val mediaViewer: MutableState<MediaViewerContent?>,
    private val mediaViewerTempFile: MutableState<File?>,
    private val viewOnceTempFile: MutableState<File?>,
    private val viewOnceViewerActive: MutableState<Boolean>,
    private val viewOnceContentPresented: MutableState<Boolean>,
    private val pendingViewOnceCompletion: MutableState<PendingViewOnceCompletion?>,
    private val activeChatSocket: MutableState<WebSocket?>,
    private val typingStopJob: MutableState<Job?>,
    private val callController: CallController?,
    private val requestOutgoingCall: (String, String, Boolean) -> Unit,
    private val isRecordingVoice: Boolean,
    private val stopVoiceRecordingAndSend: () -> Unit,
    private val audioPermission: ActivityResultLauncher<String>,
    private val finishViewOnceViewer: () -> Unit
) {
    fun onConflictResolved() {
        val activeSession = session ?: return
        val activeGateway = gateway ?: return
        scope.launch {
            activeGateway.loadMessages(activeSession, chat.id).value?.let { refreshed ->
                chats.value = chats.value.map { current ->
                    if (current.id == chat.id) current.copy(messages = mergeMessageWindow(current.messages, refreshed))
                    else current
                }
            }
        }
    }

    fun onShareLocation() {
        val activeSession = session
        val activeGateway = gateway
        if (activeSession == null || activeGateway == null || chat.id !in cloudChatIds) {
            Toast.makeText(context, "Отправка геолокации доступна только в облачном чате.", Toast.LENGTH_LONG).show()
            return
        }
        scope.launch {
            try {
                val location = awaitCurrentLocation(context)
                if (location == null) {
                    Toast.makeText(context, "Не удалось получить текущее местоположение. Проверьте службы геолокации.", Toast.LENGTH_LONG).show()
                    return@launch
                }
                val sent = activeGateway.sendLocationMessage(
                    activeSession,
                    chat.id,
                    location.latitude,
                    location.longitude,
                    location.accuracy.toDouble()
                )
                val message = sent.value
                if (message != null) {
                    chats.value = chats.value.map { current ->
                        if (current.id == chat.id) current.copy(
                            lastMessage = "Местоположение",
                            time = message.time,
                            messages = current.messages + message
                        ) else current
                    }
                } else {
                    Toast.makeText(context, sent.error ?: "Не удалось отправить геолокацию.", Toast.LENGTH_LONG).show()
                }
            } catch (error: Exception) {
                Toast.makeText(context, error.message ?: "Ошибка получения местоположения.", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun onSendSticker(sticker: String) {
        val activeSession = session
        val activeGateway = gateway
        if (activeSession == null || activeGateway == null || chat.id !in cloudChatIds) {
            Toast.makeText(context, "Стикеры доступны в облачных чатах.", Toast.LENGTH_LONG).show()
            return
        }
        scope.launch {
            val sent = if (sticker.startsWith("pulse-gif-url:")) {
                activeGateway.sendGifFromUrl(activeSession, chat.id, sticker.removePrefix("pulse-gif-url:"))
            } else {
                activeGateway.sendStickerMessage(activeSession, chat.id, sticker)
            }
            val message = sent.value
            if (message != null) {
                chats.value = chats.value.map { current ->
                    if (current.id == chat.id) {
                        val lastMessage = when {
                            sticker.startsWith("pulse-gif-url:") -> "GIF"
                            sticker.startsWith("pulse-sticker:") -> "Стикер"
                            else -> "Стикер $sticker"
                        }
                        current.copy(lastMessage = lastMessage, time = message.time, messages = current.messages + message)
                    } else current
                }
            } else {
                Toast.makeText(context, sent.error ?: "Не удалось отправить стикер/GIF.", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun onCall(video: Boolean) {
        val peerId = chat.otherUserId
        if (callController == null || peerId.isNullOrBlank()) {
            Toast.makeText(context, "Для звонка нужен личный облачный чат с пользователем.", Toast.LENGTH_LONG).show()
        } else {
            requestOutgoingCall(peerId, chat.title, video)
        }
    }

    fun onReportMessage(message: MessageUi, reason: String) {
        val activeGateway = gateway ?: return
        val activeSession = session ?: return
        val messageId = message.serverId?.takeIf { it.isNotBlank() } ?: return
        if (chat.kind != com.pulse.messenger.data.ChatKind.GROUP) return
        scope.launch {
            val result = activeGateway.reportGroupMessage(activeSession, chat.id, messageId, reason)
            if (result.value != null) {
                Toast.makeText(context, "Жалоба отправлена модераторам.", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, result.error ?: "Не удалось отправить жалобу.", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun onGroupCall() {
        val activeGateway = gateway
        val activeSession = session
        if (activeGateway == null || activeSession == null || chat.kind != com.pulse.messenger.data.ChatKind.GROUP) {
            Toast.makeText(context, "Групповые звонки доступны в облачных групповых чатах.", Toast.LENGTH_LONG).show()
            return
        }
        scope.launch {
            val room = activeGateway.createGroupCallRoom(activeSession, chat.id)
            val roomValue = room.value
            if (!room.isSuccess || roomValue == null) {
                Toast.makeText(context, room.error ?: "Не удалось создать конференцию.", Toast.LENGTH_LONG).show()
                return@launch
            }
            val token = activeGateway.fetchGroupCallToken(activeSession, roomValue.id)
            val tokenValue = token.value
            if (token.isSuccess && tokenValue != null) {
                groupCallTitle.value = chat.title
                groupCallCredentials.value = tokenValue
            } else {
                Toast.makeText(context, token.error ?: "Не удалось получить токен конференции.", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun onSend(text: String, replyTo: MessageUi?) {
        val now = LocalMessengerStore.currentTime()
        val clientId = UUID.randomUUID().toString()
        val optimistic = MessageUi(
            id = System.currentTimeMillis(),
            text = text,
            time = now,
            isMine = true,
            read = false,
            deliveryStatus = if (session != null) DeliveryStatus.QUEUED else DeliveryStatus.SENDING,
            clientMessageId = clientId,
            replyToServerId = replyTo?.serverId,
            replyPreview = replyTo?.text
        )
        chats.value = chats.value.map { current ->
            if (current.id == chat.id) current.copy(
                lastMessage = text,
                time = now,
                unread = 0,
                messages = current.messages + optimistic
            ) else current
        }

        val activeSession = session
        if (gateway != null && activeSession != null && chat.id in cloudChatIds) {
            val queuedItem = PendingTextMessage(
                clientMessageId = clientId,
                chatId = chat.id,
                text = text,
                replyToServerId = replyTo?.serverId,
                createdAtEpochMs = System.currentTimeMillis()
            )
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        outbox.enqueue(activeSession.userId, queuedItem)
                        conversationCache.mergeMessages(activeSession.userId, chat.id, listOf(optimistic))
                    }
                    OutboxSyncWorker.enqueue(context)
                } catch (error: Exception) {
                    chats.value = chats.value.map { current ->
                        if (current.id == chat.id) current.copy(
                            messages = current.messages.filterNot { it.clientMessageId == clientId }
                        ) else current
                    }
                    Toast.makeText(context, "Не удалось сохранить сообщение в очередь: ${error.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun onLoadOlderMessages() {
        val activeSession = session ?: return
        val activeGateway = gateway ?: return
        val oldest = chat.messages.firstOrNull()?.createdAt ?: return
        if (loadingOlderChatId.value == chat.id || hasOlderMessages.value[chat.id] == false) return

        loadingOlderChatId.value = chat.id
        scope.launch {
            val older = activeGateway.loadOlderMessages(activeSession, chat.id, oldest)
            older.value?.let { page ->
                withContext(Dispatchers.IO) { conversationCache.mergeMessages(activeSession.userId, chat.id, page) }
                chats.value = chats.value.map { current ->
                    if (current.id == chat.id) {
                        val known = current.messages.mapNotNull { it.serverId }.toSet()
                        val uniqueOlder = page.filter { it.serverId == null || it.serverId !in known }
                        current.copy(messages = uniqueOlder + current.messages)
                    } else current
                }
                hasOlderMessages.value = hasOlderMessages.value + (chat.id to (page.size >= 50))
            }
            older.error?.let { error ->
                Toast.makeText(context, "Не удалось загрузить старые сообщения: $error", Toast.LENGTH_LONG).show()
            }
            loadingOlderChatId.value = null
        }
    }

    fun onLoadReplyMessage(replyServerId: String) {
        val activeSession = session
        val activeGateway = gateway
        if (activeGateway == null || activeSession == null) {
            Toast.makeText(context, "Переход доступен для облачных сообщений.", Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch {
            val loaded = activeGateway.loadMessageById(activeSession, chat.id, replyServerId)
            val message = loaded.value
            if (message != null) {
                chats.value = chats.value.map { current ->
                    if (current.id != chat.id) current
                    else {
                        val exists = current.messages.any { it.serverId == message.serverId }
                        if (exists) current
                        else current.copy(
                            messages = (current.messages + message)
                                .distinctBy { it.serverId ?: "local:${it.id}" }
                                .sortedWith(compareBy<MessageUi> { it.createdAt ?: "\uFFFF" }.thenBy { it.id })
                        )
                    }
                }
            } else {
                Toast.makeText(
                    context,
                    loaded.error ?: "Не удалось загрузить исходное сообщение.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    fun onSearchEntireChat(query: String, onFinished: (Boolean) -> Unit) {
        val activeSession = session
        val activeGateway = gateway
        if (activeGateway == null || activeSession == null) {
            Toast.makeText(context, "Поиск по всей истории доступен в облачных чатах.", Toast.LENGTH_LONG).show()
            onFinished(false)
            return
        }
        scope.launch {
            val result = activeGateway.searchChatMessages(activeSession, chat.id, query)
            result.value?.let { matches ->
                chats.value = chats.value.map { current ->
                    if (current.id != chat.id) current
                    else {
                        val known = current.messages.mapNotNull { it.serverId }.toSet()
                        val added = matches.filter { it.serverId == null || it.serverId !in known }
                        current.copy(
                            messages = (current.messages + added)
                                .distinctBy { it.serverId ?: "local:${it.id}" }
                                .sortedWith(compareBy<MessageUi> { it.createdAt ?: "\\uFFFF" }.thenBy { it.id })
                        )
                    }
                }
                Toast.makeText(
                    context,
                    if (matches.isEmpty()) "Совпадений во всей истории не найдено."
                    else "Загружено совпадений: ${matches.size}",
                    Toast.LENGTH_SHORT
                ).show()
            }
            result.error?.let { error ->
                Toast.makeText(context, "Ошибка поиска: $error", Toast.LENGTH_LONG).show()
            }
            onFinished(false)
        }
    }

    fun onAttachment() {
        if (session != null && chat.id in cloudChatIds) {
            showAttachmentDialog.value = true
        } else {
            Toast.makeText(context, "Вложения доступны в облачных чатах после входа в аккаунт.", Toast.LENGTH_LONG).show()
        }
    }

    private fun pauseBackgroundMusicIfEnabled(enabled: Boolean) {
        if (!enabled) return
        runCatching {
            context.startService(Intent(context, PulseMusicService::class.java).setAction(PulseMusicService.ACTION_PAUSE_PLAYBACK))
        }
    }

    private fun isAutoDownloadAllowedByNetwork(): Boolean {
        val prefs = PulseSettingsStore.load(context)
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return when {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> prefs.autoDownloadWifi
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> {
                val roaming = runCatching {
                    context.getSystemService(TelephonyManager::class.java)?.isNetworkRoaming == true
                }.getOrDefault(false)
                if (roaming) prefs.autoDownloadRoaming else prefs.autoDownloadMobile
            }
            else -> false
        }
    }

    fun onVoiceToggle() {
        if (isRecordingVoice) {
            stopVoiceRecordingAndSend()
        } else if (session == null || chat.id !in cloudChatIds) {
            Toast.makeText(context, "Голосовые сообщения доступны в облачных чатах.", Toast.LENGTH_LONG).show()
        } else {
            pauseBackgroundMusicIfEnabled(PulseSettingsStore.load(context).pauseMusicDuringVoiceRecording)
            audioPermission.launch(android.Manifest.permission.RECORD_AUDIO)
        }
    }

    fun onTypingChange(typing: Boolean) {
        val activeGateway = gateway ?: return
        val activeSession = session ?: return
        if (chat.id !in cloudChatIds) return
        activeGateway.sendTyping(activeChatSocket.value, chat.id, activeSession.userId, typing)
        if (typing) {
            typingStopJob.value?.cancel()
            typingStopJob.value = scope.launch {
                delay(1800L)
                activeGateway.sendTyping(activeChatSocket.value, chat.id, activeSession.userId, false)
            }
        }
    }

    fun onEditMessage(message: MessageUi, editedText: String) {
        if (PulseSettingsStore.load(context).spySaveEditHistory) {
            PulseLocalHistoryStore.record(context, "История правок", chat.title, message)
        }
        val activeGateway = gateway
        val activeSession = session
        val messageId = message.serverId?.takeIf { it.isNotBlank() }
        if (activeGateway == null || activeSession == null || messageId == null) {
            updateLocalMessage(message) { it.copy(text = editedText, edited = true) }
            return
        }
        scope.launch {
            val result = activeGateway.editMessage(activeSession, messageId, editedText)
            if (result.error == null) {
                activeGateway.loadMessages(activeSession, chat.id).value?.let { updated ->
                    replaceChatMessages(updated)
                }
            } else if (isRetryableNetworkError(result.error)) {
                withContext(Dispatchers.IO) {
                    outbox.enqueueMutation(activeSession.userId, PendingChatMutation(
                        operationId = UUID.randomUUID().toString(),
                        kind = "edit",
                        chatId = chat.id,
                        messageId = messageId,
                        text = editedText,
                        baseRevision = message.revision
                    ))
                }
                updateLocalMessage(message) { it.copy(text = editedText, edited = true) }
                OutboxSyncWorker.enqueue(context)
                Toast.makeText(context, "Изменение сохранено и отправится при восстановлении сети.", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "Не удалось изменить сообщение: ${result.error}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun onDeleteMessage(message: MessageUi) {
        if (PulseSettingsStore.load(context).spySaveDeletedMessages) {
            PulseLocalHistoryStore.record(context, "Удаление сообщения", chat.title, message)
        }
        val activeGateway = gateway
        val activeSession = session
        val messageId = message.serverId?.takeIf { it.isNotBlank() }
        if (activeGateway == null || activeSession == null || messageId == null) {
            updateLocalMessage(message) { it.copy(text = "Сообщение удалено", deleted = true, attachment = null) }
            return
        }
        scope.launch {
            val result = activeGateway.deleteMessage(activeSession, messageId)
            if (result.error == null) {
                activeGateway.loadMessages(activeSession, chat.id).value?.let { updated -> replaceChatMessages(updated) }
            } else if (isRetryableNetworkError(result.error)) {
                withContext(Dispatchers.IO) {
                    outbox.enqueueMutation(activeSession.userId, PendingChatMutation(
                        operationId = UUID.randomUUID().toString(),
                        kind = "delete",
                        chatId = chat.id,
                        messageId = messageId,
                        baseRevision = message.revision
                    ))
                }
                updateLocalMessage(message) { it.copy(text = "Сообщение удалено", deleted = true, attachment = null) }
                OutboxSyncWorker.enqueue(context)
                Toast.makeText(context, "Удаление сохранено и завершится при восстановлении сети.", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "Не удалось удалить сообщение: ${result.error}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun onModerateDeleteMessage(message: MessageUi) {
        if (PulseSettingsStore.load(context).spySaveDeletedMessages) {
            PulseLocalHistoryStore.record(context, "Модераторское удаление", chat.title, message)
        }
        val activeGateway = gateway ?: return
        val activeSession = session ?: return
        val messageId = message.serverId?.takeIf { it.isNotBlank() } ?: return
        scope.launch {
            val result = activeGateway.moderateDeleteGroupMessage(activeSession, chat.id, messageId)
            if (result.error == null) {
                activeGateway.loadMessages(activeSession, chat.id).value?.let { updated -> replaceChatMessages(updated) }
            } else {
                Toast.makeText(context, "Удаление отклонено: ${result.error}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun onReactMessage(message: MessageUi, emoji: String) {
        val activeGateway = gateway
        val activeSession = session
        val messageId = message.serverId?.takeIf { it.isNotBlank() }
        if (activeGateway == null || activeSession == null || messageId == null) {
            updateLocalReaction(message, emoji)
            return
        }
        scope.launch {
            val desired = message.reactions.firstOrNull { it.emoji == emoji }?.reactedByMe != true
            val result = activeGateway.setReactionState(activeSession, messageId, emoji, desired)
            if (result.error == null) {
                activeGateway.loadMessages(activeSession, chat.id).value?.let { updated -> replaceChatMessages(updated) }
            } else if (isRetryableNetworkError(result.error)) {
                withContext(Dispatchers.IO) {
                    outbox.enqueueMutation(activeSession.userId, PendingChatMutation(
                        operationId = UUID.randomUUID().toString(),
                        kind = "reaction",
                        chatId = chat.id,
                        messageId = messageId,
                        emoji = emoji,
                        desiredReactionState = desired,
                        baseRevision = message.revision
                    ))
                }
                updateLocalReaction(message, emoji, desired)
                OutboxSyncWorker.enqueue(context)
                Toast.makeText(context, "Реакция сохранена и отправится при восстановлении сети.", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "Реакция не отправлена: ${result.error}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun onPinMessage(message: MessageUi, pinned: Boolean) {
        val activeGateway = gateway
        val activeSession = session
        val messageId = message.serverId?.takeIf { it.isNotBlank() }
        if (activeGateway == null || activeSession == null || messageId == null) {
            updateLocalMessage(message) { it.copy(pinned = pinned) }
            return
        }
        scope.launch {
            val result = activeGateway.setPinned(activeSession, chat.id, messageId, pinned)
            if (result.error == null) {
                activeGateway.loadMessages(activeSession, chat.id).value?.let { updated -> replaceChatMessages(updated) }
            } else if (isRetryableNetworkError(result.error)) {
                withContext(Dispatchers.IO) {
                    outbox.enqueueMutation(activeSession.userId, PendingChatMutation(
                        operationId = UUID.randomUUID().toString(),
                        kind = "pin",
                        chatId = chat.id,
                        messageId = messageId,
                        pinned = pinned,
                        baseRevision = message.revision
                    ))
                }
                updateLocalMessage(message) { it.copy(pinned = pinned) }
                OutboxSyncWorker.enqueue(context)
                Toast.makeText(context, "Закрепление сохранено и применится при восстановлении сети.", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "Не удалось изменить закрепление: ${result.error}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun onForwardMessage(message: MessageUi) {
        forwardMessage.value = message
    }

    fun onIndexAttachment(attachment: AttachmentUi) {
        val activeGateway = gateway
        val activeSession = session
        if (activeGateway == null || activeSession == null) {
            Toast.makeText(context, "Индексация доступна только в облачном аккаунте.", Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch {
            ocrBusy.value = true
            var ocrTempFile: File? = null
            try {
                val resultText = if (attachment.mimeType.startsWith("audio/")) {
                    val transcript = activeGateway.transcribeAttachment(activeSession, attachment.storagePath)
                    transcript.value ?: error(transcript.error ?: "Не удалось распознать аудио")
                } else {
                    require(attachment.mimeType.startsWith("image/") || attachment.mimeType.equals("application/pdf", true)) {
                        "OCR поддерживает изображения и PDF."
                    }
                    val signed = activeGateway.createSignedAttachmentUrl(activeSession, attachment.storagePath)
                    val signedUrl = signed.value ?: error(signed.error ?: "Не удалось получить ссылку на вложение")
                    val cached = withContext(Dispatchers.IO) {
                        mediaCache.getCachedOrDownload(signedUrl, "${activeSession.userId}:${attachment.storagePath}")
                    }
                    ocrTempFile = cached
                    MediaPreparation.extractText(context, Uri.fromFile(cached), attachment.mimeType)
                }
                if (resultText.isBlank()) error("Текст не обнаружен.")
                val saved = activeGateway.saveAttachmentSearchText(
                    activeSession,
                    attachment.storagePath,
                    resultText,
                    if (attachment.mimeType.startsWith("audio/")) "transcription" else "ocr"
                )
                if (saved.error != null) error(saved.error)
                ocrResult.value = resultText
                Toast.makeText(context, "Текст вложения добавлен в поиск.", Toast.LENGTH_SHORT).show()
            } catch (error: Exception) {
                Toast.makeText(context, error.message ?: "Не удалось обработать вложение", Toast.LENGTH_LONG).show()
            } finally {
                withContext(Dispatchers.IO) { mediaCache.deletePlaintextTemp(ocrTempFile) }
                ocrBusy.value = false
            }
        }
    }

    fun onOpenAttachment(attachment: AttachmentUi) {
        val activeGateway = gateway
        val activeSession = session
        if (activeGateway == null || activeSession == null) {
            Toast.makeText(context, "Файл доступен только в облачном чате.", Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch {
            val link = activeGateway.createSignedAttachmentUrl(activeSession, attachment.storagePath)
            val url = link.value
            if (url == null) {
                Toast.makeText(context, "Не удалось получить файл: ${link.error}", Toast.LENGTH_LONG).show()
                return@launch
            }
            val previewable = attachment.mimeType.startsWith("image/") ||
                attachment.mimeType.startsWith("video/") || attachment.mimeType.startsWith("audio/")
            val pulsePrefs = PulseSettingsStore.load(context)
            if (pulsePrefs.pauseMusicOnMediaStart) pauseBackgroundMusicIfEnabled(true)
            val shouldCache = previewable && mediaCache.autoDownloadEnabled && isAutoDownloadAllowedByNetwork()
            val cached = if (shouldCache) runCatching {
                withContext(Dispatchers.IO) {
                    mediaCache.getCachedOrDownload(url, "${activeSession.userId}:${attachment.storagePath}")
                }
            }.getOrNull() else null
            val localUrl = cached?.let { Uri.fromFile(it).toString() } ?: url
            mediaCacheUsage.value = mediaCache.usageBytes()
            if (previewable) {
                mediaViewerTempFile.value?.let { oldFile ->
                    withContext(Dispatchers.IO) { mediaCache.deletePlaintextTemp(oldFile) }
                }
                mediaViewerTempFile.value = cached
                mediaViewer.value = MediaViewerContent(localUrl, attachment.fileName, attachment.mimeType)
            } else {
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(Uri.parse(url), attachment.mimeType)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(Intent.createChooser(intent, "Открыть вложение")) }
                    .onFailure {
                        Toast.makeText(context, "Нет приложения для открытия этого файла", Toast.LENGTH_LONG).show()
                    }
            }
        }
    }

    fun onOpenViewOnce(message: MessageUi, attachment: AttachmentUi) {
        val activeGateway = gateway
        val activeSession = session
        val messageId = message.serverId
        if (activeGateway == null || activeSession == null || messageId.isNullOrBlank()) {
            Toast.makeText(context, "Одноразовое медиа недоступно.", Toast.LENGTH_LONG).show()
            return
        }
        scope.launch {
            var acquiredLease: String? = null
            var openedFile: File? = null
            try {
                val claimed = activeGateway.claimViewOnceMessage(activeSession, messageId)
                val claim = claimed.value ?: error(claimed.error ?: "Просмотр уже использован.")
                acquiredLease = claim.leaseToken
                val downloaded = activeGateway.downloadViewOnceToTempFile(
                    activeSession,
                    messageId,
                    acquiredLease,
                    attachment.storagePath,
                    attachment.fileName,
                    context.cacheDir
                )
                val file = downloaded.value ?: error(downloaded.error ?: "Не удалось загрузить одноразовый файл.")
                openedFile = file
                // Open the viewer first and wait for an actual Compose frame. Only a file
                // that was actually displayed consumes the recipient's one-time opening.
                viewOnceTempFile.value?.delete()
                viewOnceContentPresented.value = false
                viewOnceTempFile.value = file
                viewOnceViewerActive.value = true
                (context as? Activity)?.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                if (claim.status == "claimed") {
                    pendingViewOnceCompletion.value = PendingViewOnceCompletion(
                        activeGateway,
                        activeSession,
                        messageId,
                        requireNotNull(acquiredLease)
                    )
                    acquiredLease = null
                }
                mediaViewer.value = MediaViewerContent(
                    Uri.fromFile(file).toString(),
                    attachment.fileName,
                    attachment.mimeType,
                    ephemeral = true
                )
            } catch (error: Exception) {
                if (acquiredLease != null) {
                    runCatching { activeGateway.releaseViewOnceClaim(activeSession, messageId, acquiredLease) }
                }
                openedFile?.let { file ->
                    if (viewOnceTempFile.value == file) {
                        mediaViewer.value = null
                        finishViewOnceViewer()
                    } else {
                        runCatching { file.delete() }
                    }
                }
                if (error is CancellationException) throw error
                Toast.makeText(context, error.message ?: "Не удалось открыть одноразовое медиа.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun replaceChatMessages(updated: List<MessageUi>) {
        chats.value = chats.value.map { current ->
            if (current.id == chat.id) current.copy(messages = mergeMessageWindow(current.messages, updated))
            else current
        }
    }

    private fun updateLocalMessage(message: MessageUi, transform: (MessageUi) -> MessageUi) {
        chats.value = chats.value.map { current ->
            if (current.id == chat.id) current.copy(
                messages = current.messages.map { if (it.id == message.id) transform(it) else it }
            ) else current
        }
    }

    private fun updateLocalReaction(message: MessageUi, emoji: String, desiredOverride: Boolean? = null) {
        val desired = desiredOverride ?: (message.reactions.firstOrNull { it.emoji == emoji }?.reactedByMe != true)
        chats.value = chats.value.map { current ->
            if (current.id != chat.id) current
            else current.copy(messages = current.messages.map { item ->
                if (item.id != message.id) item
                else {
                    val old = item.reactions.firstOrNull { it.emoji == emoji }
                    val next = when {
                        old == null && desired -> item.reactions + MessageReaction(emoji, 1, true)
                        old == null -> item.reactions
                        desired && !old.reactedByMe -> item.reactions.map { if (it == old) it.copy(count = it.count + 1, reactedByMe = true) else it }
                        !desired && old.reactedByMe && old.count <= 1 -> item.reactions - old
                        !desired && old.reactedByMe -> item.reactions.map { if (it == old) it.copy(count = it.count - 1, reactedByMe = false) else it }
                        else -> item.reactions
                    }
                    item.copy(reactions = next)
                }
            })
        }
    }
}
