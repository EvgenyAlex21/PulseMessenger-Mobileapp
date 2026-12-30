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
        for (mutation in outbox.pendingMutations(session.userId)) {
            val now = System.currentTimeMillis()
            if (mutation.nextAttemptAtEpochMs > now) { nextRetryAt = minOf(nextRetryAt, mutation.nextAttemptAtEpochMs); continue }
            val result = when (mutation.kind) {
                "edit" -> api.editMessage(session, mutation.messageId.orEmpty(), mutation.text.orEmpty())
                "delete" -> api.deleteMessage(session, mutation.messageId.orEmpty())
                "reaction" -> api.setReactionState(session, mutation.messageId.orEmpty(), mutation.emoji.orEmpty(), mutation.desiredReactionState == true)
                "pin" -> api.setPinned(session, mutation.chatId, mutation.messageId.orEmpty(), mutation.pinned == true)
                "chat_settings" -> api.updateChatUserSettings(
                    session, mutation.chatId, mutation.archived == true, mutation.favorite == true,
                    mutation.folderName, mutation.pinned == true
                )
                "read_chat" -> api.markChatRead(session, mutation.chatId)
                "delivered_chat" -> api.markChatDelivered(session, mutation.chatId)
                else -> null
            }
            if (result?.error == null) outbox.removeMutation(session.userId, mutation.operationId)
            else {
                outbox.deferMutation(session.userId, mutation.operationId, result.error)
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
