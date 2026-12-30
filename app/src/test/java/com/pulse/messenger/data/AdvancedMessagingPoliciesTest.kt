package com.pulse.messenger.data

import org.junit.Assert.*
import org.junit.Test

class AdvancedMessagingPoliciesTest {
    private fun draft(revision: Long, hash: String, device: String, time: Long) =
        EncryptedDraftSnapshot("chat", device, revision, "opaque-$hash", hash, time)

    @Test fun higherRevisionWinsRegardlessOfClockSkew() {
        val result = resolveDraftConflict(draft(5, "a", "a-device-123", 100), draft(4, "b", "b-device-123", 900))
        assertEquals(DraftConflictResolution.LOCAL_WINS, result.resolution)
        assertEquals(5L, result.snapshot.revision)
        assertFalse(result.requiresUserReview)
    }

    @Test fun sameRevisionDifferentPayloadPreservesBothAndRequiresReview() {
        val result = resolveDraftConflict(draft(7, "a", "a-device-123", 200), draft(7, "b", "b-device-123", 100))
        assertEquals(DraftConflictResolution.CONFLICT_REQUIRES_REVIEW, result.resolution)
        assertTrue(result.requiresUserReview)
        assertEquals(2, result.conflictingSnapshots.size)
        assertEquals(setOf("a", "b"), result.conflictingSnapshots.map { it.payloadHash }.toSet())
    }

    @Test fun identicalDraftsAreIdempotent() {
        val result = resolveDraftConflict(draft(2, "same", "a-device-123", 200), draft(2, "same", "b-device-123", 100))
        assertFalse(result.requiresUserReview)
        assertEquals("same", result.snapshot.payloadHash)
    }

    @Test fun readBasedExpiryWaitsForFirstRead() {
        assertNull(MessageRetentionPolicy.expiresAtEpochMs(1_000, 3_600, null, true))
        assertEquals(3_601_000L, MessageRetentionPolicy.expiresAtEpochMs(1_000, 3_600, 1_000, true))
    }

    @Test fun scheduledMessageMustBeFutureAndWithinOneYear() {
        assertTrue(ScheduledMessagePolicy.validate(61_000, 1_000))
        assertFalse(ScheduledMessagePolicy.validate(60_999, 1_000))
        assertFalse(ScheduledMessagePolicy.validate(1_000, 1_000))
        assertFalse(ScheduledMessagePolicy.validate(1_000 + ScheduledMessagePolicy.MAX_SCHEDULE_AHEAD_MS + 1, 1_000))
    }

    @Test fun callQualityUsesWorstMetric() {
        assertEquals(CallQualityBand.EXCELLENT, classifyCallQuality(80, 10, 0.1))
        assertEquals(CallQualityBand.POOR, classifyCallQuality(80, 10, 6.0))
        assertEquals(CallQualityBand.CRITICAL, classifyCallQuality(700, 10, 0.0))
        assertEquals(CallQualityBand.UNKNOWN, classifyCallQuality(null, null, null))
    }
    @Test fun outboxRetriesTransientNetworkErrorsOnly() {
        assertTrue(OutboxRetryPolicy.isRetryableNetworkError("java.net.SocketTimeoutException: timeout"))
        assertFalse(OutboxRetryPolicy.isRetryableNetworkError("permission denied: not a chat member"))
    }

}
