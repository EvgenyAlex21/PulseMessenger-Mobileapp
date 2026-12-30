package com.pulse.messenger.scheduling

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.pulse.messenger.cloud.SupabaseSession
import com.pulse.messenger.data.LocalScheduledMessage
import com.pulse.messenger.data.ScheduledMessagePolicy
import com.pulse.messenger.data.ScheduledMessageStore
import java.util.UUID
import java.util.concurrent.TimeUnit

object ScheduledMessageScheduler {
    fun schedule(context: Context, session: SupabaseSession, chatId: String, text: String, atEpochMs: Long, id: String = UUID.randomUUID().toString()): Result<LocalScheduledMessage> = runCatching {
        require(text.isNotBlank() && text.length <= 20_000) { "Сообщение пустое или превышает 20 000 символов." }
        require(ScheduledMessagePolicy.validate(atEpochMs, System.currentTimeMillis())) { "Выберите время от одной минуты до 365 дней вперёд." }
        val item = LocalScheduledMessage(id, session.userId, chatId, text, atEpochMs)
        val store = ScheduledMessageStore(context)
        check(store.put(item)) { "Не удалось сохранить зашифрованное расписание." }
        enqueue(context, item)
        item
    }

    fun reschedule(context: Context, session: SupabaseSession, oldId: String, chatId: String, text: String, atEpochMs: Long): Result<LocalScheduledMessage> {
        // Persist/enqueue the replacement first. The old work is only cancelled after
        // the new encrypted record is durable, so a failed edit cannot lose the message.
        val replacement = schedule(context, session, chatId, text, atEpochMs)
        if (replacement.isSuccess) {
            WorkManager.getInstance(context).cancelUniqueWork(workName(oldId))
            ScheduledMessageStore(context).remove(oldId)
        }
        return replacement
    }

    fun cancel(context: Context, id: String): Boolean {
        WorkManager.getInstance(context).cancelUniqueWork(workName(id))
        return ScheduledMessageStore(context).remove(id)
    }

    fun enqueue(context: Context, item: LocalScheduledMessage) {
        val delay = (item.scheduledAtEpochMs - System.currentTimeMillis()).coerceAtLeast(0L)
        val request = OneTimeWorkRequestBuilder<ScheduledMessageWorker>()
            .setInputData(workDataOf(ScheduledMessageWorker.KEY_ID to item.id))
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(workName(item.id), ExistingWorkPolicy.REPLACE, request)
    }

    private fun workName(id: String) = "pulse-scheduled-message-$id"
}
