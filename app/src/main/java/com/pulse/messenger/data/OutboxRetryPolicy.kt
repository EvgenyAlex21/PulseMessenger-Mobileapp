package com.pulse.messenger.data

object OutboxRetryPolicy {
    private val transientMarkers = listOf(
        "unable to resolve", "unknownhost", "timeout", "timed out", "failed to connect",
        "connection reset", "connection refused", "network is unreachable", "socket",
        "unexpected end of stream", "temporarily unavailable", "bad gateway",
        "service unavailable", "gateway timeout", "internal server error", "502", "503", "504"
    )

    fun isRetryableNetworkError(error: String?): Boolean =
        transientMarkers.any(error.orEmpty().lowercase()::contains)

    /** HTTP failures that should not advance an offline-history cursor or discard queued work. */
    fun isRetryableStatus(statusCode: Int?): Boolean = statusCode == null || statusCode == 0 ||
        statusCode in setOf(401, 408, 425, 429) || statusCode in 500..599

    fun isRetryable(error: String?, statusCode: Int?): Boolean =
        isRetryableNetworkError(error) || isRetryableStatus(statusCode)
}
