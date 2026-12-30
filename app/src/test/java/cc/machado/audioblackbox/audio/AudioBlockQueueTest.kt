package cc.machado.audioblackbox.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioBlockQueueTest {
    @Test fun wrapAndWholeBlockDropPreserveTheRemainingPayload() {
        val queue = AudioBlockQueue(blockSize = 4, maxBlocks = 3, initialBlocks = 2)
        queue.append(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), 0, 8)
        assertEquals(8L, queue.writeCursor)
        assertEquals(0L, queue.oldestCursor)
        assertEquals(4, queue.dropOldestBlock())
        assertEquals(4L, queue.oldestCursor)
        val remaining = ByteArray(4)
        queue.read(4, remaining, 0, 4)
        assertArrayEquals(byteArrayOf(5, 6, 7, 8), remaining)

        assertTrue(queue.reserveBlock())
        assertTrue(queue.reserveBlock())
        assertFalse(queue.reserveBlock())
        queue.append(byteArrayOf(9, 10, 11, 12, 13), 0, 5)
        val after = ByteArray(9)
        queue.read(4, after, 0, 9)
        assertArrayEquals(byteArrayOf(5, 6, 7, 8, 9, 10, 11, 12, 13), after)
    }

    @Test fun recycleOldestWhenFullKeepsMonotonicCursors() {
        val queue = AudioBlockQueue(blockSize = 4, maxBlocks = 2, initialBlocks = 2)
        queue.append(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), 0, 8)
        queue.append(byteArrayOf(9, 10, 11, 12), 0, 4)
        assertEquals(4L, queue.oldestCursor)
        assertEquals(12L, queue.writeCursor)
        val result = ByteArray(8)
        queue.read(4, result, 0, 8)
        assertArrayEquals(byteArrayOf(5, 6, 7, 8, 9, 10, 11, 12), result)
    }

    @Test fun ringBufferQueueModePreservesPayloadAcrossGrowthAndWholeBlockTrim() {
        val config = AudioConfig(sampleRateHz = 16_000, channelCount = 1)
        val buffer = RingBuffer(
            capacityBytes = 8, initialConfig = config, chunkSizeBytes = 4,
            blockQueueMode = true, queueMaximumBytes = 12,
        )
        buffer.write(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
        assertEquals(ResizeOutcome.Applied, buffer.resize(12))
        buffer.write(byteArrayOf(9, 10, 11, 12))
        assertArrayEquals((1..12).map(Int::toByte).toByteArray(), buffer.snapshot(1_000).data)
        assertEquals(ResizeOutcome.Applied, buffer.resize(8))
        assertEquals(4L, buffer.oldestCursor())
        assertArrayEquals((5..12).map(Int::toByte).toByteArray(), buffer.snapshot(1_000).data)
        val drained = buffer.readSince(4, 8) as ReadSinceResult.Data
        assertArrayEquals((5..12).map(Int::toByte).toByteArray(), drained.bytes)
        buffer.clear()
        assertEquals(0L, buffer.writeCursor())
        assertTrue(buffer.snapshot(1_000).data.isEmpty())
    }
}
