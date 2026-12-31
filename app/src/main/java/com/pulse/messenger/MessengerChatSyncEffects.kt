package com.pulse.messenger

import android.content.Context
import android.os.Handler
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import com.pulse.messenger.cloud.*
import com.pulse.messenger.data.*
import com.pulse.messenger.media.MediaCacheManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.WebSocket

/** Owns inbox hydration, durable-outbox reconciliation, and chat Realtime lifecycle. */
@Composable
internal fun MessengerChatSyncEffects(
    context: Context,
    store: LocalMessengerStore,
    gateway: SupabaseGateway?,
    session: SupabaseSession?,
    chatsState: MutableState<List<ChatUi>>,
    selectedChatIdState: MutableState<String?>,
    cloudChatIdsState: MutableState<Set<String>>,
    hasOlderMessagesState: MutableState<Map<String, Boolean>>,
    outbox: PendingMessageOutbox,
    conversationCache: EncryptedConversationCache,
    mediaCache: MediaCacheManager,
    activeChatSocketState: MutableState<WebSocket?>,
    peerTypingState: MutableState<Boolean>,
    typingStopJobState: MutableState<kotlinx.coroutines.Job?>,
    ghostDontMarkRead: Boolean = false,
    scope: CoroutineScope,
    mainHandler: Handler
) {
    val chats = chatsState.value
    val selectedChatId = selectedChatIdState.value
    val cloudChatIds = cloudChatIdsState.value
    val selectedChat = chats.firstOrNull { it.id == selectedChatId }
    val selectedChatIsE2EProtected = selectedChat?.let {
        it.isE2EProtected || !it.isSecurityStateVerified
    } == true

    LaunchedEffect(chats, session?.userId) {
        if (session == null) store.saveChats(chats)
    }

    LaunchedEffect(session?.userId) {
        val active = session
        val api = gateway
        if (api != null && active != null) {
            OutboxSyncWorker.enqueue(context)
            ConversationCacheSyncWorker.enqueue(context)
            ConversationCacheSyncWorker.schedulePeriodic(context)
            val deliveredAll = api.markAllChatsDelivered(active)
            val result = api.loadChats(active)
            if (OutboxRetryPolicy.isRetryableNetworkError(deliveredAll.error)) {
                val remoteChatsForRetry = result.value
                if (remoteChatsForRetry != null) {
                    for (remoteChat in remoteChatsForRetry) {
                        withContext(Dispatchers.IO) {
                            outbox.enqueueMutation(active.userId, PendingChatMutation(
                                operationId = java.util.UUID.randomUUID().toString(),
                                kind = "delivered_chat",
                                chatId = remoteChat.id
                            ))
                        }
                    }
                }
                OutboxSyncWorker.enqueue(context)
            }

            val remoteChats = result.value
            if (remoteChats != null) {
                val hydrated = withContext(Dispatchers.IO) {
                    conversationCache.saveInbox(active.userId, remoteChats)
                    conversationCache.hydrateChats(active.userId, remoteChats)
                }
                val pending = withContext(Dispatchers.IO) {
                    outbox.pending(active.userId).filter { mutation ->
                        val lastError = mutation.lastError
                        lastError == null || !lastError.startsWith("E2E_BLOCKED:")
                    }
                }
                val mergedChats = mergePendingOutbox(hydrated, pending)
                chatsState.value = mergedChats
                conversationCache.saveInbox(active.userId, mergedChats)
                cloudChatIdsState.value = remoteChats.map { it.id }.toSet()
            }

            val error = result.error
            if (error != null) {
                Toast.makeText(context, "Не удалось загрузить облачные чаты: $error", Toast.LENGTH_LONG).show()
            }
        }
    }

    // WorkManager owns durable delivery. This foreground poll reconciles visible UI and
    // continues scheduling the worker after a user returns to the application.
    LaunchedEffect(session?.userId) {
        val active = session ?: return@LaunchedEffect
        val api = gateway ?: return@LaunchedEffect
        var lastChatRefreshAt = 0L
        while (true) {
            delay(15_000L)
            val currentChatId = selectedChatIdState.value
            val currentCloudChatIds = cloudChatIdsState.value
            if (currentChatId != null && currentChatId in currentCloudChatIds) {
                refreshCloudChatSafely(
                    context, api, active, currentChatId, false,
                    conversationCache, mediaCache, outbox, chatsState, hasOlderMessagesState
                )
            }

            if (System.currentTimeMillis() - lastChatRefreshAt >= 30_000L) {
                lastChatRefreshAt = System.currentTimeMillis()
                val refreshedInbox = api.loadChats(active)
                val refreshedChats = refreshedInbox.value
                if (refreshedChats != null) {
                    val hydrated = withContext(Dispatchers.IO) {
                        conversationCache.saveInbox(active.userId, refreshedChats)
                        conversationCache.hydrateChats(active.userId, refreshedChats)
                    }
                    val latestPending = withContext(Dispatchers.IO) {
                        outbox.pending(active.userId).filter { mutation ->
                            val lastError = mutation.lastError
                            lastError == null || !lastError.startsWith("E2E_BLOCKED:")
                        }
                    }
                    val mergedChats = mergePendingOutbox(hydrated, latestPending)
                    chatsState.value = mergedChats
                    withContext(Dispatchers.IO) { conversationCache.saveInbox(active.userId, mergedChats) }
                    cloudChatIdsState.value = refreshedChats.map { it.id }.toSet()
                } else {
                    // A previously verified cache is no longer sufficient after a failed
                    // server revalidation. Hide previews/history until the authenticated state
                    // check succeeds again; do not assume offline means non-E2E.
                    val verifiedCloudChatIds = cloudChatIdsState.value
                    val securedChats = chatsState.value.map { chat ->
                        if (chat.id in verifiedCloudChatIds) chat.copy(
                            isSecurityStateVerified = false,
                            messages = emptyList(),
                            lastMessage = "Подключитесь к сети для проверки безопасности",
                            unread = 0,
                            online = false
                        ) else chat
                    }
                    chatsState.value = securedChats
                    withContext(Dispatchers.IO) { conversationCache.saveInbox(active.userId, securedChats) }
                }
            }
        }
    }

    LaunchedEffect(
        selectedChatIdState.value,
        session?.userId,
        cloudChatIdsState.value,
        selectedChatIsE2EProtected,
        ghostDontMarkRead
    ) {
        val active = session
        val chatId = selectedChatIdState.value
        val api = gateway
        val knownCloudChats = cloudChatIdsState.value
        if (api != null && active != null && chatId != null && chatId in knownCloudChats && !selectedChatIsE2EProtected) {
            refreshCloudChatSafely(
                context, api, active, chatId, !ghostDontMarkRead,
                conversationCache, mediaCache, outbox, chatsState, hasOlderMessagesState
            )
        }
    }

    DisposableEffect(
        selectedChatIdState.value,
        session?.accessToken,
        cloudChatIdsState.value,
        selectedChatIsE2EProtected,
        ghostDontMarkRead
    ) {
        val chatId = selectedChatIdState.value
        val active = session
        val api = gateway
        val knownCloudChats = cloudChatIdsState.value
        val socket = if (api != null && active != null && chatId != null && chatId in knownCloudChats && !selectedChatIsE2EProtected) {
            api.observeChatMessages(active, chatId, onIncoming = { message ->
                // Realtime event payloads are not rendered directly. The guarded REST read
                // checks current E2E status before any message body enters UI or local cache.
                scope.launch {
                    if (message.messageType != "text") delay(650)
                    refreshCloudChatSafely(
                        context, api, active, chatId, !ghostDontMarkRead,
                        conversationCache, mediaCache, outbox, chatsState, hasOlderMessagesState
                    )
                }
            }, onReceiptsChanged = {
                scope.launch {
                    refreshCloudChatSafely(
                        context, api, active, chatId, false,
                        conversationCache, mediaCache, outbox, chatsState, hasOlderMessagesState
                    )
                }
            }, onTyping = { typing ->
                mainHandler.post { peerTypingState.value = typing }
            })
        } else null

        activeChatSocketState.value = socket
        peerTypingState.value = false
        onDispose {
            typingStopJobState.value?.cancel()
            typingStopJobState.value = null
            if (active != null && chatId != null && api != null) {
                api.sendTyping(socket, chatId, active.userId, false)
            }
            socket?.close(1000, "chat closed")
            if (activeChatSocketState.value === socket) activeChatSocketState.value = null
        }
    }
}

