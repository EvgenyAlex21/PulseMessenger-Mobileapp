package com.pulse.messenger.data

import java.util.Locale
import kotlin.math.max

/** Deterministic client-side guards that mirror the authoritative social-feed SQL constraints. */
object SocialFeedPolicies {
    const val MAX_POST_CHARS = 2000
    const val MAX_COMMENT_CHARS = 1000
    const val MAX_MEDIA_ITEMS = 10
    const val MAX_IMAGE_BYTES = 15L * 1024L * 1024L
    const val MAX_VIDEO_BYTES = 100L * 1024L * 1024L
    const val MAX_VIDEO_DURATION_MS = 15L * 60L * 1000L
    const val MAX_CLIP_DURATION_MS = 90_000L

    fun isValidClip(mimeType: String, durationMs: Long, mediaCount: Int): Boolean =
        mimeType.equals("video/mp4", ignoreCase = true) && mediaCount == 1 &&
            durationMs in 1_000L..MAX_CLIP_DURATION_MS

    fun normalizeHashtag(raw: String): String? {
        val clean = raw.trim().removePrefix("#").lowercase(Locale.ROOT)
            .filter { it.isLetterOrDigit() || it == '_' }
            .take(48)
        return clean.takeIf { it.isNotBlank() }
    }

    fun canViewPost(
        audience: String,
        isAuthor: Boolean,
        areFriends: Boolean,
        explicitlyExcluded: Boolean,
        blockedEitherWay: Boolean,
        moderationStatus: String
    ): Boolean {
        if (blockedEitherWay || explicitlyExcluded || moderationStatus != "visible") return false
        return when (audience) {
            "public" -> true
            "friends" -> isAuthor || areFriends
            "only_me" -> isAuthor
            else -> false
        }
    }

    /** Engagement ranking is a bounded freshness-weighted signal, not a follower-count sort. */
    fun recommendationScore(likes: Int, comments: Int, shares: Int, views: Int, ageHours: Double): Double {
        val engagement = max(0, likes) * 2.0 + max(0, comments) * 3.0 + max(0, shares) * 4.0 + max(0, views)
        return engagement / (1.0 + (ageHours.coerceAtLeast(0.0) / 24.0))
    }
}
