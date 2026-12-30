package com.pulse.messenger.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.pulse.messenger.BuildConfig
import com.pulse.messenger.cloud.SecureSessionStore
import com.pulse.messenger.cloud.SupabaseGateway
import com.pulse.messenger.cloud.SessionRefreshCoordinator
import com.pulse.messenger.cloud.SessionRefreshOutcome
import java.util.concurrent.TimeUnit

/** Persistent outbox drain. WorkManager resumes after process death and waits for connectivity. */
class OutboxSyncWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val sessionStore = SecureSessionStore(applicationContext)
        var session = sessionStore.read() ?: return Result.success()
        val outbox = PendingMessageOutbox(applicationContext)
        val api = SupabaseGateway(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_PUBLISHABLE_KEY)
        if (!api.isConfigured) return Result.failure()

        when (val refresh = SessionRefreshCoordinator.refreshIfNeeded(
            gateway = api,
            store = sessionStore,
            expected = session
        )) {
            is SessionRefreshOutcome.Active -> session = refresh.session
            is SessionRefreshOutcome.Retryable -> {
                // Do not drain authenticated work with an expired token. Keep the queue intact.
                if (session.expiresAtEpochSeconds * 1000L <= System.currentTimeMillis() + 60_000L) return Result.retry()
            }
            SessionRefreshOutcome.SignedOut, SessionRefreshOutcome.Superseded -> return Result.success()
        }

        val pending = outbox.pending(session.userId)
        val pendingMutations = outbox.pendingMutations(session.userId)
        if (pending.isEmpty() && pendingMutations.isEmpty()) return Result.success()
        var nextRetryAt = Long.MAX_VALUE
        var failed = false
        for (item in pending) {
            val now = System.currentTimeMillis()
            if (item.nextAttemptAtEpochMs > now) {
                nextRetryAt = minOf(nextRetryAt, item.nextAttemptAtEpochMs)
                continue
            }
            val result = if (!item.attachmentName.isNullOrBlank()) {
                val bytes = outbox.readAttachment(session.userId, item)
                if (bytes == null) {
                    outbox.defer(session.userId, item.clientMessageId, "Локальная копия вложения недоступна.")
                    failed = true
                    outbox.pending(session.userId).firstOrNull { it.clientMessageId == item.clientMessageId }
                        ?.let { nextRetryAt = minOf(nextRetryAt, it.nextAttemptAtEpochMs) }
                    continue
                }
                if (item.attachmentMessageType == "album") {
                    api.sendAlbum(
                        session = session,
                        chatId = item.chatId,
                        zipBytes = bytes,
                        clientMessageId = item.clientMessageId,
                        initialUploadStates = item.albumUploadStates,
                        onUploadProgress = { path, url, offset ->
                            outbox.saveAlbumUploadState(session.userId, item.clientMessageId, path, url, offset)
                        }
                    )
                } else api.sendAttachment(
                    session = session,
                    chatId = item.chatId,
                    fileName = item.attachmentName,
                    mimeType = item.attachmentMimeType ?: "application/octet-stream",
                    bytes = bytes,
                    messageType = item.attachmentMessageType ?: "file",
                    viewOnce = item.viewOnce,
                    clientMessageId = item.clientMessageId,
                    topicId = item.topicId,
                    threadRootId = item.threadRootId,
                    resumableUploadUrl = item.resumableUploadUrl,
                    onUploadProgress = { url, offset ->
                        outbox.saveUploadState(session.userId, item.clientMessageId, url, offset)
                    }
                )
            } else {
                api.sendMessage(
                    session = session,
                    chatId = item.chatId,
                    text = item.text,
                    replyToServerId = item.replyToServerId,
                    clientMessageId = item.clientMessageId,
                    topicId = item.topicId,
                    threadRootId = item.threadRootId
                )
            }
            if (result.value != null) {
                outbox.remove(session.userId, item.clientMessageId)
            } else {
                outbox.defer(session.userId, item.clientMessageId, result.error)
                failed = true
                outbox.pending(session.userId).firstOrNull { it.clientMessageId == item.clientMessageId }
                    ?.let { nextRetryAt = minOf(nextRetryAt, it.nextAttemptAtEpochMs) }
            }
        }
        // Mutations use explicit desired state (especially reactions), never toggle semantics,
        // so a retry after a lost response cannot undo a successfully applied operation.
        // Several locally queued group operations may intentionally follow one another. Once
        // the first operation has passed its base-revision check, carry its returned revision
        // forward for later operations in this same ordered drain.
        val knownChatRevisions = mutableMapOf<String, Long>()
        val blockedChats = mutableSetOf<String>()
        for (mutation in outbox.pendingMutations(session.userId)) {
            val now = System.currentTimeMillis()
            if (mutation.chatId in blockedChats) {
                if (mutation.nextAttemptAtEpochMs > now) nextRetryAt = minOf(nextRetryAt, mutation.nextAttemptAtEpochMs)
                continue
            }
            if (mutation.nextAttemptAtEpochMs > now) {
                blockedChats += mutation.chatId
                nextRetryAt = minOf(nextRetryAt, mutation.nextAttemptAtEpochMs)
                continue
            }
            val result = when (mutation.kind) {
                "edit", "delete", "reaction", "pin", "chat_settings" -> {
                    val payload = mutation.payloadJson?.let { runCatching { org.json.JSONObject(it) }.getOrNull() } ?: org.json.JSONObject().apply {
                        if (!mutation.messageId.isNullOrBlank()) put("message_id", mutation.messageId)
                        mutation.text?.let { put("body", it) }
                        mutation.emoji?.let { put("emoji", it) }
                        mutation.desiredReactionState?.let { put("desired", it) }
                        mutation.pinned?.let { put("pinned", it) }
                        mutation.archived?.let { put("is_archived", it) }
                        mutation.favorite?.let { put("is_favorite", it) }
                        mutation.folderName?.let { put("folder_name", it) }
                        put("is_pinned", mutation.pinned == true)
                    }
                    val messageMutation = mutation.kind in setOf("edit", "delete", "reaction", "pin")
                    val baseRevision = if (messageMutation) mutation.baseRevision else (knownChatRevisions[mutation.chatId] ?: mutation.baseRevision)
                    if (!messageMutation && baseRevision != null && baseRevision != mutation.baseRevision) {
                        outbox.updateMutationBaseRevision(session.userId, mutation.operationId, baseRevision)
                    }
                    api.applyOfflineChatOperation(session, mutation.operationId, mutation.chatId, mutation.kind, payload, baseRevision)
                        .let { result ->
                            if (result.value?.status == "conflict") com.pulse.messenger.cloud.GatewayResult(error = "CONFLICT: серверная версия изменилась (revision=${result.value.revision}). Откройте элемент и подтвердите повторное применение.")
                            else if (result.error == null) {
                                if (!messageMutation && result.value?.revision != null) knownChatRevisions[mutation.chatId] = result.value.revision
                                com.pulse.messenger.cloud.GatewayResult(value = Unit)
                            } else com.pulse.messenger.cloud.GatewayResult(error = result.error)
                        }
                }
                "read_chat" -> api.markChatRead(session, mutation.chatId)
                "delivered_chat" -> api.markChatDelivered(session, mutation.chatId)
                "group_member_role", "group_member_remove", "group_rename", "group_permissions", "group_invite_revoke", "retention_policy" -> {
                    val payload = runCatching { org.json.JSONObject(mutation.payloadJson ?: "{}") }.getOrNull()
                    val baseRevision = knownChatRevisions[mutation.chatId] ?: mutation.baseRevision
                    if (baseRevision != null && baseRevision != mutation.baseRevision) {
                        outbox.updateMutationBaseRevision(session.userId, mutation.operationId, baseRevision)
                    }
                    if (payload == null) com.pulse.messenger.cloud.GatewayResult(error = "Повреждено содержимое отложенной операции.")
                    else api.applyOfflineChatOperation(session, mutation.operationId, mutation.chatId, mutation.kind, payload, baseRevision)
                        .let { result ->
                            if (result.value?.status == "conflict") com.pulse.messenger.cloud.GatewayResult(error = "CONFLICT: серверная версия группы изменилась (revision=${result.value.revision}). Откройте настройки группы и повторите изменение.")
                            else if (result.error == null) {
                                if (result.value?.revision != null) knownChatRevisions[mutation.chatId] = result.value.revision
                                com.pulse.messenger.cloud.GatewayResult(value = Unit)
                            } else com.pulse.messenger.cloud.GatewayResult(error = result.error)
                        }
                }
                else -> null
            }
            if (result?.error == null) outbox.removeMutation(session.userId, mutation.operationId)
            else {
                if (result.error?.startsWith("CONFLICT:") == true) outbox.markMutationConflict(session.userId, mutation.operationId, result.error)
                else outbox.deferMutation(session.userId, mutation.operationId, result.error)
                blockedChats += mutation.chatId
                failed = true
                outbox.pendingMutations(session.userId).firstOrNull { it.operationId == mutation.operationId }
                    ?.let { nextRetryAt = minOf(nextRetryAt, it.nextAttemptAtEpochMs) }
            }
        }
        val remaining = outbox.pending(session.userId)
        val remainingMutations = outbox.pendingMutations(session.userId)
        if (remaining.isNotEmpty() || remainingMutations.isNotEmpty()) {
            val earliest = (remaining.map { it.nextAttemptAtEpochMs } + remainingMutations.map { it.nextAttemptAtEpochMs }).minOrNull() ?: nextRetryAt
            val delayMs = (earliest - System.currentTimeMillis()).coerceAtLeast(15_000L)
            enqueue(applicationContext, delayMs)
        }
        return if (failed) Result.success() else Result.success()
    }

    companion object {
        private const val UNIQUE_NAME = "pulse-message-outbox"
        fun enqueue(context: Context, delayMs: Long = 0L) {
            val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            val request = OneTimeWorkRequestBuilder<OutboxSyncWorker>()
                .setConstraints(constraints)
                .setInitialDelay(delayMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
                .addTag(UNIQUE_NAME)
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(UNIQUE_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}
