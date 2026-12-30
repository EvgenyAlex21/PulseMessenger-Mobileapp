package com.pulse.messenger.data

/** Rejects an older queued FCM preference snapshot after a newer account setting was saved. */
object NotificationMasterRevisionPolicy {
    fun shouldApplyServerRevision(localUpdatedAtEpochMs: Long, serverUpdatedAtEpochMs: Long): Boolean =
        serverUpdatedAtEpochMs >= localUpdatedAtEpochMs
}
