package com.pulse.messenger.calls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveKitQualityMetricsTest {
    @Test fun computesKilobitsPerSecondFromByteCounterDelta() {
        // 125,000 bytes received over one second is approximately 1,000 kbit/s.
        assertEquals(1_000, estimateInboundBitrateKbps(10_000, 135_000, 1_000) ?: -1)
    }

    @Test fun rejectsCounterResetAndNegativeValues() {
        assertNull(estimateInboundBitrateKbps(100, 90, 1_000))
        assertNull(estimateInboundBitrateKbps(-1, 100, 1_000))
    }

    @Test fun rejectsUnreasonableSamplingIntervals() {
        assertNull(estimateInboundBitrateKbps(0, 100, 0))
        assertNull(estimateInboundBitrateKbps(0, 100, 120_001))
    }

    @Test fun zeroDeltaIsAValidZeroBitrateSample() {
        assertEquals(0, estimateInboundBitrateKbps(500, 500, 15_000) ?: -1)
    }
}
