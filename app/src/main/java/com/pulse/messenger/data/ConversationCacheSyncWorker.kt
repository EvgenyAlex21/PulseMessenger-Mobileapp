package com.pulse.messenger.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.pulse.messenger.BuildConfig
import com.pulse.messenger.cloud.SecureSessionStore
import com.pulse.messenger.cloud.SessionRefreshCoordinator
import com.pulse.messenger.cloud.SessionRefreshOutcome
import com.pulse.messenger.cloud.SupabaseGateway
import com.pulse.messenger.media.MediaCacheManager
import java.util.concurrent.TimeUnit

/** Hydrates a bounded encrypted offline history on connectivity; it never stores cloud tokens. */
class ConversationCacheSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val sessions = SecureSessionStore(applicationContext)
        var session = sessions.read() ?: return Result.success()
        val api = SupabaseGateway(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_PUBLISHABLE_KEY)
        if (!api.isConfigured) return Result.failure()
        when (val refresh = SessionRefreshCoordinator.refreshIfNeeded(api, sessions, session)) {
            is SessionRefreshOutcome.Active -> session = refresh.session
            is SessionRefreshOutcome.Retryable -> return Result.retry()
            SessionRefreshOutcome.SignedOut, SessionRefreshOutcome.Superseded -> return Result.success()
        }
        val cache = EncryptedConversationCache(applicationContext)
        val mediaCache = MediaCacheManager(applicationContext)
        val inbox = api.loadChats(session)
        val chats = inbox.value ?: return if (OutboxRetryPolicy.isRetryableNetworkError(inbox.error)) Result.retry() else Result.success()
        cache.saveInbox(session.userId, chats)
        var total = 0
        // Persist an account-scoped chat cursor. Large inboxes advance in bounded chunks rather
        // than repeatedly syncing only the newest 40 conversations.
        val offset = cache.getSyncChatOffset(session.userId).let { if (it >= chats.size) 0 else it }
        val end = minOf(chats.size, offset + MAX_CHATS_PER_RUN)
        for (chat in chats.subList(offset, end)) {
            var page = api.loadMessages(session, chat.id).value ?: continue
            cachePageMedia(api, session, mediaCache, page)
            var merged = cache.mergeMessages(session.userId, chat.id, page)
            total += page.size
            var rounds = 0
            while (page.size >= PAGE_SIZE && rounds < MAX_PAGES_PER_CHAT && total < MAX_MESSAGES_PER_RUN) {
                val cursor = merged.firstOrNull()?.createdAt ?: break
                val older = api.loadOlderMessages(session, chat.id, cursor, PAGE_SIZE)
                page = older.value ?: break
                if (page.isEmpty()) break
                cachePageMedia(api, session, mediaCache, page)
                val before = merged.size
                merged = cache.mergeMessages(session.userId, chat.id, page)
                total += page.size
                rounds++
                if (merged.size == before && page.all { it.serverId in merged.mapNotNull(MessageUi::serverId).toSet() }) break
            }
        }
        cache.setSyncChatOffset(session.userId, if (end >= chats.size) 0 else end)
        // Continue through the entire inbox in bounded follow-up work. Periodic refresh repairs
        // missed realtime events and catches edits/deletes after prolonged offline periods.
        if (end < chats.size) enqueue(applicationContext)
        return Result.success()
    }

    private suspend fun cachePageMedia(
        api: SupabaseGateway,
        session: com.pulse.messenger.cloud.SupabaseSession,
        mediaCache: MediaCacheManager,
        messages: List<MessageUi>
    ) {
        if (!mediaCache.autoDownloadEnabled) return
        var downloaded = 0
        for (message in messages) {
            // View-once media must never be prefetched or retained by the offline cache.
            if (message.viewOnce || message.deleted) continue
            val attachments = (message.attachments + listOfNotNull(message.attachment)).distinctBy { it.storagePath }
            for (attachment in attachments) {
                if (downloaded >= MAX_MEDIA_PREFETCH_PER_PAGE) return
                if (attachment.storagePath.isBlank() || attachment.sizeBytes <= 0L || attachment.sizeBytes > MAX_SINGLE_MEDIA_BYTES) continue
                if (!(attachment.mimeType.startsWith("image/") || attachment.mimeType.startsWith("video/") ||
                        attachment.mimeType.startsWith("audio/") || attachment.mimeType == "application/pdf")) continue
                val signed = api.createSignedAttachmentUrl(session, attachment.storagePath).value ?: continue
                runCatching {
                    withContext(kotlinx.coroutines.Dispatchers.IO) {
                        mediaCache.prefetchEncrypted(signed, "${session.userId}:${attachment.storagePath}")
                    }
                }
                downloaded++
            }
        }
    }

    companion object {
        private const val UNIQUE = "pulse-encrypted-history-cache"
        private const val PAGE_SIZE = 100
        private const val MAX_CHATS_PER_RUN = 40
        private const val MAX_PAGES_PER_CHAT = 100
        private const val MAX_MESSAGES_PER_RUN = 20_000
        private const val MAX_MEDIA_PREFETCH_PER_PAGE = 30
        private const val MAX_SINGLE_MEDIA_BYTES = 25L * 1024L * 1024L
        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<ConversationCacheSyncWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .addTag(UNIQUE).build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(UNIQUE, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
        fun schedulePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<ConversationCacheSyncWorker>(12, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .addTag(UNIQUE).build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(UNIQUE, ExistingWorkPolicy.KEEP, request)
        }
    }
}
