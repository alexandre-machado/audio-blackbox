package cc.machado.audioblackbox.audio

import org.junit.Assert.*
import org.junit.Test

class OpusPcmQueueTest {
    private val config = AudioConfig(sampleRateHz = 16_000, channelCount = 1)

    @Test fun largerCaptureReadSplitsWithoutThrowingOrLosingSamples() {
        val queue = OpusPcmQueue(config, slotBytes = 4096, capacityBytes = 8192)
        val pcm = ByteArray(7056) { (it % 127).toByte() }
        assertEquals(OpusPcmQueue.OfferResult.ADDED, queue.offer(pcm, 0, pcm.size, 9_000_000))
        assertEquals(7056, queue.pendingPcmBytes)
        val first = queue.nextUnsubmitted()!!
        val second = queue.nextUnsubmitted()!!
        assertEquals(4096, first.length)
        assertEquals(2960, second.length)
        assertArrayEquals(pcm.copyOfRange(0, 4096), first.bytes.copyOf(first.length))
        assertArrayEquals(pcm.copyOfRange(4096, pcm.size), second.bytes.copyOf(second.length))
        assertEquals(7056L / 2 * 3, second.endSample48k)
        assertNull(queue.nextUnsubmitted())
    }

    @Test fun smallReadsPackIntoActualPcmCapacityAndOversizeRefusalIsAtomic() {
        val queue = OpusPcmQueue(config, slotBytes = 4096, capacityBytes = 8192)
        val small = ByteArray(64) { 3 }
        repeat(100) {
            assertEquals(OpusPcmQueue.OfferResult.ADDED, queue.offer(small, 0, small.size, it.toLong()))
        }
        assertEquals(6400, queue.pendingPcmBytes)
        val oversized = ByteArray(9000)
        assertEquals(OpusPcmQueue.OfferResult.FULL,
            queue.offer(oversized, 0, oversized.size, 101))
        assertEquals(6400, queue.pendingPcmBytes)
        assertEquals(100L * 64 / 2 * 3 + 9000L / 2 * 3, queue.lastCaptureSample48k)
    }

    @Test fun finishBoundaryStopsFurtherAdmissionWithoutCountingNewAudio() {
        val queue = OpusPcmQueue(config, slotBytes = 640, capacityBytes = 1280)
        val pcm = ByteArray(640)
        assertEquals(OpusPcmQueue.OfferResult.ADDED, queue.offer(pcm, 0, pcm.size, 1))
        val boundary = queue.sealForFinish()
        assertEquals(960L, boundary.captureEndSample48k)
        assertEquals(OpusPcmQueue.OfferResult.FINISHING, queue.offer(pcm, 0, pcm.size, 2))
        assertEquals(960L, queue.lastCaptureSample48k)
    }

    @Test fun microphoneGapAdvancesCaptureTimelineWithoutAddingPcm() {
        val queue = OpusPcmQueue(config, slotBytes = 640, capacityBytes = 1280)
        val pcm = ByteArray(640)
        assertEquals(OpusPcmQueue.OfferResult.ADDED, queue.offer(pcm, 0, pcm.size, 1))
        assertTrue(queue.offerGap(3_840, OpusPacketBlockStore.GapReason.MICROPHONE_RECREATED))
        assertEquals(640, queue.pendingPcmBytes)
        assertEquals(4_800L, queue.lastCaptureSample48k)
        assertEquals(OpusPcmQueue.OfferResult.ADDED, queue.offer(pcm, 0, pcm.size, 2))
        val first = queue.nextUnsubmitted()!!
        val second = queue.nextUnsubmitted()!!
        assertEquals(960L, first.endSample48k)
        assertEquals(4_800L, second.startSample48k)
        assertEquals(OpusPacketBlockStore.GapReason.MICROPHONE_RECREATED,
            queue.reasonForGap(960, 4_800))
        assertEquals(5_760L, queue.sealForFinish().captureEndSample48k)
    }
}
