package cc.machado.audioblackbox.measurement

import cc.machado.audioblackbox.audio.QualityPreset
import cc.machado.audioblackbox.audio.RingBuffer
import org.junit.Assert.assertEquals
import org.junit.Test

class CaptureMemoryGrowthTest {
    @Test fun recordingFillsOnlyTheInitiallyEmptyPartOfEachPresetBuffer() {
        // Oracle: a running capture raises the RSS allowance until its physical ring is full.
        for (preset in QualityPreset.entries) {
            val second = preset.bytesPerSecond
            val ring = RingBuffer(capacityBytes = second * 2, bytesPerSecond = second)
            val growth = CaptureMemoryGrowth(ring.writeCursor(), ring.capacityBytes)
            ring.write(ByteArray(second))
            assertEquals("$preset first second", second.toLong(), growth.bytesAt(ring.writeCursor()))
            assertEquals("$preset return target", 10_000L + second + 900L,
                growth.returnTarget(10_000L, 19_000L + second, ring.writeCursor()))
            ring.write(ByteArray(second * 2))
            assertEquals("$preset full ring", (second * 2).toLong(), growth.bytesAt(ring.writeCursor()))
        }
    }

    @Test fun alreadyFullBufferAddsNoCaptureGrowth() {
        val ring = RingBuffer(capacityBytes = 100, bytesPerSecond = 100)
        ring.write(ByteArray(100))
        val growth = CaptureMemoryGrowth(ring.writeCursor(), ring.capacityBytes)
        ring.write(ByteArray(100))
        assertEquals(0L, growth.bytesAt(ring.writeCursor()))
        assertEquals(1_900L, growth.returnTarget(1_000L, 10_000L, ring.writeCursor()))
    }
}
