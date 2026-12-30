package cc.machado.audioblackbox.audio

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpusPacketBlockStoreTest {
    @Test fun variablePacketsKeepExactBytesAnd48kTimelineAcrossBlocks() {
        val store = OpusPacketBlockStore(blockSizeBytes = 8, maxBytes = 400,
            preRollSamples48k = 2)
        val first = byteArrayOf(1, 2, 3)
        assertEquals(OpusPacketBlockStore.AppendResult.ADDED, store.append(first, 4))
        first[0] = 99 // The store must own its bytes, not the codec's reused output buffer.
        assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
            store.append(byteArrayOf(4, 5, 6, 7), 6))
        assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
            store.append(byteArrayOf(8, 9, 10, 11, 12), 4))
        assertEquals(2, store.blockCount)
        store.pinWindow()!!.use { pin ->
            assertEquals(OpusPacketBlockStore.Window(0, 3, 0, 2, 14), pin.window)
            assertEquals(0L, pin.packet(0).startSample48k)
            assertEquals(4L, pin.packet(0).endSample48k)
            assertArrayEquals(byteArrayOf(1, 2, 3), pin.packet(0).bytes)
            assertEquals(4L, pin.packet(1).startSample48k)
            assertEquals(10L, pin.packet(1).endSample48k)
            assertArrayEquals(byteArrayOf(8, 9, 10, 11, 12), pin.packet(2).bytes)
        }
    }

    @Test fun wholeBlockCutKeepsPreRollAndSurvivingPacketWithoutReencoding() {
        val store = OpusPacketBlockStore(blockSizeBytes = 8, maxBytes = 400,
            preRollSamples48k = 2)
        store.append(byteArrayOf(1, 2, 3), 4)
        store.append(byteArrayOf(4, 5, 6, 7), 6)
        store.append(byteArrayOf(8, 9, 10, 11, 12), 4)
        assertTrue(store.dropOldestBlock())
        assertEquals(12L, store.oldestAudibleSample48k)
        assertFalse(store.dropOldestBlock()) // Keep the sole active writer block.
        store.pinWindow()!!.use { pin ->
            assertEquals(OpusPacketBlockStore.Window(2, 3, 10, 12, 14), pin.window)
            assertArrayEquals(byteArrayOf(8, 9, 10, 11, 12), pin.packet(2).bytes)
        }
    }

    @Test fun pinRefusesRolloverAtomicallyUntilReaderCloses() {
        // Two blocks and their three descriptors fit; a third block does not. Appending while
        // the oldest is pinned must fail without dropping audio or advancing sample/packet time.
        val store = OpusPacketBlockStore(blockSizeBytes = 8, maxBytes = 290,
            preRollSamples48k = 2)
        store.append(byteArrayOf(1, 2, 3), 4)
        store.append(byteArrayOf(4, 5, 6, 7), 6)
        store.append(byteArrayOf(8, 9, 10, 11, 12), 4)
        val pin = store.pinWindow()!!
        val beforeBudget = store.budgetedBytes
        try {
            assertFalse(store.dropOldestBlock())
            assertEquals(OpusPacketBlockStore.AppendResult.PINNED_CAPACITY,
                store.append(byteArrayOf(13, 14, 15, 16, 17), 6))
            assertEquals(beforeBudget, store.budgetedBytes)
            assertEquals(14L, store.endSample48k)
            assertArrayEquals(byteArrayOf(1, 2, 3), pin.packet(0).bytes)
        } finally { pin.close() }
        assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
            store.append(byteArrayOf(13, 14, 15, 16, 17), 6))
        store.pinWindow()!!.use { current ->
            assertEquals(2L, current.window.firstSequence)
            assertEquals(12L, current.window.audibleStartSample48k)
            assertEquals(20L, current.window.endSample48k)
            assertArrayEquals(byteArrayOf(13, 14, 15, 16, 17), current.packet(3).bytes)
        }
    }

    @Test fun oversizedPacketIsRefusedWithoutCuttingExistingAudio() {
        val store = OpusPacketBlockStore(blockSizeBytes = 8, maxBytes = 300,
            preRollSamples48k = 0)
        store.append(byteArrayOf(1, 2), 4)
        assertEquals(OpusPacketBlockStore.AppendResult.PACKET_TOO_LARGE,
            store.append(ByteArray(9), 6))
        store.pinWindow()!!.use { pin ->
            assertEquals(OpusPacketBlockStore.Window(0, 1, 0, 0, 4), pin.window)
            assertArrayEquals(byteArrayOf(1, 2), pin.packet(0).bytes)
        }
    }

    @Test fun pinnedReaderSeesCompletePacketsWhileWriterHitsBound() {
        val store = OpusPacketBlockStore(blockSizeBytes = 8, maxBytes = 290,
            preRollSamples48k = 2)
        store.append(byteArrayOf(1, 2, 3), 4)
        store.append(byteArrayOf(4, 5, 6, 7), 6)
        store.append(byteArrayOf(8, 9, 10, 11, 12), 4)
        val pin = store.pinWindow()!!
        val start = CountDownLatch(1)
        val done = CountDownLatch(1)
        val result = AtomicReference<OpusPacketBlockStore.AppendResult>()
        val writer = Thread {
            check(start.await(5, TimeUnit.SECONDS))
            result.set(store.append(byteArrayOf(13, 14, 15, 16, 17), 6))
            done.countDown()
        }
        try {
            writer.start()
            start.countDown()
            assertTrue("writer did not reach the capacity decision", done.await(5, TimeUnit.SECONDS))
            assertEquals(OpusPacketBlockStore.AppendResult.PINNED_CAPACITY, result.get())
            assertArrayEquals(byteArrayOf(1, 2, 3), pin.packet(0).bytes)
            assertArrayEquals(byteArrayOf(8, 9, 10, 11, 12), pin.packet(2).bytes)
        } finally {
            pin.close()
            start.countDown()
            writer.join(5_000)
        }
    }
}
