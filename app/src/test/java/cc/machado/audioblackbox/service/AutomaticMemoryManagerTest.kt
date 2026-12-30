package cc.machado.audioblackbox.service

import cc.machado.audioblackbox.audio.AutomaticBufferSnapshot
import cc.machado.audioblackbox.audio.AutomaticMemoryPolicy
import cc.machado.audioblackbox.audio.BlockDropResult
import cc.machado.audioblackbox.audio.ResizeOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomaticMemoryManagerTest {
    private val block = AutomaticMemoryPolicy.BLOCK_BYTES

    @Test fun callbackDuringMeasurementReleasesLoadAndRemeasuresBeforeAnyCut() {
        val port = FakePort().apply {
            measuring = true
            loadHeld = true
            loadedSystemCeiling = 14
            cleanSystemCeiling = 20
        }
        val manager = AutomaticMemoryManager(port)
        assertNull(manager.manageAutomaticMemory(forcePressure = true, nowMs = 0))
        assertEquals(1, port.cancellations)
        assertEquals(1, port.reclaims)
        assertTrue("must sample again after releasing the load", port.ceilingSamples >= 2)
        assertEquals(0, port.cuts)
        assertFalse(port.warning)
    }

    @Test fun periodicPollChecksSystemRamDuringMeasurementAndCutsOnlyPersistentShortfall() {
        val port = FakePort().apply {
            measuring = true
            loadHeld = true
            loadedSystemCeiling = 15
            cleanSystemCeiling = 18
        }
        val observation = AutomaticMemoryManager(port).manageAutomaticMemory(false, 0)
        assertEquals(1, port.cancellations)
        assertEquals(2, port.cuts)
        assertEquals(18, port.blocks)
        assertTrue("a real cut counts before the first stable ceiling", observation != null)
        assertTrue(port.warning)
    }

    @Test fun healthyRamHoldsCapacityWhileMeasurementRuns() {
        val port = FakePort().apply { measuring = true; cleanSystemCeiling = 20 }
        assertNull(AutomaticMemoryManager(port).manageAutomaticMemory(false, 0))
        assertEquals(0, port.cancellations)
        assertEquals(0, port.cuts)
        assertEquals(20, port.blocks)
    }

    @Test fun incompleteMeasurementCancellationNeverUsesItsLoadedHeapToCut() {
        val port = FakePort().apply {
            measuring = true
            loadHeld = true
            cancellationCompletes = false
            loadedSystemCeiling = 12
        }
        assertNull(AutomaticMemoryManager(port).manageAutomaticMemory(true, 0))
        assertEquals(0, port.cuts)
        assertEquals(0, port.reclaims)
    }

    @Test fun qualityChangeBetweenSnapshotAndFormatReadHoldsInsteadOfCrashing() {
        val port = FakePort().apply {
            blocks = 10
            bytesPerSecond = 176_400 // higher quality needs more than ten blocks for five minutes
        }
        assertNull(AutomaticMemoryManager(port).manageAutomaticMemory(false, 0))
        assertEquals(0, port.cuts)
        assertEquals(10, port.blocks)
    }

    @Test fun initialFiveMinuteCapacityIsNotRecordedUntilFirstStableCeiling() {
        val port = FakePort()
        val manager = AutomaticMemoryManager(port)
        assertNull(manager.manageAutomaticMemory(false, 0))
        assertNull(manager.manageAutomaticMemory(false, AutomaticMemoryPolicy.GROWTH_STABLE_MS - 1))
        assertEquals(10, manager.manageAutomaticMemory(false,
            AutomaticMemoryPolicy.GROWTH_STABLE_MS)?.minutes)
    }

    @Test fun sessionThatNeverReachesItsCeilingContributesNoFiveMinuteMinimum() {
        val port = FakePort().apply {
            blocks = 10
            bufferedBytes = 0L
            cleanSystemCeiling = 20
        }
        val manager = AutomaticMemoryManager(port)
        assertNull(manager.manageAutomaticMemory(false, 0))
        assertNull(manager.manageAutomaticMemory(false, 60L * 60_000L))
        assertEquals(10, port.blocks)
    }

    private inner class FakePort : AutomaticMemoryManager.Port {
        var blocks = 20
        var bytesPerSecond = 32_000
        var measuring = false
        var loadHeld = false
        var cancellationCompletes = true
        var loadedSystemCeiling = 20
        var cleanSystemCeiling = 20
        var cancellations = 0
        var reclaims = 0
        var ceilingSamples = 0
        var cuts = 0
        var warning = false
        var bufferedBytes: Long? = null

        override fun snapshot() = AutomaticBufferSnapshot(blocks * block,
            bufferedBytes ?: blocks.toLong() * block, (blocks + 1L) * block)
        override fun bytesPerSecond() = bytesPerSecond
        override fun ceilings(existingBytes: Long): AutomaticMemoryPolicy.Ceilings {
            ceilingSamples++
            return AutomaticMemoryPolicy.Ceilings(50,
                if (loadHeld) loadedSystemCeiling else cleanSystemCeiling, 50)
        }
        override fun reclaim() { reclaims++ }
        override fun measurementRunning() = measuring
        override fun cancelMeasurementAndAwaitRelease(): Boolean {
            cancellations++
            if (cancellationCompletes) { loadHeld = false; measuring = false }
            return cancellationCompletes
        }
        override fun grow(blocks: Int): ResizeOutcome { this.blocks = blocks; return ResizeOutcome.Applied }
        override fun cut(): BlockDropResult { blocks--; cuts++; return BlockDropResult(block, block) }
        override fun publishWarning(visible: Boolean) { warning = visible }
        override fun publishCapacity(minutes: Int) = Unit
    }
}
