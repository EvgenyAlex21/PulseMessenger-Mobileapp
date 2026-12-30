package com.pulse.messenger.push

import android.content.Context
import com.pulse.messenger.data.NotificationMasterRevisionPolicy

/** Device cache for the account-wide push switch. Server-side filtering remains authoritative. */
object NotificationSettingsCache {
    private const val PREFIX = "pulse_notification_master_"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_UPDATED_AT = "updated_at_epoch_ms"

    fun isMasterEnabled(context: Context, userId: String?): Boolean {
        if (userId.isNullOrBlank()) return true
        return preferences(context, userId).getBoolean(KEY_ENABLED, true)
    }

    /** Local optimistic write protects a just-changed preference while the RPC is in flight. */
    fun cacheMasterEnabled(context: Context, userId: String, enabled: Boolean) {
        val prefs = preferences(context, userId)
        prefs.edit()
            .putBoolean(KEY_ENABLED, enabled)
            .putLong(KEY_UPDATED_AT, System.currentTimeMillis())
            .apply()
    }

    /** Applies a server value only when its DB revision is not older than the local decision. */
    fun cacheServerMasterEnabled(context: Context, userId: String, enabled: Boolean, updatedAtEpochMs: Long) {
        if (updatedAtEpochMs < 0L) return
        val prefs = preferences(context, userId)
        synchronized(prefs) {
            val currentRevision = prefs.getLong(KEY_UPDATED_AT, 0L)
            if (NotificationMasterRevisionPolicy.shouldApplyServerRevision(currentRevision, updatedAtEpochMs)) {
                prefs.edit()
                    .putBoolean(KEY_ENABLED, enabled)
                    .putLong(KEY_UPDATED_AT, updatedAtEpochMs)
                    .apply()
            }
        }
    }

    private fun preferences(context: Context, userId: String) =
        context.getSharedPreferences(PREFIX + userId, Context.MODE_PRIVATE)
}
