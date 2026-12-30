package com.pulse.messenger.data

import org.junit.Assert.*
import org.junit.Test

class StoriesStickersPoliciesTest {
    @Test fun storyAudienceRespectsSelectedAndExcludedUsers() {
        assertTrue(StoryMediaPolicy.canView("public", false, false, false, false, false, false))
        assertTrue(StoryMediaPolicy.canView("friends", false, false, true, false, false, false))
        assertFalse(StoryMediaPolicy.canView("friends", false, false, false, false, false, false))
        assertTrue(StoryMediaPolicy.canView("close_friends", false, false, true, true, false, false))
        assertTrue(StoryMediaPolicy.canView("selected", false, false, false, false, true, false))
        assertFalse(StoryMediaPolicy.canView("selected", false, false, false, false, false, false))
        assertFalse(StoryMediaPolicy.canView("public", false, true, true, true, true, false))
        assertFalse(StoryMediaPolicy.canView("public", false, false, true, true, true, true))
        assertTrue(StoryMediaPolicy.canView("invalid", true, true, false, false, false, true))
    }

    @Test fun storyValidationRejectsInvalidMediaAndEmptySelectedAudience() {
        assertNull(StoryMediaPolicy.validate("video/mp4", 1_000_000, "friends", 0, 0, 100))
        assertNotNull(StoryMediaPolicy.validate("application/pdf", 100, "friends", 0, 0, 0))
        assertNotNull(StoryMediaPolicy.validate("audio/mp4", 0, "friends", 0, 0, 0))
        assertNotNull(StoryMediaPolicy.validate("image/jpeg", 100, "selected", 0, 0, 0))
        assertNotNull(StoryMediaPolicy.validate("image/jpeg", 100, "friends", 0, 1001, 0))
    }

    @Test fun stickerValidationEnforcesSupportedAssetsAndLimits() {
        assertNull(StickerAssetPolicy.validate("image/gif", 100_000, 512, 512, 119))
        assertNull(StickerAssetPolicy.validate("video/webm", 500_000, 640, 640, 0))
        assertNotNull(StickerAssetPolicy.validate("application/pdf", 100, 100, 100, 0))
        assertNotNull(StickerAssetPolicy.validate("image/png", StickerAssetPolicy.MAX_FILE_BYTES + 1, 100, 100, 0))
        assertNotNull(StickerAssetPolicy.validate("image/png", 100, 0, 100, 0))
        assertNotNull(StickerAssetPolicy.validate("image/png", 100, 100, 100, 120))
    }

    @Test fun privateUnapprovedPacksCannotSendAssets() {
        assertTrue(StickerAssetPolicy.canSend(true, true))
        assertFalse(StickerAssetPolicy.canSend(false, true))
        assertFalse(StickerAssetPolicy.canSend(true, false))
    }
}
