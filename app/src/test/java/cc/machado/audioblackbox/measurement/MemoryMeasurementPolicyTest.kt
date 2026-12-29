package cc.machado.audioblackbox.measurement

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import cc.machado.audioblackbox.BuildConfig

class MemoryMeasurementPolicyTest {
    @Test fun budgetReservesHeadroomAndHonoursSystemMemory() {
        val mib = MemoryMeasurementPolicy.CHUNK_BYTES.toLong()
        assertEquals(32, MemoryMeasurementPolicy.additionalChunks(100 * mib, 20 * mib, 34 * mib))
        assertEquals(0, MemoryMeasurementPolicy.additionalChunks(100 * mib, 84 * mib, 100 * mib))
        assertEquals(0, MemoryMeasurementPolicy.additionalChunks(100 * mib, 20 * mib, 2 * mib))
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
