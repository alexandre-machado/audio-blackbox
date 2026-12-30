package cc.machado.audioblackbox.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class AutomaticMemoryPressureTest {
    @Test fun periodicUncollectedGarbageNeverCutsInOneSimulatedHour() {
        val pressure = AutomaticMemoryPressure()
        var collections = 0
        for (second in 0..3600 step 5) {
            // The heap sample includes short-lived allocations; a clean sample has ample room.
            val assessment = pressure.assess(second * 1000L, 20,
                AutomaticMemoryPolicy.Ceilings(heap = 10, system = 32, play = 32)) {
                collections++
                AutomaticMemoryPolicy.Ceilings(heap = 32, system = 32, play = 32)
            }
            assertEquals("cut from collectible garbage at ${second}s", 20, assessment.cutCeiling)
        }
        assertEquals(61, collections) // initial collection, then at most once per minute
    }

    @Test fun actualSystemPressureCutsImmediatelyWithoutCollection() {
        val pressure = AutomaticMemoryPressure()
        var collections = 0
        val assessment = pressure.assess(0, 20,
            AutomaticMemoryPolicy.Ceilings(heap = 32, system = 12, play = 32)) {
            collections++
            AutomaticMemoryPolicy.Ceilings(32, 12, 32)
        }
        assertEquals(12, assessment.cutCeiling)
        assertEquals(0, collections)
    }

    @Test fun persistentHeapPressureCutsOnlyAfterRecheck() {
        val pressure = AutomaticMemoryPressure()
        val assessment = pressure.assess(0, 20,
            AutomaticMemoryPolicy.Ceilings(heap = 10, system = 32, play = 32)) {
            AutomaticMemoryPolicy.Ceilings(heap = 11, system = 32, play = 32)
        }
        assertEquals(11, assessment.cutCeiling)
    }
}
