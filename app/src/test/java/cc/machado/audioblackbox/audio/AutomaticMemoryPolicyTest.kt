package cc.machado.audioblackbox.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomaticMemoryPolicyTest {
    @Test fun measurementFreezesCapacityUnlessAndroidReportsActualPressure() {
        assertEquals(AutomaticMemoryPolicy.MeasurementAction.HOLD_CAPACITY,
            AutomaticMemoryPolicy.measurementAction(running = true, systemPressure = false))
        assertEquals(AutomaticMemoryPolicy.MeasurementAction.CANCEL_AND_PROCEED,
            AutomaticMemoryPolicy.measurementAction(running = true, systemPressure = true))
        assertEquals(AutomaticMemoryPolicy.MeasurementAction.PROCEED,
            AutomaticMemoryPolicy.measurementAction(running = false, systemPressure = false))
    }
    private val mib = 1024L * 1024L
    private val gib = 1024L * mib

    @Test fun stoppedLargeBufferIsReclaimedBeforeNextAutomaticAdmission() {
        val floor = AutomaticMemoryPolicy.minimumBlocks(QualityPreset.VOICE.bytesPerSecond)
        var reclaimed = false
        var samples = 0
        val admitted = AutomaticMemoryPolicy.admissionCeilingBlocks(QualityPreset.VOICE.bytesPerSecond,
            sample = { samples++; if (reclaimed) floor + 8 else floor - 1 },
            reclaim = { reclaimed = true })
        assertEquals(floor + 8, admitted)
        assertEquals(2, samples)
    }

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

    @Test fun realQueuedBufferRetainsFiveFullMinutesAfterPressureCutAtEachQuality() {
        val block = ByteArray(AutomaticMemoryPolicy.BLOCK_BYTES)
        for (preset in QualityPreset.entries) {
            val floor = AutomaticMemoryPolicy.minimumBlocks(preset.bytesPerSecond)
            val buffer = RingBuffer(capacityBytes = (floor + 1) * block.size,
                initialConfig = preset.config(5), blockQueueMode = true)
            repeat(floor + 1) { buffer.write(block) }
            val cut = buffer.dropOldestBlock()
            assertEquals(block.size, cut.lostAudioBytes)
            assertEquals(floor * block.size, buffer.capacityBytes)
            assertTrue("${preset.name}: lost part of the five-minute floor",
                buffer.bufferedDurationMillis() >= 300_000L)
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
