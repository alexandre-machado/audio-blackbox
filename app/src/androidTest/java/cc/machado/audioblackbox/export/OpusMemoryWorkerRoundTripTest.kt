package cc.machado.audioblackbox.export

import android.media.MediaFormat
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cc.machado.audioblackbox.audio.AudioConfig
import cc.machado.audioblackbox.audio.OpusMemoryWorker
import cc.machado.audioblackbox.audio.OpusPacketBlockStore
import cc.machado.audioblackbox.audio.OpusPcmQueue
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OpusMemoryWorkerRoundTripTest {
    /** Real emulator encoder -> RAM packets -> Ogg pages -> real decoder, including both ends. */
    @Test fun workerEncodesDrainsAndDecodesStartAndEnd() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val config = AudioConfig(sampleRateHz = 16_000, channelCount = 1)
        val source = ToneGenerator.tone(440.0, 16_000, 1000) +
            ToneGenerator.tone(880.0, 16_000, 1000)
        val store = OpusPacketBlockStore()
        val worker = OpusMemoryWorker(config, store)
        val file = File(context.cacheDir, "opus_memory_worker_${System.nanoTime()}.ogg")
        try {
            var offset = 0
            while (offset < source.size) {
                val size = minOf(4096, source.size - offset)
                assertEquals("PCM queue refused $offset", OpusPcmQueue.OfferResult.ADDED,
                    worker.offerPcm(source, offset, size, SystemClock.elapsedRealtimeNanos()))
                offset += size
            }
            worker.start()
            worker.requestFinish()
            assertTrue("Opus worker did not stop", worker.awaitTermination(30, TimeUnit.SECONDS))
            assertNull("worker failure: ${worker.status}", worker.status.failure)
            assertTrue(worker.status.finished)
            assertEquals(0, worker.status.pendingPcmBytes)
            val segment = worker.segments.single()
            assertTrue(segment.preSkipSamples48k > 0)
            assertEquals(0L, segment.captureStartSample48k)
            assertEquals(96_000L, segment.captureEndSample48k)
            var packets = 0
            file.outputStream().use { output ->
                val ogg = OggOpusWriter(output, segment.channels, 16_000, segment.preSkipSamples48k)
                store.pinWindow()!!.use { pin ->
                    while (true) {
                        val item = pin.readNext() ?: break
                        assertTrue(item is OpusPacketBlockStore.Item.Packet)
                        val packet = item as OpusPacketBlockStore.Item.Packet
                        assertEquals(segment.id, packet.segmentId)
                        ogg.writePacket(packet.bytes)
                        packets++
                    }
                }
                ogg.finish(96_000)
            }
            assertTrue("codec produced no Opus packets", packets > 0)
            var decodedRate = 0
            var channels = 0
            val decoded = OggPrefixQualificationTest().decode(file) { format ->
                decodedRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            }
            assertEquals(1, channels)
            val frames = decoded.size / (channels * 2)
            assertTrue("decoded $frames frames at $decodedRate Hz",
                kotlin.math.abs(frames - 2L * decodedRate) <= decodedRate / 50)
            fun slice(startMs: Int, endMs: Int): ByteArray = decoded.copyOfRange(
                startMs * decodedRate / 1000 * channels * 2,
                endMs * decodedRate / 1000 * channels * 2)
            assertEquals(440.0, GoertzelDetector.dominantFrequency(slice(100, 400),
                listOf(440.0, 880.0), decodedRate, channels), 0.0)
            assertEquals(880.0, GoertzelDetector.dominantFrequency(slice(1600, 1900),
                listOf(440.0, 880.0), decodedRate, channels), 0.0)
            assertNotNull(worker.status.maximumCaptureToPacketNanos)
        } finally {
            worker.close()
            file.delete()
        }
    }

    /** A queue gap starts a fresh decoder segment with its own pre-skip and audible first tone. */
    @Test fun resumedSegmentAfterGapHasDecodableFirstPacket() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val config = AudioConfig(sampleRateHz = 16_000, channelCount = 1)
        val store = OpusPacketBlockStore()
        val worker = OpusMemoryWorker(config, store,
            OpusPcmQueue(config, slotBytes = 4096, capacityBytes = 4096))
        val first = ToneGenerator.tone(440.0, 16_000, 128)
        val lost = ToneGenerator.tone(660.0, 16_000, 128)
        val resumed = ToneGenerator.tone(880.0, 16_000, 128)
        val file = File(context.cacheDir, "opus_resumed_segment_${System.nanoTime()}.ogg")
        try {
            assertEquals(OpusPcmQueue.OfferResult.ADDED,
                worker.offerPcm(first, 0, first.size, SystemClock.elapsedRealtimeNanos()))
            assertEquals(OpusPcmQueue.OfferResult.FULL,
                worker.offerPcm(lost, 0, lost.size, SystemClock.elapsedRealtimeNanos()))
            worker.pumpOnce()
            worker.pumpOnce() // Drain EOS and record the refused interval despite the full slot.
            assertEquals(OpusPcmQueue.OfferResult.ADDED,
                worker.offerPcm(resumed, 0, resumed.size, SystemClock.elapsedRealtimeNanos()))
            worker.pumpOnce()
            worker.requestFinish()
            worker.pumpOnce()
            assertTrue("worker failure: ${worker.status}", worker.status.finished)
            val segment = worker.segments.last()
            assertEquals(2L, segment.id)
            assertTrue(segment.preSkipSamples48k > 0)
            assertEquals(12_288L, segment.captureStartSample48k)
            assertEquals(18_432L, segment.captureEndSample48k)
            var foundGap = false
            var resumedPackets = 0
            file.outputStream().use { output ->
                val ogg = OggOpusWriter(output, segment.channels, 16_000, segment.preSkipSamples48k)
                store.pinWindow()!!.use { pin ->
                    while (true) {
                        when (val item = pin.readNext() ?: break) {
                            is OpusPacketBlockStore.Item.Gap -> {
                                assertEquals(6144L, item.endSample48k - item.startSample48k)
                                foundGap = true
                            }
                            is OpusPacketBlockStore.Item.Packet -> if (item.segmentId == segment.id) {
                                assertTrue(foundGap)
                                ogg.writePacket(item.bytes)
                                resumedPackets++
                            }
                        }
                    }
                }
                ogg.finish(6144)
            }
            assertTrue(foundGap)
            assertTrue(resumedPackets > 0)
            var decodedRate = 0
            var channels = 0
            val decoded = OggPrefixQualificationTest().decode(file) { format ->
                decodedRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            }
            val frames = decoded.size / (channels * 2)
            assertTrue("resumed segment decoded $frames frames at $decodedRate Hz",
                kotlin.math.abs(frames - decodedRate * 128L / 1000) <= decodedRate / 50)
            val early = decoded.copyOfRange(20 * decodedRate / 1000 * channels * 2,
                100 * decodedRate / 1000 * channels * 2)
            assertEquals(880.0, GoertzelDetector.dominantFrequency(early,
                listOf(440.0, 660.0, 880.0), decodedRate, channels), 0.0)
        } finally {
            worker.close()
            file.delete()
        }
    }
}
