package com.pulse.messenger.data

/** Encrypted draft snapshot exchanged between devices. The payload is opaque to the server. */
data class EncryptedDraftSnapshot(
    val chatId: String,
    val deviceId: String,
    val revision: Long,
    val encryptedPayload: String,
    val payloadHash: String,
    val updatedAtEpochMs: Long
)

enum class DraftConflictResolution { LOCAL_WINS, REMOTE_WINS, IDENTICAL, CONFLICT_REQUIRES_REVIEW }

data class DraftMergeResult(
    val snapshot: EncryptedDraftSnapshot,
    val resolution: DraftConflictResolution,
    val requiresUserReview: Boolean,
    /** Both opaque versions are retained when equal revisions contain different content. */
    val conflictingSnapshots: List<EncryptedDraftSnapshot> = emptyList()
)

/**
 * Conservative conflict policy: revisions dominate timestamps; equal revisions
 * with different payloads preserve both opaque versions for explicit user review.
 */
fun resolveDraftConflict(
    local: EncryptedDraftSnapshot,
    remote: EncryptedDraftSnapshot
): DraftMergeResult {
    require(local.chatId == remote.chatId) { "Нельзя объединять черновики разных чатов." }
    require(local.revision > 0 && remote.revision > 0)
    return when {
        local.revision > remote.revision -> DraftMergeResult(local, DraftConflictResolution.LOCAL_WINS, false)
        remote.revision > local.revision -> DraftMergeResult(remote, DraftConflictResolution.REMOTE_WINS, false)
        local.payloadHash == remote.payloadHash -> DraftMergeResult(
            if (local.updatedAtEpochMs >= remote.updatedAtEpochMs) local else remote,
            DraftConflictResolution.IDENTICAL,
            false
        )
        else -> DraftMergeResult(
            if (local.updatedAtEpochMs >= remote.updatedAtEpochMs) local else remote,
            DraftConflictResolution.CONFLICT_REQUIRES_REVIEW,
            true,
            listOf(local, remote)
        )
    }
}

/** Supported disappearing-message intervals; zero disables automatic deletion. */
object MessageRetentionPolicy {
    val allowedTtlSeconds = setOf(0L, 3_600L, 86_400L, 604_800L, 2_592_000L)

    fun expiresAtEpochMs(sentAtEpochMs: Long, ttlSeconds: Long, readAtEpochMs: Long? = null, startFromRead: Boolean = false): Long? {
        require(ttlSeconds in allowedTtlSeconds) { "Неподдерживаемый срок хранения сообщения." }
        if (ttlSeconds == 0L) return null
        val start = if (startFromRead) readAtEpochMs ?: return null else sentAtEpochMs
        return Math.addExact(start, Math.multiplyExact(ttlSeconds, 1_000L))
    }
}

object ScheduledMessagePolicy {
    const val MAX_SCHEDULE_AHEAD_MS = 365L * 24 * 60 * 60 * 1000

    const val MIN_SCHEDULE_AHEAD_MS = 60_000L

    fun validate(scheduledAtEpochMs: Long, nowEpochMs: Long): Boolean =
        scheduledAtEpochMs - nowEpochMs >= MIN_SCHEDULE_AHEAD_MS && scheduledAtEpochMs - nowEpochMs <= MAX_SCHEDULE_AHEAD_MS
}

enum class CallQualityBand { EXCELLENT, GOOD, POOR, CRITICAL, UNKNOWN }

fun classifyCallQuality(rttMs: Int?, jitterMs: Int?, packetLossPercent: Double?): CallQualityBand {
    if (rttMs == null && jitterMs == null && packetLossPercent == null) return CallQualityBand.UNKNOWN
    val loss = packetLossPercent ?: 0.0
    val rtt = rttMs ?: 0
    val jitter = jitterMs ?: 0
    return when {
        loss >= 10.0 || rtt >= 500 || jitter >= 100 -> CallQualityBand.CRITICAL
        loss >= 5.0 || rtt >= 300 || jitter >= 50 -> CallQualityBand.POOR
        loss >= 2.0 || rtt >= 150 || jitter >= 30 -> CallQualityBand.GOOD
        else -> CallQualityBand.EXCELLENT
    }
}

/**
 * Hysteresis for automatic ICE recovery: isolated bad samples never restart a call.
 * Recovery is requested only after three consecutive POOR/CRITICAL samples, with a
 * 60-second cooldown and at most two quality-triggered attempts per call.
 */
class CallQualityRecoveryPolicy(
    private val requiredConsecutiveBadSamples: Int = 3,
    private val cooldownMs: Long = 60_000L,
    private val maxRecoveries: Int = 2
) {
    private var consecutiveBadSamples = 0
    private var recoveries = 0
    private var lastRecoveryAtMs = Long.MIN_VALUE

    init {
        require(requiredConsecutiveBadSamples >= 1)
        require(cooldownMs >= 0L)
        require(maxRecoveries >= 0)
    }

    @Synchronized
    fun observe(band: CallQualityBand, nowEpochMs: Long): Boolean {
        if (band != CallQualityBand.POOR && band != CallQualityBand.CRITICAL) {
            consecutiveBadSamples = 0
            return false
        }
        consecutiveBadSamples++
        if (consecutiveBadSamples < requiredConsecutiveBadSamples || recoveries >= maxRecoveries) return false
        val cooldownElapsed = lastRecoveryAtMs == Long.MIN_VALUE ||
            (nowEpochMs >= lastRecoveryAtMs && nowEpochMs - lastRecoveryAtMs >= cooldownMs)
        if (!cooldownElapsed) return false
        recoveries++
        lastRecoveryAtMs = nowEpochMs
        consecutiveBadSamples = 0
        return true
    }

    @Synchronized
    fun hasReachedLimit(): Boolean = recoveries >= maxRecoveries

    @Synchronized
    fun reset() {
        consecutiveBadSamples = 0
        recoveries = 0
        lastRecoveryAtMs = Long.MIN_VALUE
    }
}
