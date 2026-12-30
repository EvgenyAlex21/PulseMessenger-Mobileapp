package com.pulse.messenger.calls

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/** Keeps an accepted call and an approved screen capture alive while the app is backgrounded. */
class PulseCallForegroundService : Service() {
    private var videoCall = false
    private var screenCapture = false

    inner class LocalBinder : Binder() {
        fun enableScreenProjectionType() = promoteForScreenProjection()
    }

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        videoCall = intent?.getBooleanExtra(EXTRA_VIDEO, false) ?: videoCall
        screenCapture = intent?.getBooleanExtra(EXTRA_SCREEN, false) ?: screenCapture
        updateForeground()
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = LocalBinder()

    private fun promoteForScreenProjection() {
        screenCapture = true
        updateForeground()
    }

    private fun updateForeground() {
        val notification = buildNotification(videoCall, screenCapture)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            if (videoCall) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            if (screenCapture) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            startForeground(NOTIFICATION_ID, notification, type)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Активный звонок", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Уведомление о звонке Pulse Messenger"
                setShowBadge(false)
            }
        )
    }

    private fun buildNotification(video: Boolean, screen: Boolean): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentTitle("Pulse Messenger")
            .setContentText(
                when {
                    screen -> "Идёт звонок · демонстрация экрана включена"
                    video -> "Идёт видеозвонок"
                    else -> "Идёт аудиозвонок"
                }
            )
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    companion object {
        private const val CHANNEL_ID = "pulse_active_call"
        private const val NOTIFICATION_ID = 7101
        private const val ACTION_START = "com.pulse.messenger.calls.START"
        private const val EXTRA_VIDEO = "video"
        private const val EXTRA_SCREEN = "screen"

        fun start(context: Context, video: Boolean, screen: Boolean = false) {
            val intent = Intent(context, PulseCallForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_VIDEO, video)
                putExtra(EXTRA_SCREEN, screen)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        /** Promote the already-running call service before WebRTC requests MediaProjection. */
        fun enableScreenProjection(context: Context, onReady: () -> Unit, onError: (String) -> Unit) {
            val appContext = context.applicationContext
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                    try {
                        val local = binder as? PulseCallForegroundService.LocalBinder
                            ?: error("Сервис звонка недоступен")
                        local.enableScreenProjectionType()
                        onReady()
                    } catch (error: Exception) {
                        onError(error.message ?: "Не удалось включить режим демонстрации экрана")
                    } finally {
                        runCatching { appContext.unbindService(this) }
                    }
                }

                override fun onServiceDisconnected(name: ComponentName?) = Unit
            }
            val bound = runCatching {
                appContext.bindService(
                    Intent(appContext, PulseCallForegroundService::class.java),
                    connection,
                    Context.BIND_AUTO_CREATE
                )
            }.getOrDefault(false)
            if (!bound) onError("Не удалось подключиться к сервису активного звонка")
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PulseCallForegroundService::class.java))
        }
    }
}
