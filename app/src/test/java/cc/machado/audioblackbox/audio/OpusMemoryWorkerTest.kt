package cc.machado.audioblackbox.audio

import cc.machado.audioblackbox.export.OpusUnavailableException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class OpusMemoryWorkerTest {
    private val config = AudioConfig(sampleRateHz = 16_000, channelCount = 1)
    private fun store() = OpusPacketBlockStore(blockSizeBytes = 8, maxBytes = 2048,
        saveReserveBytes = 0, allocationPageBytes = 1, nanoTime = System::nanoTime)
    private fun queue() = OpusPcmQueue(config, slotBytes = 640, capacityBytes = 1280)
    private fun pcm(value: Byte = 1) = ByteArray(640) { value }
    private fun awaitState(message: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            if (System.nanoTime() >= deadline) fail(message)
            Thread.yield()
        }
    }
    private class FakeCodec(
        private val failAtFeed: Int = Int.MAX_VALUE,
        private val emitDuringFeed: Boolean = true,
        private val onFeed: (() -> Unit)? = null,
        override val preSkipSamples48k: Int = 0,
    ) : OpusCodecSession {
        override val outputChannels = 1
        private var feeds = 0
        private var heldPackets = 0
        var closed = false
        override fun feed(pcm: ByteArray, offset: Int, length: Int, packet: (ByteArray) -> Unit) {
            onFeed?.invoke()
            feeds++
            if (feeds == failAtFeed) error("injected codec failure")
            if (emitDuringFeed) packet(byteArrayOf(8, feeds.toByte())) else heldPackets++
        }
        override fun poll(packet: (ByteArray) -> Unit) = Unit
        override fun finish(packet: (ByteArray) -> Unit) {
            repeat(heldPackets) { packet(byteArrayOf(8, it.toByte())) }
            heldPackets = 0
        }
        override fun close() { closed = true }
    }

    @Test fun missingOrUncreatableCodecKeepsAllPcmPending() {
        for ((factory, expected) in listOf(
            ({ _: AudioConfig -> throw OpusUnavailableException() }) to
                OpusMemoryWorker.Failure.CODEC_UNAVAILABLE,
            ({ _: AudioConfig -> throw IllegalStateException("create") }) to
                OpusMemoryWorker.Failure.CODEC_CREATE_FAILED,
        )) {
            val queue = queue()
            val worker = OpusMemoryWorker(config, store(), queue, factory, System::nanoTime)
            assertEquals(OpusPcmQueue.OfferResult.ADDED, worker.offerPcm(pcm(), 0, 640, 100))
            worker.pumpOnce()
            assertEquals(expected, worker.status.failure)
            assertEquals(640, worker.status.pendingPcmBytes)
            assertEquals(0L, worker.store.endSample48k)
        }
    }

    @Test fun codecFailureKeepsReadyPacketsAndUnacknowledgedPcm() {
        val queue = queue()
        val worker = OpusMemoryWorker(config, store(), queue, { FakeCodec(failAtFeed = 2) }, System::nanoTime)
        assertEquals(OpusPcmQueue.OfferResult.ADDED, worker.offerPcm(pcm(1), 0, 640, 100))
        assertEquals(OpusPcmQueue.OfferResult.ADDED, worker.offerPcm(pcm(2), 0, 640, 200))
        worker.pumpOnce()
        assertEquals(640, worker.status.pendingPcmBytes)
        worker.pumpOnce()
        assertEquals(OpusMemoryWorker.Failure.CODEC_FAILED, worker.status.failure)
        assertEquals(640, worker.status.pendingPcmBytes)
        assertArrayEquals(pcm(2), worker.snapshotPendingPcm().single().bytes)
        worker.store.pinWindow()!!.use { pin ->
            assertArrayEquals(byteArrayOf(8, 1),
                (pin.readNext() as OpusPacketBlockStore.Item.Packet).bytes)
            assertNull(pin.readNext())
        }
    }

    @Test fun queueFullIsVisibleAndBecomesExplicitGapBeforeNextSegment() {
        val queue = queue()
        val worker = OpusMemoryWorker(config, store(), queue, { FakeCodec() }, System::nanoTime)
        assertEquals(OpusPcmQueue.OfferResult.ADDED, worker.offerPcm(pcm(1), 0, 640, 100))
        assertEquals(OpusPcmQueue.OfferResult.ADDED, worker.offerPcm(pcm(2), 0, 640, 200))
        assertEquals(OpusPcmQueue.OfferResult.FULL, worker.offerPcm(pcm(3), 0, 640, 300))
        assertEquals(OpusMemoryWorker.Failure.QUEUE_FULL, worker.status.failure)
        worker.pumpOnce()
        worker.pumpOnce()
        assertEquals(0, worker.status.pendingPcmBytes)
        assertEquals(OpusPcmQueue.OfferResult.ADDED, worker.offerPcm(pcm(4), 0, 640, 400))
        worker.pumpOnce()
        worker.requestFinish()
        worker.pumpOnce()
        assertTrue(worker.status.finished)
        worker.store.pinWindow()!!.use { pin ->
            val first = pin.readNext() as OpusPacketBlockStore.Item.Packet
            val second = pin.readNext() as OpusPacketBlockStore.Item.Packet
            val gap = pin.readNext() as OpusPacketBlockStore.Item.Gap
            val resumed = pin.readNext() as OpusPacketBlockStore.Item.Packet
            assertEquals(1L, first.segmentId)
            assertEquals(1L, second.segmentId)
            assertEquals(960L, gap.endSample48k - gap.startSample48k)
            assertEquals(OpusPacketBlockStore.GapReason.PACKET_REFUSED, gap.reason)
            assertEquals(2L, resumed.segmentId)
            assertNull(pin.readNext())
        }
        assertEquals(2, worker.segments.size)
        assertEquals(0, worker.status.pendingPcmBytes)
    }

    @Test fun microphoneRecreationKeepsItsOwnGapReasonInPacketStore() {
        val worker = OpusMemoryWorker(config, store(), queue(), { FakeCodec() }, System::nanoTime)
        worker.offerPcm(pcm(), 0, 640, 100)
        worker.pumpOnce()
        assertTrue(worker.offerGap(3_840, OpusPacketBlockStore.GapReason.MICROPHONE_RECREATED))
        worker.offerPcm(pcm(), 0, 640, 200)
        worker.pumpOnce()
        worker.requestFinish()
        worker.pumpOnce()
        worker.store.pinWindow()!!.use { pin ->
            assertTrue(pin.readNext() is OpusPacketBlockStore.Item.Packet)
            val gap = pin.readNext() as OpusPacketBlockStore.Item.Gap
            assertEquals(3_840L, gap.endSample48k - gap.startSample48k)
            assertEquals(OpusPacketBlockStore.GapReason.MICROPHONE_RECREATED, gap.reason)
            assertTrue(pin.readNext() is OpusPacketBlockStore.Item.Packet)
        }
    }

    @Test fun eosDrainsLastPacketAndReportsCaptureToPacketDelay() {
        var now = 50_000_000L
        val queue = queue()
        val worker = OpusMemoryWorker(config, store(), queue,
            { FakeCodec(emitDuringFeed = false) }, { now })
        worker.offerPcm(pcm(), 0, 640, 1_000_000)
        worker.offerPcm(pcm(), 0, 640, 2_000_000)
        worker.pumpOnce()
        worker.pumpOnce()
        assertEquals(1280, worker.status.pendingPcmBytes)
        now = 60_000_000L
        worker.requestFinish()
        worker.pumpOnce()
        assertTrue(worker.status.finished)
        assertEquals(0, worker.status.pendingPcmBytes)
        assertEquals(1920L, worker.store.endSample48k)
        assertTrue(worker.status.maximumCaptureToPacketNanos!! >= 58_000_000L)
    }

    @Test fun rejectedTailDrainsLookaheadWithoutWaitingForAnotherAcceptedSlot() {
        val queue = OpusPcmQueue(config, slotBytes = 640, capacityBytes = 640)
        val worker = OpusMemoryWorker(config, store(), queue,
            { FakeCodec(emitDuringFeed = false) }, System::nanoTime)
        assertEquals(OpusPcmQueue.OfferResult.ADDED, worker.offerPcm(pcm(1), 0, 640, 1))
        assertEquals(OpusPcmQueue.OfferResult.FULL, worker.offerPcm(pcm(2), 0, 640, 2))
        worker.pumpOnce() // The codec still owns the only PCM slot.
        assertEquals(640, worker.status.pendingPcmBytes)
        worker.pumpOnce() // Drain EOS and make the rejected duration explicit.
        assertEquals(0, worker.status.pendingPcmBytes)
        assertEquals(OpusPcmQueue.OfferResult.ADDED, worker.offerPcm(pcm(3), 0, 640, 3))
        worker.pumpOnce()
        worker.requestFinish()
        worker.pumpOnce()
        worker.store.pinWindow()!!.use { pin ->
            assertTrue(pin.readNext() is OpusPacketBlockStore.Item.Packet)
            val gap = pin.readNext() as OpusPacketBlockStore.Item.Gap
            assertEquals(960L, gap.endSample48k - gap.startSample48k)
            val resumed = pin.readNext() as OpusPacketBlockStore.Item.Packet
            assertEquals(2L, resumed.segmentId)
        }
    }

    @Test fun silentCodecTimesOutOnlyWhileNewInputKeepsArriving() {
        var now = 0L
        val worker = OpusMemoryWorker(config, store(), OpusPcmQueue(config, 640, 6400),
            { FakeCodec(emitDuringFeed = false) }, { now }, codecIdleLimitNanos = 5)
        worker.offerPcm(pcm(), 0, 640, 0)
        worker.pumpOnce()
        now = 60_000_000_000L
        worker.pumpOnce()
        assertNull("a pause without input is healthy", worker.status.failure)
        worker.offerPcm(pcm(), 0, 640, now)
        worker.pumpOnce()
        assertNull("new input restarts the progress deadline", worker.status.failure)
        now += 4
        worker.offerPcm(pcm(), 0, 640, now)
        worker.pumpOnce()
        assertNull(worker.status.failure)
        now += 4
        worker.offerPcm(pcm(), 0, 640, now)
        worker.pumpOnce()
        assertEquals(OpusMemoryWorker.Failure.CODEC_TIMEOUT, worker.status.failure)
        assertEquals(2560, worker.status.pendingPcmBytes)
    }

    @Test fun eosWithoutExtraDelayPacketsSucceedsAtGapAndFinalEnd() {
        val queue = OpusPcmQueue(config, 640, 640)
        val worker = OpusMemoryWorker(config, store(), queue,
            { FakeCodec(preSkipSamples48k = 312) }, System::nanoTime)
        assertEquals(OpusPcmQueue.OfferResult.ADDED, worker.offerPcm(pcm(), 0, 640, 1))
        assertEquals(OpusPcmQueue.OfferResult.FULL, worker.offerPcm(pcm(), 0, 640, 2))
        worker.pumpOnce()
        worker.pumpOnce() // EOS supplied no extra packet for the encoder delay.
        assertEquals(OpusMemoryWorker.Failure.QUEUE_FULL, worker.status.failure)
        assertEquals(1920L, worker.store.endSample48k)
        assertEquals(OpusPcmQueue.OfferResult.ADDED, worker.offerPcm(pcm(), 0, 640, 3))
        worker.pumpOnce()
        worker.requestFinish()
        worker.pumpOnce()
        assertTrue(worker.status.finished)
        assertEquals(OpusMemoryWorker.Failure.QUEUE_FULL, worker.status.failure)
        assertEquals(2880L, worker.store.endSample48k)
    }

    @Test fun temporarySaveLagRetriesPacketAndContinuesAfterPinRelease() {
        val constrained = OpusPacketBlockStore(blockSizeBytes = 2, maxBytes = 372,
            saveReserveBytes = 0, allocationPageBytes = 1, nanoTime = System::nanoTime)
        val worker = OpusMemoryWorker(config, constrained,
            OpusPcmQueue(config, 640, 2560), { FakeCodec() }, System::nanoTime)
        worker.offerPcm(pcm(1), 0, 640, 1)
        worker.pumpOnce()
        val pin = constrained.pinWindow()!!
        worker.offerPcm(pcm(2), 0, 640, 2)
        worker.offerPcm(pcm(3), 0, 640, 3)
        worker.start()
        try {
            awaitState("worker never waited for the pinned reader") { worker.status.waitingForReader }
            assertNull("reader lag must not kill recording", worker.status.failure)
            assertEquals(OpusPacketBlockStore.AppendResult.SAVE_READER_LAG,
                worker.status.lastStoreRefusal)
            assertEquals(640, worker.status.pendingPcmBytes)
            val offered = CountDownLatch(1)
            var accepted = OpusPcmQueue.OfferResult.FULL
            Thread {
                accepted = worker.offerPcm(pcm(4), 0, 640, 4)
                offered.countDown()
            }.start()
            assertTrue("capture waited for the pinned reader", offered.await(1, TimeUnit.SECONDS))
            assertEquals(OpusPcmQueue.OfferResult.ADDED, accepted)
            val workerThread = worker.javaClass.getDeclaredField("thread").apply { isAccessible = true }
                .get(worker) as Thread
            awaitState("worker spun instead of waiting for the reader with accepted PCM queued") {
                workerThread.state == Thread.State.TIMED_WAITING
            }
        } finally { pin.close() }
        awaitState("worker did not resume after pin release") { !worker.status.waitingForReader }
        assertNull(worker.status.failure)
        worker.requestFinish()
        assertTrue(worker.awaitTermination(5, TimeUnit.SECONDS))
        assertTrue(worker.status.finished)
        assertNull(worker.status.failure)
        assertEquals(0, worker.status.pendingPcmBytes)
        assertEquals(3840L, constrained.endSample48k)
        assertEquals(1, worker.segments.size)
        constrained.pinWindow()!!.use { window ->
            var packets = 0
            while (true) {
                val item = window.readNext() ?: break
                assertTrue("accepted queued PCM was turned into silence", item is OpusPacketBlockStore.Item.Packet)
                packets++
            }
            assertTrue(packets > 0)
        }
    }

    @Test fun finishSealsAdmissionAtExactFrameAndTerminalOffersHaveReasons() {
        val worker = OpusMemoryWorker(config, store(), queue(), { FakeCodec() }, System::nanoTime)
        assertEquals(OpusPcmQueue.OfferResult.ADDED, worker.offerPcm(pcm(), 0, 640, 1))
        val boundary = worker.requestFinish()
        assertEquals(960L, boundary.captureEndSample48k)
        repeat(1000) {
            assertEquals(OpusPcmQueue.OfferResult.FINISHING, worker.offerPcm(pcm(), 0, 640, 2))
        }
        worker.pumpOnce()
        worker.pumpOnce()
        assertTrue(worker.status.finished)
        assertEquals(OpusPcmQueue.OfferResult.FINISHED, worker.offerPcm(pcm(), 0, 640, 3))
        worker.close()
        assertEquals(OpusPcmQueue.OfferResult.CLOSED, worker.offerPcm(pcm(), 0, 640, 4))
        assertEquals(960L, worker.store.endSample48k)
    }

    @Test fun fiveHundredGapsInTwoHoursStayOnCaptureClock() {
        val store = OpusPacketBlockStore(nanoTime = { 0L })
        val queue = OpusPcmQueue(config, 640, 640)
        val worker = OpusMemoryWorker(config, store, queue,
            { FakeCodec(preSkipSamples48k = 312) }, { 0L })
        val rejected = ByteArray(460_160) // 14.38 s at 16 kHz mono.
        repeat(500) {
            assertEquals(OpusPcmQueue.OfferResult.ADDED, worker.offerPcm(pcm(), 0, 640, 0))
            worker.pumpOnce()
            assertEquals(OpusPcmQueue.OfferResult.FULL,
                worker.offerPcm(rejected, 0, rejected.size, 0))
            worker.pumpOnce()
            assertEquals("interval $it", OpusMemoryWorker.Failure.QUEUE_FULL, worker.status.failure)
        }
        worker.requestFinish()
        worker.pumpOnce()
        assertTrue(worker.status.finished)
        assertEquals(2L * 60 * 60 * 48_000, worker.store.endSample48k)
        assertEquals(500, worker.segments.size)
    }

    @Test fun closeThenDiscardWipesPcmAndRejectsLaterCapture() {
        val queue = queue()
        val store = store()
        val worker = OpusMemoryWorker(config, store, queue,
            { FakeCodec(emitDuringFeed = false) }, System::nanoTime)
        val original = pcm(9)
        worker.offerPcm(original, 0, original.size, 1)
        worker.pumpOnce()
        worker.close()
        assertArrayEquals(original, worker.snapshotPendingPcm().single().bytes)
        assertEquals(OpusPcmQueue.OfferResult.CLOSED, worker.offerPcm(pcm(), 0, 640, 2))
        assertTrue(worker.discard(1, TimeUnit.SECONDS))
        assertEquals(0, worker.status.pendingPcmBytes)
        assertEquals(0L, store.budgetedBytes)
        assertNull(worker.pendingPacket)
        assertEquals(OpusPcmQueue.OfferResult.DISCARDED, worker.offerPcm(pcm(), 0, 640, 3))
        val slots = queue.javaClass.getDeclaredField("slots").apply { isAccessible = true }
            .get(queue) as Array<*>
        assertTrue(slots.all { (it as OpusPcmQueue.Slot).bytes.all { byte -> byte == 0.toByte() } })
    }

    @Test fun lateCodecPacketAfterStoreClearIsRejectedAndOldSegmentsDisappear() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val store = store()
        val worker = OpusMemoryWorker(config, store, queue(), {
            FakeCodec(onFeed = { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) })
        }, System::nanoTime)
        worker.offerPcm(pcm(), 0, 640, 1)
        worker.start()
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        store.clear(newElapsedRealtimeAnchorNanos = 100)
        release.countDown()
        assertTrue(worker.awaitTermination(5, TimeUnit.SECONDS))
        assertEquals(OpusMemoryWorker.Failure.SESSION_RESET, worker.status.failure)
        assertEquals(0L, store.budgetedBytes)
        assertNull(store.pinWindow())
        assertTrue(worker.segments.isEmpty())
        assertEquals(OpusPcmQueue.OfferResult.FAILED, worker.offerPcm(pcm(), 0, 640, 2))
    }

    @Test fun oldWorkerDiscardCannotEraseNewSessionAfterStoreReset() {
        val store = store()
        val worker = OpusMemoryWorker(config, store, queue(), { FakeCodec() }, System::nanoTime)
        val oldGeneration = store.sessionGeneration
        store.clear(newElapsedRealtimeAnchorNanos = 100)
        assertTrue(store.sessionGeneration > oldGeneration)
        assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
            store.append(byteArrayOf(1, 2), 960, expectedGeneration = store.sessionGeneration))
        val newSessionBytes = store.budgetedBytes

        assertTrue(worker.discard(1, TimeUnit.SECONDS))

        assertEquals(newSessionBytes, store.budgetedBytes)
        assertEquals(1L, store.pinWindow()!!.use { it.window.nextSequence - it.window.firstSequence })
    }

    @Test fun workerCannotReuseAnotherWorkersPacketMemory() {
        val memory = store()
        OpusMemoryWorker(config, memory, queue(), { FakeCodec() }, System::nanoTime)
        assertThrows(IllegalStateException::class.java) {
            OpusMemoryWorker(config, memory, queue(), { FakeCodec() }, System::nanoTime)
        }
    }

    @Test fun discardAlsoZeroesPacketHeldDuringSaveReaderLag() {
        val store = OpusPacketBlockStore(blockSizeBytes = 2, maxBytes = 372,
            saveReserveBytes = 0, allocationPageBytes = 1, nanoTime = System::nanoTime)
        val worker = OpusMemoryWorker(config, store, OpusPcmQueue(config, 640, 2560),
            { FakeCodec() }, System::nanoTime)
        worker.offerPcm(pcm(), 0, 640, 1)
        worker.pumpOnce()
        val pin = store.pinWindow()!!
        worker.offerPcm(pcm(), 0, 640, 2)
        worker.offerPcm(pcm(), 0, 640, 3)
        worker.start()
        awaitState("worker never held a packet behind the pinned reader") { worker.status.waitingForReader }
        val held = worker.pendingPacket!!
        assertTrue(held.any { it != 0.toByte() })
        assertTrue(worker.discard(5, TimeUnit.SECONDS))
        assertTrue(held.all { it == 0.toByte() })
        assertNull(worker.pendingPacket)
        assertEquals(0L, store.budgetedBytes)
        pin.close()
    }

    @Test fun captureOfferAndStopDoNotWaitForBlockedCodec() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val worker = OpusMemoryWorker(config, store(), queue(), {
            FakeCodec(onFeed = { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) })
        }, System::nanoTime)
        worker.offerPcm(pcm(), 0, 640, 0)
        worker.start()
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val finishedOffer = CountDownLatch(1)
        var accepted = OpusPcmQueue.OfferResult.FULL
        Thread { accepted = worker.offerPcm(pcm(), 0, 640, 1); finishedOffer.countDown() }.start()
        assertTrue("capture waited for MediaCodec", finishedOffer.await(1, TimeUnit.SECONDS))
        assertEquals(OpusPcmQueue.OfferResult.ADDED, accepted)
        worker.close()
        release.countDown()
        assertTrue("service stop waited for MediaCodec", worker.awaitTermination(5, TimeUnit.SECONDS))
        assertNull("normal close was misreported as codec failure", worker.status.failure)
    }

    /** Oracle: the codec's temporary packet is erased after the store copies its own bytes. */
    @Test fun acceptedPacketErasesCodecOwnedCopy() {
        val codecPacket = byteArrayOf(0xf8.toByte(), 11, 22)
        val worker = OpusMemoryWorker(config, store(), queue(), {
            object : OpusCodecSession {
                override val outputChannels = 1
                override val preSkipSamples48k = 0
                override fun feed(pcm: ByteArray, offset: Int, length: Int,
                    packet: (ByteArray) -> Unit) { packet(codecPacket) }
                override fun poll(packet: (ByteArray) -> Unit) = Unit
                override fun finish(packet: (ByteArray) -> Unit) = Unit
                override fun close() = Unit
            }
        }, System::nanoTime)
        worker.offerPcm(pcm(), 0, 640, 1)
        worker.pumpOnce()
        assertTrue(codecPacket.all { it == 0.toByte() })
        worker.store.pinWindow()!!.use { pin ->
            assertArrayEquals(byteArrayOf(0xf8.toByte(), 11, 22),
                (pin.readNext() as OpusPacketBlockStore.Item.Packet).bytes)
        }
    }
}