private suspend fun refreshCloudChatSafely(
    context: Context,
    gateway: SupabaseGateway,
    activeSession: SupabaseSession,
    chatId: String,
    markRead: Boolean,
    conversationCache: EncryptedConversationCache,
    mediaCache: MediaCacheManager,
    outbox: PendingMessageOutbox,
    chatsState: MutableState<List<ChatUi>>,
    hasOlderMessagesState: MutableState<Map<String, Boolean>>
) {
    val result = gateway.loadMessages(activeSession, chatId)
    if (result.statusCode == 409) {
        // The server activated E2E since the last inbox snapshot. Purge old plaintext
        // before rendering any result from the previously cached conversation.
        val cachedBeforePurge = withContext(Dispatchers.IO) {
            conversationCache.loadMessages(activeSession.userId, chatId)
        }
        val paths = cachedBeforePurge.flatMap { message ->
            (message.attachments + listOfNotNull(message.attachment)).map { it.storagePath }
        }.toSet()
        withContext(Dispatchers.IO) {
            conversationCache.clearChat(activeSession.userId, chatId)
            mediaCache.clearStoragePaths(paths)
        }
        chatsState.value = chatsState.value.map { current ->
            if (current.id == chatId) current.copy(
                isE2EProtected = true,
                isSecurityStateVerified = true,
                messages = emptyList(),
                lastMessage = "Сообщения защищены E2E",
                unread = 0
            ) else current
        }
        withContext(Dispatchers.IO) { conversationCache.saveInbox(activeSession.userId, chatsState.value) }
        return
    }

    val remoteMessages = result.value
    if (remoteMessages == null) {
        // An offline cache is not enough to prove the latest E2E state: hide it until
        // an authenticated server read succeeds again.
        chatsState.value = chatsState.value.map { current ->
            if (current.id == chatId) current.copy(
                isSecurityStateVerified = false,
                messages = emptyList(),
                lastMessage = "Подключитесь к сети для проверки безопасности",
                unread = 0,
                online = false
            ) else current
        }
        withContext(Dispatchers.IO) { conversationCache.saveInbox(activeSession.userId, chatsState.value) }
        return
    }

    val cacheMerged = withContext(Dispatchers.IO) {
        conversationCache.mergeMessages(activeSession.userId, chatId, remoteMessages)
    }
    val queued = withContext(Dispatchers.IO) {
        outbox.pending(activeSession.userId).filter { mutation ->
            mutation.chatId == chatId && (mutation.lastError?.startsWith("E2E_BLOCKED:") != true)
        }
    }
    val merged = mergeMessageWindow(cacheMerged, queued.map { it.toPendingMessageUi() })
    hasOlderMessagesState.value = hasOlderMessagesState.value + (chatId to (remoteMessages.size >= 50))
    val updatedChats = chatsState.value.map { current ->
        if (current.id == chatId) current.copy(
            isE2EProtected = false,
            isSecurityStateVerified = true,
            messages = merged,
            lastMessage = merged.lastOrNull()?.text ?: "Нет сообщений",
            time = merged.lastOrNull()?.time ?: current.time
        ) else current
    }
    chatsState.value = updatedChats
    withContext(Dispatchers.IO) { conversationCache.saveInbox(activeSession.userId, updatedChats) }

    if (markRead) {
        val readResult = gateway.markChatRead(activeSession, chatId)
        if (OutboxRetryPolicy.isRetryableNetworkError(readResult.error)) {
            withContext(Dispatchers.IO) {
                outbox.enqueueMutation(activeSession.userId, PendingChatMutation(
                    operationId = java.util.UUID.randomUUID().toString(),
                    kind = "read_chat",
                    chatId = chatId
                ))
            }
            OutboxSyncWorker.enqueue(context)
        }
    }
}
