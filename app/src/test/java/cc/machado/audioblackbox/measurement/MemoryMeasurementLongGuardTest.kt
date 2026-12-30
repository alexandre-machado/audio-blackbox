package cc.machado.audioblackbox.measurement

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MemoryMeasurementLongGuardTest {
    private val mib = MemoryMeasurementPolicy.CHUNK_BYTES.toLong()

    @Test fun stableReadingsDoNotStopUntilEightHourDeadline() {
        var now = 0L
        val stable = sample()
        val guard = MemoryMeasurementLongGuard(0, { now }, { stable }, {})
        repeat(8 * 60 * 30) { index ->
            now = index * MemoryMeasurementPolicy.LONG_CHECK_MS
            assertNull("stopped at $now ms in stable conditions", guard.stopReason(false))
        }
        now = MemoryMeasurementPolicy.LONG_LIMIT_MS
        assertEquals("eight-hour limit", guard.stopReason(false))
    }

    @Test fun eachUnsafeConditionStopsAndTransientHeapPressureGetsOneRecheck() {
        var reading = sample()
        var gcCalls = 0
        val guard = MemoryMeasurementLongGuard(0, { 1_000 }, { reading }) {
            gcCalls++
            reading = reading.copy(heapUsed = 140 * mib)
        }
        assertEquals("cancelled", guard.stopReason(true))
        reading = sample().copy(recording = false)
        assertEquals("capture stopped", guard.stopReason(false))
        reading = sample().copy(systemLow = true)
        assertEquals("system low memory or less than 64 MiB above threshold", guard.stopReason(false))
        reading = sample().copy(systemAvailable = 260 * mib)
        assertEquals("system low memory or less than 64 MiB above threshold", guard.stopReason(false))
        reading = sample().copy(batteryPercent = 19)
        assertEquals("battery below 20%", guard.stopReason(false))
        reading = sample().copy(heapUsed = 164 * mib)
        assertNull(guard.stopReason(false))
        assertEquals(1, gcCalls)

        var fixed = sample().copy(heapUsed = 164 * mib)
        val exhausted = MemoryMeasurementLongGuard(0, { 1_000 }, { fixed }) {
            fixed = fixed.copy(heapUsed = 164 * mib)
        }
        assertEquals("app heap headroom exhausted after GC", exhausted.stopReason(false))
    }

    private fun sample() = MemoryMeasurementLongGuard.Sample(
        recording = true, systemAvailable = 1000 * mib, systemThreshold = 200 * mib,
        systemLow = false, heapUsed = 140 * mib, heapMax = 192 * mib,
        batteryPercent = 80,
    )
}
