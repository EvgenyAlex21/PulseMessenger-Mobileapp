package com.pulse.messenger.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** Obtains a one-time current point. It never starts background or continuous location tracking. */
@SuppressLint("MissingPermission")
suspend fun awaitCurrentLocation(context: Context, timeoutMs: Long = 15_000L): Location? {
    val app = context.applicationContext
    val fineGranted = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val coarseGranted = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    if (!fineGranted && !coarseGranted) return null

    val manager = app.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
    val providers = runCatching { manager.getProviders(true) }.getOrDefault(emptyList())
    val provider = when {
        fineGranted && LocationManager.GPS_PROVIDER in providers -> LocationManager.GPS_PROVIDER
        LocationManager.NETWORK_PROVIDER in providers -> LocationManager.NETWORK_PROVIDER
        providers.isNotEmpty() -> providers.first()
        else -> return null
    }

    return withTimeoutOrNull(timeoutMs.coerceIn(1_000L, 30_000L)) {
        suspendCancellableCoroutine { continuation ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val cancellation = CancellationSignal()
                continuation.invokeOnCancellation { cancellation.cancel() }
                runCatching {
                    manager.getCurrentLocation(provider, cancellation, app.mainExecutor) { location ->
                        if (continuation.isActive) continuation.resume(location)
                    }
                }.onFailure {
                    if (continuation.isActive) continuation.resume(null)
                }
            } else {
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        if (continuation.isActive) continuation.resume(location)
                        runCatching { manager.removeUpdates(this) }
                    }
                    @Deprecated("Deprecated by Android")
                    override fun onStatusChanged(providerName: String?, status: Int, extras: android.os.Bundle?) = Unit
                    override fun onProviderEnabled(providerName: String) = Unit
                    override fun onProviderDisabled(providerName: String) = Unit
                }
                continuation.invokeOnCancellation { runCatching { manager.removeUpdates(listener) } }
                runCatching { manager.requestSingleUpdate(provider, listener, Looper.getMainLooper()) }
                    .onFailure { if (continuation.isActive) continuation.resume(null) }
            }
        }
    }
}
