package com.pulse.messenger.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OutboxRetryPolicyTest {
    @Test fun retriesTransientHttpResponsesAndNetworkFailures() {
        listOf(0, 401, 408, 425, 429, 500, 502, 503, 504).forEach {
            assertTrue("HTTP $it must be retried", OutboxRetryPolicy.isRetryableStatus(it))
        }
        assertTrue(OutboxRetryPolicy.isRetryableNetworkError("Unable to resolve host"))
        assertTrue(OutboxRetryPolicy.isRetryableNetworkError("Socket timeout"))
    }

    @Test fun permissionAndValidationFailuresAreNotTransient() {
        listOf(400, 403, 404, 409, 422).forEach {
            assertFalse("HTTP $it is not transient", OutboxRetryPolicy.isRetryableStatus(it))
        }
    }
}
