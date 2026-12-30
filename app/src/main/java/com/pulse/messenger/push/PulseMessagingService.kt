package com.pulse.messenger.push

import com.pulse.messenger.cloud.*

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.pulse.messenger.BuildConfig
import com.pulse.messenger.MainActivity
import com.pulse.messenger.cloud.SecureSessionStore
import com.pulse.messenger.cloud.NotificationQuietHoursUi
import com.pulse.messenger.cloud.SupabaseGateway
import kotlinx.coroutines.launch

/** Displays data-only FCM messages using server-synchronized per-category alert settings. */
class PulseMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        super.onNewToken(token)
        getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PENDING_TOKEN, token)
            .apply()
        if (BuildConfig.FCM_CONFIGURED && BuildConfig.SUPABASE_URL.startsWith("https://")) {
            val storedSession = SecureSessionStore(this).read()
            if (storedSession != null) {
                kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                    val gateway = SupabaseGateway(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_PUBLISHABLE_KEY)
                    val session = resolveSession(storedSession, gateway)
                    if (session != null) gateway.registerPushToken(session, token)
                }
            }
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val data = message.data
        val eventType = data["event_type"]?.takeIf { it in SUPPORTED_EVENT_TYPES }
            ?: if (data["call_id"].isNullOrBlank()) "new_message" else "incoming_call"
        val userId = SecureSessionStore(this).read()?.userId
        // Tokens are account-bound. Drop queued messages after sign-out instead of
        // displaying notifications for a session that is no longer active locally.
        if (userId.isNullOrBlank()) return
        val masterRevision = data["notification_master_updated_at_ms"]?.toLongOrNull()
        if (!userId.isNullOrBlank() && masterRevision != null) {
            // FCM only targets users whose server preference is enabled. The timestamp
            // prevents a previously queued push from overriding a newer local disable.
            NotificationSettingsCache.cacheServerMasterEnabled(this, userId, true, masterRevision)
        }
        val fallback = readCachedDeliverySettings(userId, eventType)
        val deliverySettings = DeliverySettings(
            soundEnabled = data["sound_enabled"]?.toBooleanStrictOrNull() ?: fallback.soundEnabled,
            vibrationEnabled = data["vibration_enabled"]?.toBooleanStrictOrNull() ?: fallback.vibrationEnabled,
            importance = data["importance"]?.toIntOrNull()?.coerceIn(1, 3) ?: fallback.importance
        )
        if (userId != null && data.containsKey("sound_enabled")) {
            cacheDeliverySettings(userId, eventType, deliverySettings)
        }
        if (userId != null && data.containsKey("quiet_hours_enabled")) {
            NotificationQuietHours.cache(this, userId, NotificationQuietHoursUi(
                enabled = data["quiet_hours_enabled"]?.toBooleanStrictOrNull() ?: false,
                startTime = data["quiet_hours_start_time"]?.take(5) ?: "22:00",
                endTime = data["quiet_hours_end_time"]?.take(5) ?: "07:00",
                daysMask = data["quiet_hours_days_mask"]?.toIntOrNull()?.coerceIn(1, 127) ?: 127,
                allowCalls = data["quiet_hours_allow_calls"]?.toBooleanStrictOrNull() ?: true,
                allowHighPriority = data["quiet_hours_allow_high_priority"]?.toBooleanStrictOrNull() ?: false,
                timeZone = data["quiet_hours_time_zone"] ?: "UTC"
            ))
        }

        val chatId = data["chat_id"]
        // Chat-level notification privacy must be resolved before rendering. If Auth,
        // settings lookup, network, or schema is unavailable, mask the notification.
        if (!chatId.isNullOrBlank()) {
            if (!NotificationSettingsCache.isMasterEnabled(this, userId)) return
            if (NotificationQuietHours.shouldSuppress(this, userId, eventType, deliverySettings.importance)) return
            val storedSession = SecureSessionStore(this).read()
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch {
                try {
                val gateway = if (BuildConfig.FCM_CONFIGURED && BuildConfig.SUPABASE_URL.startsWith("https://"))
                    SupabaseGateway(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_PUBLISHABLE_KEY) else null
                val activeSession = if (gateway != null && storedSession?.userId == userId) resolveSession(storedSession, gateway) else null
                var maskContent = true // fail closed: do not expose hidden-chat contents on lookup failure.
                if (activeSession != null && gateway != null) {
                    maskContent = gateway.shouldMaskChatNotification(activeSession, chatId)
                    val delivered = gateway.markChatDelivered(activeSession, chatId)
                    if (com.pulse.messenger.data.OutboxRetryPolicy.isRetryableNetworkError(delivered.error)) {
                        val outbox = com.pulse.messenger.data.PendingMessageOutbox(this@PulseMessagingService)
                        outbox.enqueueMutation(activeSession.userId, com.pulse.messenger.data.PendingChatMutation(
                            operationId = java.util.UUID.randomUUID().toString(), kind = "delivered_chat", chatId = chatId
                        ))
                        com.pulse.messenger.data.OutboxSyncWorker.enqueue(this@PulseMessagingService)
                    }
                }
                val shouldDeliver = NotificationSettingsCache.isMasterEnabled(
                    this@PulseMessagingService,
                    userId
                ) && !NotificationQuietHours.shouldSuppress(
                    this@PulseMessagingService,
                    userId,
                    eventType,
                    deliverySettings.importance
                )
                if (shouldDeliver) {
                    val safeData = if (maskContent) data + mapOf(
                        "title" to "Pulse Messenger",
                        "body" to "Новое сообщение",
                        "preview_masked" to "true"
                    ) else data
                    if (eventType == "incoming_call") showIncomingCall(safeData, deliverySettings)
                    else showCategoryNotification(safeData, eventType, deliverySettings)
                }
                } catch (_: Exception) {
                    val safeData = data + mapOf("title" to "Pulse Messenger", "body" to "Новое сообщение", "preview_masked" to "true")
                    if (NotificationSettingsCache.isMasterEnabled(this@PulseMessagingService, userId) &&
                        !NotificationQuietHours.shouldSuppress(this@PulseMessagingService, userId, eventType, deliverySettings.importance)) {
                        if (eventType == "incoming_call") showIncomingCall(safeData, deliverySettings)
                        else showCategoryNotification(safeData, eventType, deliverySettings)
                    }
                }
            }
            return
        }

        // Non-chat notifications (e.g. system/social events without chat context)
        // retain their category presentation; there is no per-chat preview to disclose.
        if (!NotificationSettingsCache.isMasterEnabled(this, userId)) return
        if (NotificationQuietHours.shouldSuppress(this, userId, eventType, deliverySettings.importance)) return
        if (eventType == "incoming_call") showIncomingCall(data, deliverySettings)
        else showCategoryNotification(data, eventType, deliverySettings)
    }

    private suspend fun resolveSession(
        storedSession: com.pulse.messenger.cloud.SupabaseSession,
        gateway: SupabaseGateway
    ): com.pulse.messenger.cloud.SupabaseSession? {
        val store = SecureSessionStore(this)
        return when (val outcome = com.pulse.messenger.cloud.SessionRefreshCoordinator.refreshIfNeeded(
            gateway = gateway,
            store = store,
            expected = storedSession
        )) {
            is com.pulse.messenger.cloud.SessionRefreshOutcome.Active -> outcome.session
            is com.pulse.messenger.cloud.SessionRefreshOutcome.Retryable -> store.read()?.takeIf {
                it.expiresAtEpochSeconds * 1000L > System.currentTimeMillis()
            }
            com.pulse.messenger.cloud.SessionRefreshOutcome.SignedOut,
            com.pulse.messenger.cloud.SessionRefreshOutcome.Superseded -> null
        }
    }

    private fun showCategoryNotification(data: Map<String, String>, eventType: String, settings: DeliverySettings) {
        val title = data["title"] ?: "Pulse Messenger"
        val body = data["body"] ?: "Новое сообщение"
        val targetId = data["chat_id"] ?: data["post_id"] ?: data["request_id"] ?: data["channel_id"]
        val channelId = ensureChannel(eventType, settings)
        val openApp = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            data["chat_id"]?.let { putExtra(MainActivity.EXTRA_OPEN_CHAT_ID, it) }
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            (targetId ?: data["message_id"] ?: eventType).hashCode(),
            openApp,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(compatPriority(settings.importance))
            .applyLegacyAlertSettings(settings)
            .build()
        runCatching {
            val notificationId = data["message_id"]?.hashCode() ?: System.currentTimeMillis().toInt()
            NotificationManagerCompat.from(this).notify(notificationId, notification)
        }
    }

    private fun showIncomingCall(data: Map<String, String>, settings: DeliverySettings) {
        val callId = data["call_id"] ?: return
        val callType = data["call_type"] ?: "audio"
        val callerName = data["title"] ?: "Входящий вызов"
        val body = data["body"] ?: if (callType == "video") "Входящий видеозвонок" else "Входящий аудиозвонок"
        val channelId = ensureChannel("incoming_call", settings, isCall = true)

        fun callIntent(action: String): PendingIntent {
            val intent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(MainActivity.EXTRA_CALL_ID, callId)
                putExtra(MainActivity.EXTRA_CALL_ACTION, action)
            }
            val requestCode = 70_000 + callId.hashCode() * 31 + action.hashCode()
            return PendingIntent.getActivity(
                this,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val openPending = callIntent("open")
        val acceptPending = callIntent("accept")
        val declinePending = callIntent("decline")
        val caller = Person.Builder().setName(callerName).setImportant(true).build()
        val callStyle = NotificationCompat.CallStyle.forIncomingCall(caller, declinePending, acceptPending)
            .setIsVideo(callType == "video")

        val fullScreenAllowed = if (Build.VERSION.SDK_INT >= 34) {
            getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() == true
        } else true
        val notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentTitle(callerName)
            .setContentText(body)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setAutoCancel(false)
            .setTimeoutAfter(55_000L)
            .setContentIntent(openPending)
            .setFullScreenIntent(openPending, fullScreenAllowed && settings.importance == 3)
            .setStyle(callStyle)
            .applyLegacyAlertSettings(settings, isCall = true)
            .build()
        runCatching { NotificationManagerCompat.from(this).notify(callId.hashCode(), notification) }
    }

    private fun ensureChannel(eventType: String, settings: DeliverySettings, isCall: Boolean = false): String {
        val safeType = eventType.filter { it.isLetterOrDigit() || it == '_' }.ifBlank { "new_message" }
        // Channel behavior is immutable on Android O+. A settings fingerprint creates a channel
        // that matches the saved preference; Android's own per-channel override remains respected.
        val channelId = "pulse_${safeType}_s${if (settings.soundEnabled) 1 else 0}_v${if (settings.vibrationEnabled) 1 else 0}_i${settings.importance}"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (manager.getNotificationChannel(channelId) == null) {
                val name = CATEGORY_NAMES[eventType] ?: "Уведомления Pulse"
                val importanceLabel = when (settings.importance) { 1 -> "низкая"; 2 -> "обычная"; else -> "высокая" }
                val alertLabel = listOf(
                    if (settings.soundEnabled) "звук" else "без звука",
                    if (settings.vibrationEnabled) "вибрация" else "без вибрации",
                    importanceLabel
                ).joinToString(", ")
                val channel = NotificationChannel(channelId, "$name · $alertLabel", platformImportance(settings.importance)).apply {
                    description = "Настройки уведомлений категории «$name»"
                    val toneType = if (isCall) RingtoneManager.TYPE_RINGTONE else RingtoneManager.TYPE_NOTIFICATION
                    setSound(if (settings.soundEnabled) RingtoneManager.getDefaultUri(toneType) else null, null)
                    enableVibration(settings.vibrationEnabled)
                    if (settings.vibrationEnabled) vibrationPattern = VIBRATION_PATTERN
                    lockscreenVisibility = if (isCall) Notification.VISIBILITY_PUBLIC else Notification.VISIBILITY_PRIVATE
                    setBypassDnd(false)
                }
                manager.createNotificationChannel(channel)
            }
        }
        return channelId
    }

    private fun NotificationCompat.Builder.applyLegacyAlertSettings(settings: DeliverySettings, isCall: Boolean = false): NotificationCompat.Builder {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            val toneType = if (isCall) RingtoneManager.TYPE_RINGTONE else RingtoneManager.TYPE_NOTIFICATION
            if (settings.soundEnabled) setSound(RingtoneManager.getDefaultUri(toneType))
            if (settings.vibrationEnabled) setVibrate(VIBRATION_PATTERN)
        }
        return this
    }

    private fun platformImportance(value: Int): Int = when (value) {
        1 -> NotificationManager.IMPORTANCE_LOW
        3 -> NotificationManager.IMPORTANCE_HIGH
        else -> NotificationManager.IMPORTANCE_DEFAULT
    }

    private fun compatPriority(value: Int): Int = when (value) {
        1 -> NotificationCompat.PRIORITY_LOW
        3 -> NotificationCompat.PRIORITY_HIGH
        else -> NotificationCompat.PRIORITY_DEFAULT
    }

    private fun readCachedDeliverySettings(userId: String?, eventType: String): DeliverySettings {
        if (userId.isNullOrBlank()) return DeliverySettings()
        val prefs = getSharedPreferences("pulse_notification_delivery_$userId", Context.MODE_PRIVATE)
        val prefix = "category_$eventType"
        return DeliverySettings(
            soundEnabled = prefs.getBoolean("${prefix}_sound", true),
            vibrationEnabled = prefs.getBoolean("${prefix}_vibration", true),
            importance = prefs.getInt("${prefix}_importance", 3).coerceIn(1, 3)
        )
    }

    private fun cacheDeliverySettings(userId: String, eventType: String, settings: DeliverySettings) {
        val prefix = "category_$eventType"
        getSharedPreferences("pulse_notification_delivery_$userId", Context.MODE_PRIVATE).edit()
            .putBoolean("${prefix}_sound", settings.soundEnabled)
            .putBoolean("${prefix}_vibration", settings.vibrationEnabled)
            .putInt("${prefix}_importance", settings.importance)
            .apply()
    }

    private data class DeliverySettings(
        val soundEnabled: Boolean = true,
        val vibrationEnabled: Boolean = true,
        val importance: Int = 3
    )

    companion object {
        const val PREFERENCES = "pulse_push"
        const val KEY_PENDING_TOKEN = "pending_fcm_token"
        private val VIBRATION_PATTERN = longArrayOf(0L, 250L, 100L, 250L)
        private val SUPPORTED_EVENT_TYPES = setOf(
            "new_message", "message_mention", "incoming_call", "social_comment",
            "social_like", "friend_request", "channel_post"
        )
        private val CATEGORY_NAMES = mapOf(
            "new_message" to "Новые сообщения",
            "message_mention" to "Упоминания в группах",
            "incoming_call" to "Входящие звонки",
            "social_comment" to "Комментарии",
            "social_like" to "Отметки «Нравится»",
            "friend_request" to "Заявки в друзья",
            "channel_post" to "Публикации каналов"
        )
    }
}
