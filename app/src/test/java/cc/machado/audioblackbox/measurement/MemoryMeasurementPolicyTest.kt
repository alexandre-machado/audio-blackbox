package cc.machado.audioblackbox.measurement

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import cc.machado.audioblackbox.BuildConfig

class MemoryMeasurementPolicyTest {
    @Test fun budgetReservesHeadroomAndHonoursSystemMemory() {
        val mib = MemoryMeasurementPolicy.CHUNK_BYTES.toLong()
        assertEquals(26, MemoryMeasurementPolicy.additionalChunks(100 * mib, 20 * mib, 100 * mib, 10 * mib))
        assertEquals(0, MemoryMeasurementPolicy.additionalChunks(100 * mib, 84 * mib, 200 * mib, 10 * mib))
        assertEquals(0, MemoryMeasurementPolicy.additionalChunks(100 * mib, 20 * mib, 34 * mib, 2 * mib))
        assertTrue(MemoryMeasurementPolicy.systemPressure(74 * mib, 10 * mib, false))
        assertFalse(MemoryMeasurementPolicy.systemPressure(75 * mib, 10 * mib, false))
        assertTrue(MemoryMeasurementPolicy.systemPressure(200 * mib, 10 * mib, true))
    }

    @Test fun realLoadMustRaiseResidentMemory() {
        val mib = MemoryMeasurementPolicy.CHUNK_BYTES.toLong()
        assertEquals(MemoryMeasurementPolicy.LoadValidity.VALID,
            MemoryMeasurementPolicy.loadValidity(10 * mib, 40 * mib, 49 * mib))
        assertEquals(MemoryMeasurementPolicy.LoadValidity.INSUFFICIENT_RSS_RISE,
            MemoryMeasurementPolicy.loadValidity(10 * mib, 40 * mib, 48 * mib))
        assertEquals(MemoryMeasurementPolicy.LoadValidity.UNAVAILABLE,
            MemoryMeasurementPolicy.loadValidity(10 * mib, null, 50 * mib))
    }

    @Test fun longFillLeavesGapBelowHeapStopAndBaselineRequiresReturn() {
        val mib = MemoryMeasurementPolicy.CHUNK_BYTES.toLong()
        val target = MemoryMeasurementPolicy.additionalChunks(
            192 * mib, 20 * mib, 1000 * mib, 200 * mib,
            MemoryMeasurementPolicy.LONG_FILL_PERCENT)
        assertEquals(122, target)
        assertFalse(MemoryMeasurementPolicy.heapStop((20 + target) * mib, 192 * mib))
        assertTrue(MemoryMeasurementPolicy.heapStop(162 * mib, 192 * mib))
        assertTrue(MemoryMeasurementPolicy.nearBaseline(40 * mib, 42 * mib))
        assertFalse(MemoryMeasurementPolicy.nearBaseline(40 * mib, 43 * mib))
        assertTrue(MemoryMeasurementPolicy.hasEnoughValidTrials(2, 2))
        assertTrue(MemoryMeasurementPolicy.hasEnoughValidTrials(3, 2))
        assertFalse(MemoryMeasurementPolicy.hasEnoughValidTrials(1, 3))
        assertFalse(MemoryMeasurementPolicy.hasEnoughValidTrials(3, 1))
    }

    @Test fun cancellationAndBatteryStopLongRun() {
        assertTrue(MemoryMeasurementPolicy.shouldStop(0, 100, 100, true))
        assertTrue(MemoryMeasurementPolicy.shouldStop(100, 100, 100, false))
        assertTrue(MemoryMeasurementPolicy.shouldStop(0, 100, 19, false))
        assertFalse(MemoryMeasurementPolicy.shouldStop(99, 100, 20, false))
        assertEquals(9L, MemoryMeasurementPolicy.median(listOf(12, 3, 9)))
        assertEquals(15_001L, MemoryMeasurementPolicy.median(listOf(15_001, 3, 15_001)))
    }

    @Test fun buildMarkerDefaultsOffAndMatchesCiTrack() {
        val expected = System.getenv("AB_TEST_VERSION") == "true"
        assertEquals(expected, BuildConfig.IS_TEST_VERSION)
    }
}
