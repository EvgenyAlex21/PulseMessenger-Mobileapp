package com.pulse.messenger.push

import android.app.NotificationChannel
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.pulse.messenger.BuildConfig
import com.pulse.messenger.cloud.SecureSessionStore
import com.pulse.messenger.cloud.SupabaseGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import com.pulse.messenger.MainActivity

class PulseMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        super.onNewToken(token)
        getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PENDING_TOKEN, token)
            .apply()
        if (BuildConfig.FCM_CONFIGURED) {
            val storedSession = SecureSessionStore(this).read()
            if (storedSession != null) {
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    val gateway = SupabaseGateway(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_PUBLISHABLE_KEY)
                    val session = if (storedSession.expiresAtEpochSeconds * 1000L <= System.currentTimeMillis() + 60_000L) {
                        gateway.refresh(storedSession).value?.also { SecureSessionStore(this@PulseMessagingService).write(it) }
                    } else storedSession
                    if (session != null) gateway.registerPushToken(session, token)
                }
            }
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val data = message.data
        if (data["event_type"] == "incoming_call") {
            showIncomingCall(data)
            return
        }

        val title = message.notification?.title ?: data["title"] ?: "Pulse Messenger"
        val body = message.notification?.body ?: data["body"] ?: "Новое сообщение"
        val chatId = data["chat_id"]
        if (!chatId.isNullOrBlank() && BuildConfig.FCM_CONFIGURED) {
            val storedSession = SecureSessionStore(this).read()
            if (storedSession != null) {
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    val gateway = SupabaseGateway(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_PUBLISHABLE_KEY)
                    val activeSession = if (storedSession.expiresAtEpochSeconds * 1000L <= System.currentTimeMillis() + 60_000L) {
                        gateway.refresh(storedSession).value?.also { SecureSessionStore(this@PulseMessagingService).write(it) }
                    } else storedSession
                    if (activeSession != null) gateway.markChatDelivered(activeSession, chatId)
                }
            }
        }
        val channelId = "pulse_messages"
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(channelId, "Сообщения", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Уведомления о новых сообщениях Pulse"
                }
            )
        }
        val openApp = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            chatId?.let { putExtra(MainActivity.EXTRA_OPEN_CHAT_ID, it) }
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            chatId?.hashCode() ?: 0,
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
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching {
            NotificationManagerCompat.from(this).notify(data["message_id"]?.hashCode() ?: System.currentTimeMillis().toInt(), notification)
        }
    }

    private fun showIncomingCall(data: Map<String, String>) {
        val callId = data["call_id"] ?: return
        val callType = data["call_type"] ?: "audio"
        val callerName = data["title"] ?: "Входящий вызов"
        val body = data["body"] ?: if (callType == "video") "Входящий видеозвонок" else "Входящий аудиозвонок"
        val channelId = "pulse_calls"
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(channelId, "Входящие звонки", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Входящие аудио- и видеозвонки Pulse Messenger"
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    setBypassDnd(false)
                }
            )
        }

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
            .setFullScreenIntent(openPending, true)
            .addAction(android.R.drawable.sym_action_call, "Ответить", acceptPending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Отклонить", declinePending)
            .build()
        runCatching { NotificationManagerCompat.from(this).notify(callId.hashCode(), notification) }
    }

    companion object {
        const val PREFERENCES = "pulse_push"
        const val KEY_PENDING_TOKEN = "pending_fcm_token"
    }
}
