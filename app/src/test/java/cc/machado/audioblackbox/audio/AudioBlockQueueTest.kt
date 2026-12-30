package cc.machado.audioblackbox.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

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

    @Test fun blockAlignedQueueMatchesFixedBufferAcrossWrapResizeAndFormatChange() {
        val voice = AudioConfig(sampleRateHz = 16_000, channelCount = 1)
        val quality = AudioConfig(sampleRateHz = 44_100, channelCount = 2)
        val fixed = RingBuffer(capacityBytes = 8, initialConfig = voice, chunkSizeBytes = 4)
        val queued = RingBuffer(capacityBytes = 8, initialConfig = voice, chunkSizeBytes = 4,
            blockQueueMode = true, queueMaximumBytes = 12)
        repeat(50) { index ->
            if (index == 20) {
                assertEquals(ResizeOutcome.Applied, fixed.resize(12))
                assertEquals(ResizeOutcome.Applied, queued.resize(12))
            }
            if (index == 25) { fixed.setFormat(quality); queued.setFormat(quality) }
            if (index == 35) {
                assertEquals(ResizeOutcome.Applied, fixed.resize(8))
                assertEquals(ResizeOutcome.Applied, queued.resize(8))
            }
            val block = ByteArray(4) { ((index * 4 + it) and 0xff).toByte() }
            fixed.write(block)
            queued.write(block)
            assertEquals(fixed.oldestCursor(), queued.oldestCursor())
            assertArrayEquals(fixed.snapshot(1_000).data, queued.snapshot(1_000).data)
            val start = fixed.oldestCursor()
            val fixedRead = fixed.readSince(start, 12) as ReadSinceResult.Data
            val queuedRead = queued.readSince(start, 12) as ReadSinceResult.Data
            assertArrayEquals(fixedRead.bytes, queuedRead.bytes)
            assertEquals(fixed.activeSegments(), queued.activeSegments())
        }
    }

    @Test fun partialWritesRetainTheExactSuffixAndReportARealSaveLapping() {
        // Oracle: a whole-block cut changes the oldest cursor, but every surviving byte still
        // matches the fixed ring and a save cursor into the dropped block reports Lapped.
        val config = AudioConfig(sampleRateHz = 16_000, channelCount = 1)
        val fixed = RingBuffer(capacityBytes = 12, initialConfig = config, chunkSizeBytes = 4)
        val queued = RingBuffer(capacityBytes = 12, initialConfig = config, chunkSizeBytes = 4,
            blockQueueMode = true)
        val parts = listOf(byteArrayOf(0, 1, 2), byteArrayOf(3, 4, 5, 6, 7),
            byteArrayOf(8, 9), byteArrayOf(10, 11, 12, 13, 14))
        for (part in parts) {
            fixed.write(part)
            queued.write(part)
            val oldest = queued.oldestCursor()
            val expected = fixed.readSince(oldest, 12) as ReadSinceResult.Data
            val actual = queued.readSince(oldest, 12) as ReadSinceResult.Data
            assertArrayEquals(expected.bytes, actual.bytes)
        }
        val droppedCursor = 3L
        assertTrue(queued.readSince(droppedCursor, 12) is ReadSinceResult.Lapped)
        assertEquals(4L, queued.oldestCursor())
        queued.advanceExportFloor(8L)
        assertArrayEquals((8..14).map(Int::toByte).toByteArray(), queued.snapshot(1_000).data)
    }

    @Test fun concurrentSaveAndReadDuringWholeBlockCutNeverReturnTornPayload() {
        val buffer = RingBuffer(capacityBytes = 8,
            initialConfig = AudioConfig(sampleRateHz = 16_000, channelCount = 1),
            chunkSizeBytes = 4, blockQueueMode = true, queueMaximumBytes = 12)
        buffer.write(byteArrayOf(0, 1, 2, 3, 4, 5, 6, 7))
        val barrier = CyclicBarrier(2)
        val snapshots = AtomicInteger(0)
        val reader = Thread {
            repeat(100) {
                barrier.await(10, TimeUnit.SECONDS)
                val saved = buffer.snapshot(1_000).data
                assertContiguous(saved)
                val cursor = buffer.oldestCursor()
                when (val result = buffer.readSince(cursor, 12)) {
                    is ReadSinceResult.Data -> assertContiguous(result.bytes)
                    is ReadSinceResult.Lapped -> assertTrue(result.lostBytes > 0)
                    is ReadSinceResult.StreamReset -> throw AssertionError("stream reset without clear")
                }
                snapshots.incrementAndGet()
                barrier.await(10, TimeUnit.SECONDS)
            }
        }
        reader.start()
        repeat(100) { index ->
            barrier.await(10, TimeUnit.SECONDS)
            if (index == 50) assertEquals(4, buffer.dropOldestBlock())
            buffer.write(ByteArray(4) { ((8 + index * 4 + it) and 0xff).toByte() })
            barrier.await(10, TimeUnit.SECONDS)
        }
        reader.join(10_000)
        assertTrue("reader did not complete", !reader.isAlive)
        assertEquals(100, snapshots.get())
    }

    private fun assertContiguous(bytes: ByteArray) {
        assertTrue("empty snapshot during active capture", bytes.isNotEmpty())
        for (i in 1 until bytes.size) {
            assertEquals((bytes[i - 1].toInt() + 1) and 0xff, bytes[i].toInt() and 0xff)
        }
    }
}
