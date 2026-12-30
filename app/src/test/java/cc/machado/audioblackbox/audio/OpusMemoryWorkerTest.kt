package cc.machado.audioblackbox.audio

import cc.machado.audioblackbox.export.OpusUnavailableException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class OpusMemoryWorkerTest {
    private val config = AudioConfig(sampleRateHz = 16_000, channelCount = 1)
    private fun store() = OpusPacketBlockStore(blockSizeBytes = 8, maxBytes = 2048,
        saveReserveBytes = 0, allocationPageBytes = 1)
    private fun queue() = OpusPcmQueue(config, slotBytes = 640, capacityBytes = 1280)
    private fun pcm(value: Byte = 1) = ByteArray(640) { value }
    private class FakeCodec(
        private val failAtFeed: Int = Int.MAX_VALUE,
        private val emitDuringFeed: Boolean = true,
        private val onFeed: (() -> Unit)? = null,
    ) : OpusCodecSession {
        override val preSkipSamples48k = 0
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
            val worker = OpusMemoryWorker(config, store(), queue, factory)
            assertTrue(worker.offerPcm(pcm(), 0, 640, 100))
            worker.pumpOnce()
            assertEquals(expected, worker.status.failure)
            assertEquals(640, worker.status.pendingPcmBytes)
            assertEquals(0L, worker.store.endSample48k)
        }
    }

    @Test fun codecFailureKeepsReadyPacketsAndUnacknowledgedPcm() {
        val queue = queue()
        val worker = OpusMemoryWorker(config, store(), queue, { FakeCodec(failAtFeed = 2) })
        assertTrue(worker.offerPcm(pcm(1), 0, 640, 100))
        assertTrue(worker.offerPcm(pcm(2), 0, 640, 200))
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
        val worker = OpusMemoryWorker(config, store(), queue, { FakeCodec() })
        assertTrue(worker.offerPcm(pcm(1), 0, 640, 100))
        assertTrue(worker.offerPcm(pcm(2), 0, 640, 200))
        assertFalse(worker.offerPcm(pcm(3), 0, 640, 300))
        assertEquals(OpusMemoryWorker.Failure.QUEUE_FULL, worker.status.failure)
        worker.pumpOnce()
        worker.pumpOnce()
        assertEquals(0, worker.status.pendingPcmBytes)
        assertTrue(worker.offerPcm(pcm(4), 0, 640, 400))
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
            { FakeCodec(emitDuringFeed = false) })
        assertTrue(worker.offerPcm(pcm(1), 0, 640, 1))
        assertFalse(worker.offerPcm(pcm(2), 0, 640, 2))
        worker.pumpOnce() // The codec still owns the only PCM slot.
        assertEquals(640, worker.status.pendingPcmBytes)
        worker.pumpOnce() // Drain EOS and make the rejected duration explicit.
        assertEquals(0, worker.status.pendingPcmBytes)
        assertTrue(worker.offerPcm(pcm(3), 0, 640, 3))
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

    @Test fun stalledCodecTimesOutButLeavesSubmittedPcmForRecovery() {
        var now = 0L
        val worker = OpusMemoryWorker(config, store(), queue(),
            { FakeCodec(emitDuringFeed = false) }, { now }, codecIdleLimitNanos = 5)
        worker.offerPcm(pcm(), 0, 640, 0)
        worker.pumpOnce()
        now = 5
        worker.pumpOnce()
        assertEquals(OpusMemoryWorker.Failure.CODEC_TIMEOUT, worker.status.failure)
        assertEquals(640, worker.status.pendingPcmBytes)
    }

    @Test fun captureOfferAndStopDoNotWaitForBlockedCodec() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val worker = OpusMemoryWorker(config, store(), queue(), {
            FakeCodec(onFeed = { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) })
        })
        worker.offerPcm(pcm(), 0, 640, 0)
        worker.start()
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val finishedOffer = CountDownLatch(1)
        var accepted = false
        Thread { accepted = worker.offerPcm(pcm(), 0, 640, 1); finishedOffer.countDown() }.start()
        assertTrue("capture waited for MediaCodec", finishedOffer.await(1, TimeUnit.SECONDS))
        assertTrue(accepted)
        worker.close()
        release.countDown()
        assertTrue("service stop waited for MediaCodec", worker.awaitTermination(5, TimeUnit.SECONDS))
    }
}
