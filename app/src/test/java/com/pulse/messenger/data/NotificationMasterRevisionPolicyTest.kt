package com.pulse.messenger.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationMasterRevisionPolicyTest {
    @Test fun queuedOlderPushCannotUndoNewerLocalDisable() {
        assertFalse(NotificationMasterRevisionPolicy.shouldApplyServerRevision(2_000, 1_000))
    }

    @Test fun newerRemotePreferenceCanUpdateAnotherDevice() {
        assertTrue(NotificationMasterRevisionPolicy.shouldApplyServerRevision(1_000, 2_000))
    }

    @Test fun sameRevisionIsIdempotent() {
        assertTrue(NotificationMasterRevisionPolicy.shouldApplyServerRevision(2_000, 2_000))
    }
}
