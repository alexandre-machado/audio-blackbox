package cc.machado.audioblackbox.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomaticMemoryPolicyTest {
    private val mib = 1024L * 1024L
    private val gib = 1024L * mib

    @Test fun productionGateIgnoresStoredOptIn() {
        assertEquals(false, AutomaticMemoryPolicy.enabledForBuild(requested = true, testBuild = false))
        assertEquals(false, AutomaticMemoryPolicy.enabledForBuild(requested = false, testBuild = true))
        assertEquals(true, AutomaticMemoryPolicy.enabledForBuild(requested = true, testBuild = true))
    }

    @Test fun ceilingReservesThePhysicalRolloverBlock() {
        // A 128 MiB heap with 32 MiB already used admits 64 logical blocks after
        // the queue's rollover block and the two live-allocation guard blocks.
        assertEquals(64, AutomaticMemoryPolicy.ceilingBlocks(128 * mib, 32 * mib, 0, 4 * gib, 16 * gib))
    }

    @Test fun allThreeQualityFloorsCoverAtLeastFiveMinutes() {
        for (preset in QualityPreset.entries) {
            val blocks = AutomaticMemoryPolicy.minimumBlocks(preset.bytesPerSecond)
            assertTrue(blocks.toLong() * AutomaticMemoryPolicy.BLOCK_BYTES >= preset.bytesPerSecond * 300L)
            assertTrue((blocks - 1L) * AutomaticMemoryPolicy.BLOCK_BYTES < preset.bytesPerSecond * 300L)
        }
    }

    @Test fun eachIndependentLimitCanBeTheBindingCap() {
        // Oracle: changing only one input can reduce the offer below the others.
        val roomy = AutomaticMemoryPolicy.ceilingBlocks(512 * mib, 32 * mib, 32 * mib, 4 * gib, 16 * gib)
        val heapBound = AutomaticMemoryPolicy.ceilingBlocks(128 * mib, 32 * mib, 32 * mib, 4 * gib, 16 * gib)
        val systemBound = AutomaticMemoryPolicy.ceilingBlocks(512 * mib, 32 * mib, 32 * mib, 64 * mib, 16 * gib)
        val playBound = AutomaticMemoryPolicy.ceilingBlocks(1024 * mib, 32 * mib, 32 * mib, 4 * gib, 4 * gib)
        assertTrue(heapBound < roomy)
        assertTrue(systemBound < roomy)
        assertTrue(playBound < AutomaticMemoryPolicy.ceilingBlocks(1024 * mib, 32 * mib, 32 * mib, 4 * gib, 16 * gib))
    }

    @Test fun floorRefusesUnsafeOfferInsteadOfDisplayingFewerMinutes() {
        val floor = AutomaticMemoryPolicy.minimumBlocks(QualityPreset.VOICE.bytesPerSecond)
        assertNull(AutomaticMemoryPolicy.admissibleCeilingBlocks(QualityPreset.VOICE.bytesPerSecond, floor - 1))
        assertEquals(floor, AutomaticMemoryPolicy.admissibleCeilingBlocks(QualityPreset.VOICE.bytesPerSecond, floor))
    }
}
