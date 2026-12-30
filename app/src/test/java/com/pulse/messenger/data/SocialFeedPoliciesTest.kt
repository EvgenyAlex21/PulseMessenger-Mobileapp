package com.pulse.messenger.data

import org.junit.Assert.*
import org.junit.Test

class SocialFeedPoliciesTest {
    @Test fun clipsRequireOneMp4AndAtMostNinetySeconds() {
        assertTrue(SocialFeedPolicies.isValidClip("video/mp4", 90_000, 1))
        assertFalse(SocialFeedPolicies.isValidClip("video/mp4", 90_001, 1))
        assertFalse(SocialFeedPolicies.isValidClip("video/mp4", 10_000, 2))
        assertFalse(SocialFeedPolicies.isValidClip("video/webm", 10_000, 1))
    }

    @Test fun hashtagNormalizationIsStableAndBounded() {
        assertEquals("pulse_новости", SocialFeedPolicies.normalizeHashtag(" #Pulse_Новости "))
        assertEquals("abc", SocialFeedPolicies.normalizeHashtag("#abc!!!"))
        assertNull(SocialFeedPolicies.normalizeHashtag("###"))
        assertEquals(48, SocialFeedPolicies.normalizeHashtag("#" + "x".repeat(60))!!.length)
    }

    @Test fun privacyRulesApplyExclusionsAndBlocksBeforeAudience() {
        assertTrue(SocialFeedPolicies.canViewPost("public", false, false, false, false, "visible"))
        assertTrue(SocialFeedPolicies.canViewPost("friends", false, true, false, false, "visible"))
        assertFalse(SocialFeedPolicies.canViewPost("friends", false, false, false, false, "visible"))
        assertTrue(SocialFeedPolicies.canViewPost("only_me", true, false, false, false, "visible"))
        assertFalse(SocialFeedPolicies.canViewPost("public", false, false, true, false, "visible"))
        assertFalse(SocialFeedPolicies.canViewPost("public", false, false, false, true, "visible"))
        assertFalse(SocialFeedPolicies.canViewPost("public", false, false, false, false, "limited"))
    }

    @Test fun recommendationsRewardFreshEngagement() {
        val fresh = SocialFeedPolicies.recommendationScore(10, 4, 2, 100, 1.0)
        val old = SocialFeedPolicies.recommendationScore(10, 4, 2, 100, 168.0)
        assertTrue(fresh > old)
        assertEquals(0.0, SocialFeedPolicies.recommendationScore(-1, -1, -1, -1, 0.0), 0.001)
    }
}
