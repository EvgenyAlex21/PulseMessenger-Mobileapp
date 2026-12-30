package com.pulse.messenger.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallQualityRecoveryPolicyTest {
    @Test fun requiresThreeConsecutivePoorSamples() {
        val policy = CallQualityRecoveryPolicy()
        assertFalse(policy.observe(CallQualityBand.POOR, 1_000))
        assertFalse(policy.observe(CallQualityBand.CRITICAL, 16_000))
        assertTrue(policy.observe(CallQualityBand.POOR, 31_000))
        assertFalse(policy.hasReachedLimit())
    }

    @Test fun goodSampleResetsConsecutiveFailureCounter() {
        val policy = CallQualityRecoveryPolicy()
        assertFalse(policy.observe(CallQualityBand.POOR, 1_000))
        assertFalse(policy.observe(CallQualityBand.GOOD, 16_000))
        assertFalse(policy.observe(CallQualityBand.POOR, 31_000))
        assertFalse(policy.observe(CallQualityBand.POOR, 46_000))
        assertTrue(policy.observe(CallQualityBand.CRITICAL, 61_000))
    }

    @Test fun appliesCooldownAndMaximumRecoveryCount() {
        val policy = CallQualityRecoveryPolicy()
        assertFalse(policy.observe(CallQualityBand.POOR, 1_000))
        assertFalse(policy.observe(CallQualityBand.POOR, 16_000))
        assertTrue(policy.observe(CallQualityBand.POOR, 31_000))
        assertFalse(policy.observe(CallQualityBand.CRITICAL, 46_000))
        assertFalse(policy.observe(CallQualityBand.CRITICAL, 61_000))
        assertFalse(policy.observe(CallQualityBand.CRITICAL, 76_000))
        assertTrue(policy.observe(CallQualityBand.CRITICAL, 91_000))
        assertTrue(policy.hasReachedLimit())
        assertFalse(policy.observe(CallQualityBand.POOR, 106_000))
        assertFalse(policy.observe(CallQualityBand.POOR, 121_000))
        assertFalse(policy.observe(CallQualityBand.POOR, 136_000))
        assertFalse(policy.observe(CallQualityBand.POOR, 151_000))
        assertFalse(policy.observe(CallQualityBand.POOR, 166_000))
        assertFalse(policy.observe(CallQualityBand.POOR, 181_000))
    }

    @Test fun resetStartsANewCallPolicy() {
        val policy = CallQualityRecoveryPolicy()
        assertFalse(policy.observe(CallQualityBand.POOR, 1_000))
        assertFalse(policy.observe(CallQualityBand.POOR, 16_000))
        assertTrue(policy.observe(CallQualityBand.POOR, 31_000))
        policy.reset()
        assertFalse(policy.observe(CallQualityBand.POOR, 200_000))
        assertFalse(policy.observe(CallQualityBand.POOR, 215_000))
        assertTrue(policy.observe(CallQualityBand.POOR, 230_000))
    }
}
