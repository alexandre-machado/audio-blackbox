package cc.machado.audioblackbox.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class AutomaticMemoryGovernorTest {
    private val block = AutomaticMemoryPolicy.BLOCK_BYTES.toLong()

    @Test fun growthWaitsForStableHeadroomAndApproachingCapacity() {
        val governor = AutomaticMemoryGovernor(minimumBlocks = 10)
        assertEquals(AutomaticMemoryGovernor.Decision.Hold, governor.tick(0, 10, 20, 2 * block))
        assertEquals(AutomaticMemoryGovernor.Decision.Hold, governor.tick(30_000, 10, 20, 2 * block))
        assertEquals(AutomaticMemoryGovernor.Decision.Grow(11), governor.tick(30_001, 10, 20, 9 * block))
        governor.allocationRefused()
        assertEquals(AutomaticMemoryGovernor.Decision.Hold, governor.tick(30_002, 10, 20, 9 * block))
    }

    @Test fun pressureCutsImmediatelyAndRestartsTheStabilityClock() {
        val governor = AutomaticMemoryGovernor(minimumBlocks = 10)
        governor.tick(0, 15, 20, 15 * block)
        assertEquals(AutomaticMemoryGovernor.Decision.Trim(11), governor.tick(5_000, 15, 11, 15 * block))
        assertEquals(AutomaticMemoryGovernor.Decision.Hold, governor.tick(10_000, 11, 20, 11 * block))
        assertEquals(AutomaticMemoryGovernor.Decision.Hold, governor.tick(35_000, 11, 20, 11 * block))
        assertEquals(AutomaticMemoryGovernor.Decision.Grow(12), governor.tick(40_000, 11, 20, 11 * block))
    }

    @Test fun floorIsNeverTrimmedBelowFiveMinutes() {
        val governor = AutomaticMemoryGovernor(minimumBlocks = 10)
        assertEquals(AutomaticMemoryGovernor.Decision.FloorUnsafe, governor.tick(0, 10, 9, 10 * block))
    }
}
