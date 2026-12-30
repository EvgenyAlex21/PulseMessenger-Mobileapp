package com.pulse.messenger.location

import com.pulse.messenger.cloud.*

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.pulse.messenger.BuildConfig
import com.pulse.messenger.cloud.SecureSessionStore
import com.pulse.messenger.cloud.SupabaseGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/** Foreground location publisher. Current point is always shared; route history is opt-in. */
class LiveLocationService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stopping = AtomicBoolean(false)
    private var locationManager: LocationManager? = null
    private var listener: LocationListener? = null
    private var activeSessionId: String? = null
    private var expiresAtEpochMs: Long = 0L
    private var recordRoute: Boolean = false
    private val mainHandler = android.os.Handler(Looper.getMainLooper())
    private var expiryRunnable: Runnable? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopPublisher(stopOnServer = true)
            return START_NOT_STICKY
        }
        val stateStore = LiveLocationSessionStore(applicationContext)
        val restored = if (intent == null) stateStore.read() else null
        val id = (intent?.getStringExtra(EXTRA_SESSION_ID) ?: restored?.sessionId)?.takeIf { it.matches(UUID_PATTERN) }
        val expiry = intent?.getLongExtra(EXTRA_EXPIRES_AT, 0L)?.takeIf { it > 0L } ?: restored?.expiresAtEpochMs ?: 0L
        val route = intent?.getBooleanExtra(EXTRA_RECORD_ROUTE, false) ?: restored?.recordRoute ?: false
        if (id == null || expiry <= System.currentTimeMillis()) {
            stateStore.clear()
            stopSelf()
            return START_NOT_STICKY
        }
        stopping.set(false)
        activeSessionId = id
        expiresAtEpochMs = expiry
        recordRoute = route
        if (!stateStore.write(id, expiry, route)) {
            stopPublisher(stopOnServer = true)
            return START_NOT_STICKY
        }
        expiryRunnable?.let(mainHandler::removeCallbacks)
        expiryRunnable = Runnable { if (activeSessionId == id) stopPublisher(stopOnServer = true) }
        mainHandler.postDelayed(expiryRunnable!!, (expiry - System.currentTimeMillis()).coerceAtLeast(1L))
        ensureNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else startForeground(NOTIFICATION_ID, notification)
        beginLocationUpdates()
        return START_STICKY
    }

    private fun beginLocationUpdates() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            stopPublisher(stopOnServer = true)
            return
        }
        val manager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        locationManager = manager
        val providers = runCatching { manager.getProviders(true) }
            .getOrDefault(emptyList())
            .filter { it == LocationManager.GPS_PROVIDER || it == LocationManager.NETWORK_PROVIDER }
        if (providers.isEmpty()) {
            stopPublisher(stopOnServer = true)
            return
        }
        val locationListener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                publish(location)
            }
            @Deprecated("Deprecated in Android")
            override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
        }
        listener = locationListener
        var requested = 0
        var bestLastKnown: Location? = null
        providers.forEach { provider ->
            val registered = runCatching {
                manager.requestLocationUpdates(provider, MIN_UPDATE_INTERVAL_MS, 0f, locationListener, Looper.getMainLooper())
                true
            }.getOrDefault(false)
            if (registered) requested++
            val lastKnown = runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
            if (lastKnown != null && (bestLastKnown == null || lastKnown.time > bestLastKnown!!.time ||
                    (lastKnown.time == bestLastKnown!!.time && lastKnown.accuracy < bestLastKnown!!.accuracy))) {
                bestLastKnown = lastKnown
            }
        }
        if (requested == 0) {
            stopPublisher(stopOnServer = true)
            return
        }
        bestLastKnown?.let(::publish)
    }

    private fun publish(location: Location) {
        val id = activeSessionId ?: return
        if (stopping.get()) return
        if (System.currentTimeMillis() >= expiresAtEpochMs) {
            stopPublisher(stopOnServer = true)
            return
        }
        serviceScope.launch {
            try {
                val store = SecureSessionStore(applicationContext)
                var session = store.read() ?: run { stopPublisher(stopOnServer = false); return@launch }
                val gateway = SupabaseGateway(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_PUBLISHABLE_KEY)
                if (session.expiresAtEpochSeconds <= System.currentTimeMillis() / 1000L + 60L) {
                    val refreshed = gateway.refresh(session)
                    if (refreshed.value == null || !store.write(refreshed.value!!)) {
                        stopPublisher(stopOnServer = false)
                        return@launch
                    }
                    session = refreshed.value!!
                }
                val result = gateway.updateLiveLocation(session, id, location.latitude, location.longitude,
                    if (location.hasAccuracy()) location.accuracy.toDouble() else null, recordRoute)
                if (result.error != null && (result.statusCode == 401 || result.statusCode == 403)) stopPublisher(stopOnServer = false)
            } catch (_: Exception) {
                // Temporary radio/network failures are retried by the next location update.
            }
        }
    }

    private fun stopPublisher(stopOnServer: Boolean) {
        if (!stopping.compareAndSet(false, true)) return
        runCatching { listener?.let { locationManager?.removeUpdates(it) } }
        val id = activeSessionId
        expiryRunnable?.let(mainHandler::removeCallbacks)
        expiryRunnable = null
        LiveLocationSessionStore(applicationContext).clear()
        if (stopOnServer && id != null) {
            serviceScope.launch {
                runCatching {
                    val store = SecureSessionStore(applicationContext)
                    val session = store.read()
                    if (session != null) SupabaseGateway(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_PUBLISHABLE_KEY).stopLiveLocation(session, id)
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        } else {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun buildNotification(): Notification = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.ic_menu_mylocation)
        .setContentTitle("Pulse: передача геопозиции")
        .setContentText("Ваше местоположение обновляется для участников выбранной группы.")
        .setOngoing(true)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .build()

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Live location", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Показывает, что Pulse передаёт геопозицию группе"
                })
            }
        }
    }

    override fun onDestroy() {
        runCatching { listener?.let { locationManager?.removeUpdates(it) } }
        // Do not clear the encrypted recovery record here: Android may recreate a
        // START_STICKY service after process death. Explicit stop/expiry clears it.
        expiryRunnable?.let(mainHandler::removeCallbacks)
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.pulse.messenger.location.START"
        const val ACTION_STOP = "com.pulse.messenger.location.STOP"
        const val EXTRA_SESSION_ID = "session_id"
        const val EXTRA_EXPIRES_AT = "expires_at_epoch_ms"
        const val EXTRA_RECORD_ROUTE = "record_route"
        private const val CHANNEL_ID = "pulse_live_location"
        private const val NOTIFICATION_ID = 8062
        private const val MIN_UPDATE_INTERVAL_MS = 15_000L
        private val UUID_PATTERN = Regex("[0-9a-fA-F-]{36}")
    }
}
