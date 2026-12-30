package com.pulse.messenger.scheduling

import com.pulse.messenger.cloud.*

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.pulse.messenger.BuildConfig
import com.pulse.messenger.cloud.SecureSessionStore
import com.pulse.messenger.cloud.SessionRefreshCoordinator
import com.pulse.messenger.cloud.SessionRefreshOutcome
import com.pulse.messenger.cloud.SupabaseGateway
import com.pulse.messenger.data.OutboxRetryPolicy
import com.pulse.messenger.data.ScheduledMessageStore

class ScheduledMessageWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_ID)?.takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) } ?: return Result.failure()
        val store = ScheduledMessageStore(applicationContext)
        val item = store.get(id) ?: return if (store.isCorrupt()) Result.failure() else Result.success()
        if (item.status != "pending") return Result.success()
        val now = System.currentTimeMillis()
        if (item.scheduledAtEpochMs > now) return Result.retry()
        val sessionStore = SecureSessionStore(applicationContext)
        val stored = sessionStore.read() ?: run {
            store.update(id) { it.copy(status = "failed", lastError = "Войдите в аккаунт для отправки запланированного сообщения.") }
            return Result.failure()
        }
        if (stored.userId != item.userId) {
            store.update(id) { it.copy(status = "failed", lastError = "Активный аккаунт изменился. Сообщение не отправлено.") }
            return Result.failure()
        }
        val gateway = SupabaseGateway(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_PUBLISHABLE_KEY)
        val active = when (val outcome = SessionRefreshCoordinator.refreshIfNeeded(gateway, sessionStore, stored)) {
            is SessionRefreshOutcome.Active -> outcome.session
            is SessionRefreshOutcome.Retryable -> return Result.retry()
            SessionRefreshOutcome.SignedOut, SessionRefreshOutcome.Superseded -> {
                store.update(id) { it.copy(status = "failed", lastError = "Сессия завершена или сменился аккаунт.") }
                return Result.failure()
            }
        }
        if (active.userId != item.userId) {
            store.update(id) { it.copy(status = "failed", lastError = "Аккаунт не совпадает. Сообщение не отправлено.") }
            return Result.failure()
        }
        val sent = gateway.sendMessage(active, item.chatId, item.text, clientMessageId = id)
        if (sent.value != null) {
            store.update(id) { it.copy(status = "sent", lastError = null) }
            return Result.success()
        }
        val error = sent.error ?: "Неизвестная ошибка отправки."
        if (OutboxRetryPolicy.isRetryableNetworkError(error) && runAttemptCount < 8) return Result.retry()
        store.update(id) { it.copy(status = "failed", lastError = error.take(500)) }
        return Result.failure()
    }

    companion object { const val KEY_ID = "scheduled_message_id" }
}
