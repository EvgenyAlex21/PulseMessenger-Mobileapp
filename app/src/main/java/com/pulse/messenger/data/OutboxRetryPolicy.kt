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
}
