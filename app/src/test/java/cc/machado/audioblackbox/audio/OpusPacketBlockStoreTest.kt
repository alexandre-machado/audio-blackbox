package cc.machado.audioblackbox.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class OpusPacketBlockStoreTest {
    @Test fun manualTimeWindowErasesOldUnpinnedBlocks() {
        val allocated = mutableListOf<ByteArray>()
        val store = OpusPacketBlockStore(blockSizeBytes = 8, maxBytes = 10_000,
            saveReserveBytes = 192, allocationPageBytes = 1,
            initialRetentionSamples48k = 5L * 60L * 48_000L,
            allocateBlock = { ByteArray(it).also(allocated::add) }, nanoTime = System::nanoTime)
        repeat(12) {
            assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
                store.append(byteArrayOf(1, 2, 3), 960))
            assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
                store.appendGap(60L * 48_000L, OpusPacketBlockStore.GapReason.PAUSE))
        }
        assertEquals(store.endSample48k - 5L * 60L * 48_000L,
            store.oldestAudibleSample48k)
        assertTrue(store.pinWindow()!!.use { it.window.firstSequence > 0 })
        assertTrue("evicted audio bytes must be erased", allocated.first().all { it == 0.toByte() })
    }
    private fun smallStore(
        maxBytes: Long = 960,
        reserveBytes: Long = 192,
        delay: Int = 0,
        cutPreRoll: Int = 0,
        allocate: (Int) -> ByteArray = { ByteArray(it) },
        clock: () -> Long = System::nanoTime,
        pinIdleTimeoutNanos: Long = OpusPacketBlockStore.DEFAULT_PIN_IDLE_TIMEOUT_NANOS,
    ) = OpusPacketBlockStore(blockSizeBytes = 8, maxBytes = maxBytes,
        encoderDelaySamples48k = delay, cutPreRollSamples48k = cutPreRoll,
        saveReserveBytes = reserveBytes, allocationPageBytes = 1,
        elapsedRealtimeAnchorNanos = 123_456_789, allocateBlock = allocate,
        nanoTime = clock, pinIdleTimeoutNanos = pinIdleTimeoutNanos)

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
            assertEquals(960L + reasons.size * 480L, later.startSample48k)
            assertEquals(1_920L + reasons.size * 480L, later.endSample48k)
        }
        assertTrue(store.dropOldestBlock())
        store.pinWindow()!!.use { pin ->
            assertEquals(reasons.size + 1L, pin.window.firstSequence)
            assertEquals(960L + reasons.size * 480L,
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
        val store = smallStore(maxBytes = 960, reserveBytes = 192)
        repeat(4) { assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
            store.append(ByteArray(8) { it.toByte() }, 960)) }
        assertEquals(768L, store.budgetedBytes)
        var pin = store.pinWindow()!!
        var copied = 0L
        try {
            repeat(100) { arrival ->
                assertEquals("arrival $arrival", OpusPacketBlockStore.AppendResult.ADDED,
                    store.append(ByteArray(8) { (arrival + 4).toByte() }, 960))
                val item = pin.readNext() as OpusPacketBlockStore.Item.Packet
                assertEquals(copied++, item.sequence)
                assertTrue(store.budgetedBytes <= 960L)
                if (copied == pin.window.nextSequence) {
                    pin.close()
                    pin = store.pinWindow(copied, pin.window.sessionGeneration)!!
                }
            }
        } finally { pin.close() }
    }

    @Test fun stoppedReaderGetsExactFirstRefusalTimeAndReason() {
        val store = smallStore(maxBytes = 960, reserveBytes = 192)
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
            assertEquals(960L, store.budgetedBytes)
            assertEquals(0L, (pin.readNext() as OpusPacketBlockStore.Item.Packet).sequence)
        }
    }

    @Test fun capacityRefusalWithoutPinHasItsOwnReasonAndDoesNotShiftTime() {
        val store = smallStore(maxBytes = 384, reserveBytes = 0)
        store.append(byteArrayOf(1), 960)
        listOf(OpusPacketBlockStore.GapReason.PAUSE,
            OpusPacketBlockStore.GapReason.INTERRUPTION,
            OpusPacketBlockStore.GapReason.MICROPHONE_RECREATED).forEach { reason ->
            assertEquals(OpusPacketBlockStore.AppendResult.ADDED, store.appendGap(960, reason))
        }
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
            assertEquals(2L, fresh.window.firstSequence)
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
        assertEquals(2L * 16 * 1024 + 64 + 56, store.budgetedBytes)
        assertEquals(16 * 1024 - 64, OpusPacketBlockStore.DEFAULT_BLOCK_BYTES)
    }

    @Test fun allocationFailureRecyclesOldestUnpinnedBlock() {
        var allocations = 0
        val store = smallStore(allocate = { size ->
            if (++allocations == 2) throw OutOfMemoryError("injected")
            ByteArray(size)
        })
        store.append(ByteArray(8) { 1 }, 960)
        assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
            store.append(ByteArray(8) { 2 }, 960))
        assertEquals(1_920L, store.endSample48k)
        store.pinWindow()!!.use { pin ->
            assertEquals(1L, pin.window.firstSequence)
            assertEquals(2L, pin.window.nextSequence)
            assertArrayEquals(ByteArray(8) { 2 },
                (pin.readNext() as OpusPacketBlockStore.Item.Packet).bytes)
        }
    }

    @Test fun allocationFailureWithPinnedOldestPreservesAudio() {
        var allocations = 0
        val store = smallStore(allocate = { size ->
            if (++allocations == 2) throw OutOfMemoryError("injected")
            ByteArray(size)
        })
        store.append(ByteArray(8) { 1 }, 960)
        store.pinWindow()!!.use { pin ->
            assertEquals(OpusPacketBlockStore.AppendResult.ALLOCATION_FAILED,
                store.append(ByteArray(8) { 2 }, 960))
            assertEquals(960L, store.endSample48k)
            assertArrayEquals(ByteArray(8) { 1 },
                (pin.readNext() as OpusPacketBlockStore.Item.Packet).bytes)
        }
    }

    @Test fun steadyFullStoreRecyclesReleasedBlockWithoutAllocatingAgain() {
        var allocations = 0
        val store = smallStore(maxBytes = 384, reserveBytes = 0, allocate = { size ->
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

    @Test fun consecutiveGapsMergeIntoOneAccountedEntry() {
        val store = smallStore(maxBytes = 384, reserveBytes = 0)
        store.append(byteArrayOf(1), 960)
        repeat(20) { assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
            store.appendGap(480, OpusPacketBlockStore.GapReason.PACKET_REFUSED)) }
        assertEquals(248L, store.budgetedBytes)
        store.pinWindow()!!.use { pin ->
            assertEquals(2L, pin.window.nextSequence)
            pin.readNext()
            val gap = pin.readNext() as OpusPacketBlockStore.Item.Gap
            assertEquals(960L, gap.startSample48k)
            assertEquals(10_560L, gap.endSample48k)
            assertNull(pin.readNext())
        }
    }

    @Test fun abandonedPinExpiresAndStopsBlockingCapture() {
        var now = 100L
        val store = smallStore(maxBytes = 384, reserveBytes = 0,
            clock = { now }, pinIdleTimeoutNanos = 10)
        store.append(ByteArray(8) { 1 }, 960)
        val abandoned = store.pinWindow()!!
        store.append(ByteArray(8) { 2 }, 960)
        assertEquals(OpusPacketBlockStore.AppendResult.SAVE_READER_LAG,
            store.append(ByteArray(8) { 3 }, 960))
        now += 10
        assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
            store.append(ByteArray(8) { 3 }, 960))
        try { abandoned.readNext(); fail("expired pin remained readable") }
        catch (expected: IllegalStateException) {
            assertTrue(expected.message!!.contains("reclaimed"))
        }
    }

    @Test fun pinSurvivesLongPauseWithoutPressureAndKeepAliveDefersReclaim() {
        var now = 100L
        val store = smallStore(maxBytes = 384, reserveBytes = 0,
            clock = { now }, pinIdleTimeoutNanos = 10)
        store.append(ByteArray(8) { 1 }, 960)
        val pin = store.pinWindow()!!
        now += 60
        assertEquals(0L, (pin.readNext() as OpusPacketBlockStore.Item.Packet).sequence)
        assertNull(pin.readNext()) // A fully read pin stays at EOS, even after a pause.
        pin.close()
        val waiting = store.pinWindow()!!
        store.append(ByteArray(8) { 2 }, 960)
        now += 9
        waiting.keepAlive()
        now += 9
        assertEquals(OpusPacketBlockStore.AppendResult.SAVE_READER_LAG,
            store.append(ByteArray(8) { 3 }, 960))
        now += 10
        assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
            store.append(ByteArray(8) { 3 }, 960))
        try { waiting.readNext(); fail("reclaimed reader could still read") }
        catch (expected: IllegalStateException) {
            assertTrue(expected.message!!.contains("reclaimed"))
        }
    }

    @Test fun oldCatchUpCursorAndLatePacketCannotEnterNewSession() {
        val store = smallStore()
        store.append(byteArrayOf(1), 960)
        val oldGeneration = store.pinWindow()!!.use { it.window.sessionGeneration }
        val oldCursor = store.nextPacketSequence
        store.clear(newElapsedRealtimeAnchorNanos = 456)
        assertEquals(1L, store.sessionGeneration)
        assertEquals(OpusPacketBlockStore.AppendResult.SESSION_RESET,
            store.append(byteArrayOf(9), 960, expectedGeneration = oldGeneration))
        store.append(byteArrayOf(2), 960)
        try {
            store.pinWindow(fromSequence = oldCursor, expectedGeneration = oldGeneration)
            fail("old save crossed the session boundary")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message!!.contains("session reset"))
        }
        store.pinWindow()!!.use { newPin ->
            assertEquals(1L, newPin.window.firstSequence)
            assertArrayEquals(byteArrayOf(2),
                (newPin.readNext() as OpusPacketBlockStore.Item.Packet).bytes)
        }
    }

    @Test fun eosAlignmentAfterSaveReadAppearsAtCatchUpCursor() {
        val store = smallStore()
        assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
            store.append(byteArrayOf(8), 960, captureEndSample48k = 648))
        store.pinWindow()!!.use { pin ->
            val packet = pin.readNext() as OpusPacketBlockStore.Item.Packet
            assertEquals(648L, packet.endSample48k)
            assertNull(pin.readNext())
        }
        assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
            store.alignLastPacketEnd(960, expectedGeneration = 0))
        store.pinWindow(fromSequence = 1, expectedGeneration = 0)!!.use { catchUp ->
            val tail = catchUp.readNext() as OpusPacketBlockStore.Item.Gap
            assertEquals(OpusPacketBlockStore.GapReason.ENCODER_PADDING, tail.reason)
            assertEquals(312L, tail.endSample48k - tail.startSample48k)
        }
    }

    @Test fun exposedGapCannotGrowBehindSaveReadersCursor() {
        val store = smallStore()
        store.append(byteArrayOf(1), 960)
        store.appendGap(480, OpusPacketBlockStore.GapReason.PACKET_REFUSED)
        store.pinWindow()!!.use { pin ->
            pin.readNext()
            val firstGap = pin.readNext() as OpusPacketBlockStore.Item.Gap
            assertEquals(1_440L, firstGap.endSample48k)
            assertNull(pin.readNext())
        }
        assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
            store.appendGap(480, OpusPacketBlockStore.GapReason.PACKET_REFUSED))
        store.pinWindow(fromSequence = 2, expectedGeneration = 0)!!.use { catchUp ->
            val laterGap = catchUp.readNext() as OpusPacketBlockStore.Item.Gap
            assertEquals(2L, laterGap.sequence)
            assertEquals(1_440L, laterGap.startSample48k)
            assertEquals(1_920L, laterGap.endSample48k)
            assertNull(catchUp.readNext())
        }
    }

    @Test fun clearWhileReaderSessionIsOpenInvalidatesNextReadAndRenewsAnchor() {
        val store = smallStore()
        store.append(byteArrayOf(1), 960)
        store.append(byteArrayOf(2), 960)
        val pin = store.pinWindow()!!
        val firstCopied = CountDownLatch(1)
        val resume = CountDownLatch(1)
        var nextReadFailure: Throwable? = null
        val reader = Thread {
            assertArrayEquals(byteArrayOf(1), (pin.readNext() as OpusPacketBlockStore.Item.Packet).bytes)
            firstCopied.countDown()
            check(resume.await(5, TimeUnit.SECONDS))
            nextReadFailure = runCatching { pin.readNext() }.exceptionOrNull()
        }
        reader.start()
        assertTrue(firstCopied.await(5, TimeUnit.SECONDS))
        store.clear(newElapsedRealtimeAnchorNanos = 987_654_321)
        resume.countDown()
        reader.join(5_000)
        assertFalse(reader.isAlive)
        assertTrue(nextReadFailure is IllegalStateException)
        store.append(byteArrayOf(3), 960)
        store.pinWindow()!!.use { fresh ->
            assertEquals(987_654_321L, fresh.window.elapsedRealtimeAnchorNanos)
            assertEquals(2L, fresh.window.firstSequence)
        }
    }

    @Test fun pressureCeilingCutReportsFreedBytesAndLostTimeWithoutImmediateRegrowth() {
        var now = 100L
        val store = smallStore(clock = { now })
        repeat(4) { store.append(ByteArray(8) { it.toByte() }, 960) }
        assertEquals(768L, store.budgetedBytes)

        val pressure = store.adjustCeiling(576, underPressure = true)
        val cut = pressure.cut!!
        assertEquals(576L, pressure.effectiveBytes)
        assertEquals(OpusPacketBlockStore.CutReason.MEMORY_PRESSURE, cut.reason)
        assertEquals(384L, cut.bytesFreed)
        assertEquals(1_920L, cut.durationLostSamples48k)
        assertEquals(2, cut.blocksRemoved)
        assertEquals(384L, store.budgetedBytes)
        assertEquals(1_920L, store.oldestAudibleSample48k)
        assertEquals(576L, store.ceilingBytes)
        assertTrue(store.adjustCeiling(960).growthDeferred)
        assertEquals(576L, store.ceilingBytes)

        now += OpusPacketBlockStore.PRESSURE_HOLD_NANOS
        assertFalse(store.adjustCeiling(960).growthDeferred)
        assertEquals(960L, store.ceilingBytes)
    }

    @Test fun pressureCutNeverDeletesUnreadPinnedPacket() {
        val store = smallStore()
        repeat(4) { store.append(ByteArray(8) { it.toByte() }, 960) }
        val reader = store.pinWindow()!!
        val blocked = store.adjustCeiling(576, underPressure = true)
        assertTrue(blocked.blockedByReader)
        assertNull(blocked.cut)
        assertEquals(768L, store.budgetedBytes)
        repeat(4) { index ->
            assertEquals(index.toLong(),
                (reader.readNext() as OpusPacketBlockStore.Item.Packet).sequence)
        }
        assertNull(reader.readNext())
        val retried = store.adjustCeiling(576)
        assertFalse(retried.blockedByReader)
        assertEquals(384L, retried.cut!!.bytesFreed)
        assertEquals(OpusPacketBlockStore.CutReason.MEMORY_PRESSURE, retried.cut!!.reason)
        assertEquals(1_920L, store.totalCutDurationSamples48k)
        assertEquals(384L, store.totalCutBytesFreed)
        assertEquals(2L, store.pinWindow()!!.use { it.window.firstSequence })
    }

    @Test fun automaticCapacityCutReportsLostTimeEvenWhenBlockIsRecycled() {
        val store = smallStore(maxBytes = 384, reserveBytes = 0)
        store.append(ByteArray(8) { 1 }, 960)
        store.append(ByteArray(8) { 2 }, 960)
        assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
            store.append(ByteArray(8) { 3 }, 960))
        val cut = store.lastCut!!
        assertEquals(OpusPacketBlockStore.CutReason.CAPACITY, cut.reason)
        assertEquals(960L, cut.durationLostSamples48k)
        assertEquals(0L, cut.bytesFreed) // recycled backing block still occupies memory
        assertEquals(1, cut.blocksRemoved)
    }

    @Test fun catchUpWaitWakesOnPacketAndRejectsResetSession() {
        val store = smallStore()
        store.append(byteArrayOf(1), 960)
        val generation = store.sessionGeneration
        assertFalse(store.awaitSequence(generation, 1, 0))
        val entered = CountDownLatch(1)
        var arrived = false
        val reader = Thread {
            entered.countDown()
            arrived = store.awaitSequence(generation, 1, 5_000)
        }
        reader.start()
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        store.append(byteArrayOf(2), 960)
        reader.join(5_000)
        assertFalse(reader.isAlive)
        assertTrue(arrived)

        store.clear()
        try {
            store.awaitSequence(generation, 2, 0)
            fail("old catch-up cursor crossed a cleared session")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message!!.contains("session reset"))
        }
    }

    /** Oracle: EOS wakes a waiting saver immediately even when no new packet is appended. */
    @Test fun terminalWakeDoesNotWaitForSequenceTimeout() {
        val store = smallStore()
        store.append(byteArrayOf(1), 960)
        val generation = store.sessionGeneration
        val waiting = CountDownLatch(1)
        var arrived = true
        val reader = Thread {
            waiting.countDown()
            arrived = store.awaitSequence(generation, 1, 5_000)
        }
        reader.start()
        assertTrue(waiting.await(5, TimeUnit.SECONDS))
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (reader.state != Thread.State.TIMED_WAITING && reader.isAlive) {
            if (System.nanoTime() >= deadline) fail("reader did not begin its wait")
            Thread.yield()
        }
        store.wakeReaders()
        reader.join(1_000)
        assertFalse("EOS wake waited for the full sequence timeout", reader.isAlive)
        assertFalse(arrived)
    }
}
