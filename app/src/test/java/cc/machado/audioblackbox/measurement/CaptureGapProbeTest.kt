package cc.machado.audioblackbox.measurement

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureGapProbeTest {
    @Test fun idleIsNotMeasuredAndAStallRemainsVisibleAfterCatchUp() {
        val probe = CaptureGapProbe()
        probe.sample(false, null, 0, 32_000)
        assertFalse(probe.result().measured)
        probe.sample(true, 0, 100, 32_000)
        probe.sample(true, 3_200, 200, 32_000)
        probe.sample(true, 3_200, 400, 32_000)
        probe.sample(true, 12_800, 500, 32_000)
        val result = probe.result()
        assertTrue(result.measured)
        assertEquals(0L, result.estimatedMissingMs)
        assertEquals(200L, result.maximumLagMs)
        assertEquals(300L, result.longestStallMs)
    }

    @Test fun pauseExcludesTimeAndRetainsMissingAudioEstimate() {
        val probe = CaptureGapProbe()
        probe.sample(true, 0, 0, 32_000)
        probe.sample(true, 1_600, 100, 32_000)
        probe.sample(false, 1_600, 10_000, 32_000)
        probe.sample(true, 1_600, 11_000, 32_000)
        probe.sample(true, 4_800, 11_100, 32_000)
        assertEquals(50L, probe.result().estimatedMissingMs)
    }
}
