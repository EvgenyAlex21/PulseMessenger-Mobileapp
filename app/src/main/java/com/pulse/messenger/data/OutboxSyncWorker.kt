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
import java.util.concurrent.TimeUnit

/** Persistent outbox drain. WorkManager resumes after process death and waits for connectivity. */
class OutboxSyncWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val sessionStore = SecureSessionStore(applicationContext)
        var session = sessionStore.read() ?: return Result.success()
        val outbox = PendingMessageOutbox(applicationContext)
        val api = SupabaseGateway(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_PUBLISHABLE_KEY)
        if (!api.isConfigured) return Result.failure()

        if (session.expiresAtEpochSeconds * 1000L <= System.currentTimeMillis() + 60_000L) {
            val refreshed = api.refresh(session)
            val nextSession = refreshed.value ?: return Result.retry()
            session = nextSession
            sessionStore.write(nextSession)
        }

        val pending = outbox.pending(session.userId)
        if (pending.isEmpty()) return Result.success()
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
        val remaining = outbox.pending(session.userId)
        if (remaining.isNotEmpty()) {
            val earliest = remaining.minOfOrNull { it.nextAttemptAtEpochMs } ?: nextRetryAt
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
