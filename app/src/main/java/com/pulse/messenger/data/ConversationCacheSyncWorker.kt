package com.pulse.messenger.data

import com.pulse.messenger.cloud.*

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.telephony.TelephonyManager
import com.pulse.messenger.PulseSettingsStore
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ExistingPeriodicWorkPolicy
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
import kotlinx.coroutines.withContext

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
        if (cache.hasCorruptStorage(session.userId)) return Result.failure()
        val inbox = api.loadChats(session)
        val chats = inbox.value ?: return if (OutboxRetryPolicy.isRetryable(inbox.error, inbox.statusCode)) Result.retry() else Result.success()
        // If a conversation is E2E-active, purge its previously cached message bodies and
        // media before hydration. Collect storage paths first because the cache is keyed by
        // path, not chat ID. Avoid wiping unrelated conversations' media on every periodic run.
        val protectedChats = chats.filter { it.isE2EProtected }
        if (protectedChats.isNotEmpty()) {
            val protectedPaths = protectedChats.flatMap { protected ->
                cache.loadMessages(session.userId, protected.id).orEmpty().flatMap { message ->
                    (message.attachments + listOfNotNull(message.attachment)).map { it.storagePath }
                }
            }.toSet()
            protectedChats.forEach { cache.clearChat(session.userId, it.id) }
            mediaCache.clearStoragePaths(protectedPaths)
        }
        cache.saveInbox(session.userId, chats)
        if (cache.hasCorruptStorage(session.userId)) return Result.failure()
        var total = 0
        // Persist an account-scoped chat cursor. Large inboxes advance in bounded chunks rather
        // than repeatedly syncing only the newest 40 conversations.
        val offset = cache.getSyncChatOffset(session.userId).let { if (it >= chats.size) 0 else it }
        val end = minOf(chats.size, offset + MAX_CHATS_PER_RUN)
        for (chat in chats.subList(offset, end)) {
            val firstPageResult = api.loadMessages(session, chat.id, PAGE_SIZE)
            val initialPage = firstPageResult.value
            if (initialPage == null) {
                if (firstPageResult.statusCode == 409) {
                    // Server marked the chat E2E protected: discard cached plaintext instead of
                    // continuing to expose a stale offline copy on this client.
                    cache.clearChat(session.userId, chat.id)
                    continue
                }
                // Removed membership is not a transient condition. Other failures must not silently
                // advance the chat cursor, because that would leave a hole in the offline cache.
                if (firstPageResult.statusCode !in setOf(403, 404) &&
                    OutboxRetryPolicy.isRetryable(firstPageResult.error, firstPageResult.statusCode)) return Result.retry()
                continue
            }
            var page: List<MessageUi> = initialPage
            cachePageMedia(api, session, mediaCache, page)
            var merged = cache.mergeMessages(session.userId, chat.id, page)
            if (cache.hasCorruptStorage(session.userId)) return Result.failure()
            total += page.size
            var rounds = 0
            while (page.size >= PAGE_SIZE && rounds < MAX_PAGES_PER_CHAT && total < MAX_MESSAGES_PER_RUN) {
                // loadMessagePage returns each page oldest-to-newest. Use the oldest row from
                // this page, not merged cache history: a previously cached older row would jump
                // the keyset cursor past messages that have never been downloaded on this run.
                val oldest = page.firstOrNull { !it.serverId.isNullOrBlank() && !it.createdAt.isNullOrBlank() } ?: break
                val cursor = com.pulse.messenger.cloud.MessageHistoryCursor(
                    createdAt = oldest.createdAt.orEmpty(),
                    messageId = oldest.serverId.orEmpty()
                )
                val olderResult = api.loadOlderMessages(session, chat.id, cursor, PAGE_SIZE)
                val olderPage = olderResult.value
                if (olderPage == null) {
                    if (olderResult.statusCode == 409) {
                        cache.clearChat(session.userId, chat.id)
                        break
                    }
                    if (olderResult.statusCode !in setOf(403, 404) &&
                        OutboxRetryPolicy.isRetryable(olderResult.error, olderResult.statusCode)) return Result.retry()
                    break
                }
                if (olderPage.isEmpty()) break
                page = olderPage
                cachePageMedia(api, session, mediaCache, page)
                val before = merged.size
                merged = cache.mergeMessages(session.userId, chat.id, page)
                if (cache.hasCorruptStorage(session.userId)) return Result.failure()
                total += page.size
                rounds++
                if (merged.size == before) {
                    val mergedIds = merged.mapNotNull(MessageUi::serverId).toSet()
                    if (page.all { it.serverId in mergedIds }) break
                }
            }
        }
        cache.setSyncChatOffset(session.userId, if (end >= chats.size) 0 else end)
        // Continue through the entire inbox in bounded follow-up work. Periodic refresh repairs
        // missed realtime events and catches edits/deletes after prolonged offline periods.
        if (end < chats.size) enqueue(applicationContext)
        return Result.success()
    }

    private fun isAutoDownloadAllowedByNetwork(): Boolean {
        val settings = PulseSettingsStore.load(applicationContext)
        val manager = applicationContext.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return when {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> settings.autoDownloadWifi
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> {
                val roaming = runCatching {
                    applicationContext.getSystemService(TelephonyManager::class.java)?.isNetworkRoaming == true
                }.getOrDefault(false)
                if (roaming) settings.autoDownloadRoaming else settings.autoDownloadMobile
            }
            else -> false
        }
    }

    private suspend fun cachePageMedia(
        api: SupabaseGateway,
        session: com.pulse.messenger.cloud.SupabaseSession,
        mediaCache: MediaCacheManager,
        messages: List<MessageUi>
    ) {
        if (!mediaCache.autoDownloadEnabled || !isAutoDownloadAllowedByNetwork()) return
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
                .enqueueUniquePeriodicWork(UNIQUE, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
