package cc.machado.audioblackbox.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OpusPacketBlockStoreTest {
    private fun smallStore(
        maxBytes: Long = 900,
        reserveBytes: Long = 184,
        delay: Int = 0,
        cutPreRoll: Int = 0,
        allocate: (Int) -> ByteArray = { ByteArray(it) },
    ) = OpusPacketBlockStore(blockSizeBytes = 8, maxBytes = maxBytes,
        encoderDelaySamples48k = delay, cutPreRollSamples48k = cutPreRoll,
        saveReserveBytes = reserveBytes, allocationPageBytes = 1,
        elapsedRealtimeAnchorNanos = 123_456_789, allocateBlock = allocate)

    @Test fun variablePacketsKeepExactBytesAndTimelineWithoutLoggingPayload() {
        val store = smallStore()
        val input = byteArrayOf(77, 78, 79)
        assertEquals(OpusPacketBlockStore.AppendResult.ADDED, store.append(input, 480))
        input[0] = 0
        store.append(byteArrayOf(4, 5, 6, 7), 960)
        store.append(byteArrayOf(8, 9, 10, 11, 12), 480)
        store.pinWindow()!!.use { pin ->
            assertEquals(0L, pin.window.firstSequence)
            assertEquals(3L, pin.window.nextSequence)
            assertEquals(1_920L, pin.window.endSample48k)
            assertEquals(123_456_789L, pin.window.elapsedRealtimeAnchorNanos)
            val first = pin.readNext() as OpusPacketBlockStore.Item.Packet
            assertArrayEquals(byteArrayOf(77, 78, 79), first.bytes)
            assertEquals(0L, first.startSample48k)
            assertEquals(480L, first.endSample48k)
            assertFalse(first.toString().contains("[B@"))
            assertFalse(first.toString().contains("bytes="))
            val second = pin.readNext() as OpusPacketBlockStore.Item.Packet
            assertEquals(480L, second.startSample48k)
            assertEquals(1_440L, second.endSample48k)
            assertArrayEquals(byteArrayOf(8, 9, 10, 11, 12),
                (pin.readNext() as OpusPacketBlockStore.Item.Packet).bytes)
            assertNull(pin.readNext())
        }
    }

    @Test fun gapsKeepLaterPacketTimeAndLeaveWithTheirBlock() {
        val store = smallStore()
        store.append(ByteArray(8) { 1 }, 960)
        val reasons = OpusPacketBlockStore.GapReason.entries
        reasons.forEach { reason ->
            assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
                store.appendGap(480, reason))
        }
        store.append(ByteArray(8) { 2 }, 960)
        store.pinWindow()!!.use { pin ->
            val first = pin.readNext() as OpusPacketBlockStore.Item.Packet
            val gaps = reasons.map { pin.readNext() as OpusPacketBlockStore.Item.Gap }
            val later = pin.readNext() as OpusPacketBlockStore.Item.Packet
            assertEquals(960L, first.endSample48k)
            gaps.forEachIndexed { index, gap ->
                assertEquals(reasons[index], gap.reason)
                assertEquals(960L + index * 480L, gap.startSample48k)
                assertEquals(1_440L + index * 480L, gap.endSample48k)
            }
            assertEquals(2_880L, later.startSample48k)
            assertEquals(3_840L, later.endSample48k)
        }
        assertTrue(store.dropOldestBlock())
        store.pinWindow()!!.use { pin ->
            assertEquals(5L, pin.window.firstSequence)
            assertEquals(2_880L,
                (pin.readNext() as OpusPacketBlockStore.Item.Packet).startSample48k)
            assertNull(pin.readNext())
        }
    }

    @Test fun encoderDelayAtStartAndLongerCutPreRollNeverYieldNegativeDuration() {
        val store = smallStore(delay = 312, cutPreRoll = 3_840)
        store.append(ByteArray(8) { 1 }, 960)
        store.pinWindow()!!.use { pin ->
            assertEquals(312L, pin.window.audibleStartSample48k)
            assertEquals(648L, pin.window.audibleDurationSamples48k)
        }
        store.append(ByteArray(8) { 2 }, 960)
        assertTrue(store.dropOldestBlock())
        store.pinWindow()!!.use { pin ->
            assertEquals(960L, pin.window.decodeStartSample48k)
            assertEquals(4_800L, pin.window.audibleStartSample48k)
            assertEquals(0L, pin.window.audibleDurationSamples48k)
        }
    }

    @Test fun fullStoreSlowSequentialSaveAndRealtimeArrivalNeverRefuse() {
        // Four 20 ms packets fill the retention allowance. A fifth uses the counted reserve.
        // Copying one packet per newly arriving packet releases each old block in time.
        val store = smallStore(maxBytes = 920, reserveBytes = 184)
        repeat(4) { assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
            store.append(ByteArray(8) { it.toByte() }, 960)) }
        assertEquals(736L, store.budgetedBytes)
        var pin = store.pinWindow()!!
        var copied = 0L
        try {
            repeat(100) { arrival ->
                assertEquals("arrival $arrival", OpusPacketBlockStore.AppendResult.ADDED,
                    store.append(ByteArray(8) { (arrival + 4).toByte() }, 960))
                val item = pin.readNext() as OpusPacketBlockStore.Item.Packet
                assertEquals(copied++, item.sequence)
                assertTrue(store.budgetedBytes <= 920L)
                if (copied == pin.window.nextSequence) {
                    pin.close()
                    pin = store.pinWindow(copied)!!
                }
            }
        } finally { pin.close() }
    }

    @Test fun stoppedReaderGetsExactFirstRefusalTimeAndReason() {
        val store = smallStore(maxBytes = 920, reserveBytes = 184)
        repeat(4) { store.append(ByteArray(8) { it.toByte() }, 960) }
        store.pinWindow()!!.use { pin ->
            var arrivals = 0L
            var result: OpusPacketBlockStore.AppendResult
            do {
                arrivals++
                result = store.append(ByteArray(8) { (arrivals + 3).toByte() }, 960)
            } while (result == OpusPacketBlockStore.AppendResult.ADDED && arrivals < 10)
            assertEquals(OpusPacketBlockStore.AppendResult.SAVE_READER_LAG, result)
            assertEquals(40L, arrivals * 960L / 48L) // 48 samples per ms.
            assertEquals(4_800L, store.endSample48k) // Refusal did not move the timeline.
            assertEquals(920L, store.budgetedBytes)
            assertEquals(0L, (pin.readNext() as OpusPacketBlockStore.Item.Packet).sequence)
        }
    }

    @Test fun capacityRefusalWithoutPinHasItsOwnReasonAndDoesNotShiftTime() {
        val store = smallStore(maxBytes = 368, reserveBytes = 0)
        store.append(byteArrayOf(1), 960)
        repeat(3) { assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
            store.appendGap(960, OpusPacketBlockStore.GapReason.PAUSE)) }
        assertEquals(OpusPacketBlockStore.AppendResult.CAPACITY_EXHAUSTED,
            store.appendGap(960, OpusPacketBlockStore.GapReason.PACKET_REFUSED))
        assertEquals(3_840L, store.endSample48k)
        assertEquals(OpusPacketBlockStore.AppendResult.PACKET_TOO_LARGE,
            store.append(ByteArray(9), 960))
        assertEquals(3_840L, store.endSample48k)
    }

    @Test fun discardedAndClearedBlocksAreZeroedAndPinsAreInvalidated() {
        val arrays = ArrayList<ByteArray>()
        val store = smallStore(allocate = { size -> ByteArray(size).also(arrays::add) })
        store.append(ByteArray(8) { 7 }, 960)
        store.append(ByteArray(8) { 9 }, 960)
        assertTrue(store.dropOldestBlock())
        assertTrue(arrays[0].all { it == 0.toByte() })
        val pin = store.pinWindow()!!
        store.clear()
        assertTrue(arrays[1].all { it == 0.toByte() })
        assertEquals(0L, store.budgetedBytes)
        try {
            pin.readNext()
            fail("a cleared pin read zeroed audio")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message!!.contains("invalidated by clear"))
        }
        pin.close()
        store.append(byteArrayOf(3), 960)
        store.pinWindow()!!.use { fresh ->
            assertEquals(0L, fresh.window.firstSequence)
            assertArrayEquals(byteArrayOf(3),
                (fresh.readNext() as OpusPacketBlockStore.Item.Packet).bytes)
        }
    }

    @Test fun closedPinDropsItsStoreReferenceAndCannotRead() {
        val store = smallStore()
        store.append(byteArrayOf(1), 960)
        val pin = store.pinWindow()!!
        pin.close()
        val owner = pin.javaClass.getDeclaredField("owner").apply { isAccessible = true }
        assertNull("closed pin still retains the whole audio store", owner.get(pin))
        try {
            pin.readNext()
            fail("closed pin was readable")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message!!.contains("closed"))
        }
    }

    @Test fun pageRoundedArrayAndMetadataStayInsideLongBudget() {
        val store = OpusPacketBlockStore(blockSizeBytes = 16 * 1024,
            maxBytes = Int.MAX_VALUE.toLong() + 1_000,
            saveReserveBytes = 0, allocationPageBytes = 16 * 1024)
        assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
            store.append(byteArrayOf(1), 960))
        // A 16 KiB payload plus array header needs two 16 KiB pages.
        assertEquals(2L * 16 * 1024 + 64 + 48, store.budgetedBytes)
        assertEquals(16 * 1024 - 64, OpusPacketBlockStore.DEFAULT_BLOCK_BYTES)
    }

    @Test fun allocationFailureDoesNotDropAudioOrMoveTheClock() {
        var allocations = 0
        val store = smallStore(allocate = { size ->
            if (++allocations == 2) throw OutOfMemoryError("injected")
            ByteArray(size)
        })
        store.append(ByteArray(8) { 1 }, 960)
        assertEquals(OpusPacketBlockStore.AppendResult.ALLOCATION_FAILED,
            store.append(ByteArray(8) { 2 }, 960))
        assertEquals(960L, store.endSample48k)
        store.pinWindow()!!.use { pin ->
            assertEquals(1L, pin.window.nextSequence)
            assertArrayEquals(ByteArray(8) { 1 },
                (pin.readNext() as OpusPacketBlockStore.Item.Packet).bytes)
        }
    }

    @Test fun steadyFullStoreRecyclesReleasedBlockWithoutAllocatingAgain() {
        var allocations = 0
        val store = smallStore(maxBytes = 368, reserveBytes = 0, allocate = { size ->
            if (++allocations > 2) throw OutOfMemoryError("no room for third block")
            ByteArray(size)
        })
        store.append(ByteArray(8) { 1 }, 960)
        store.append(ByteArray(8) { 2 }, 960)
        assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
            store.append(ByteArray(8) { 3 }, 960))
        assertEquals(2, allocations)
        store.pinWindow()!!.use { pin ->
            assertEquals(1L, pin.window.firstSequence)
            assertArrayEquals(ByteArray(8) { 2 },
                (pin.readNext() as OpusPacketBlockStore.Item.Packet).bytes)
            assertArrayEquals(ByteArray(8) { 3 },
                (pin.readNext() as OpusPacketBlockStore.Item.Packet).bytes)
        }
    }
}
