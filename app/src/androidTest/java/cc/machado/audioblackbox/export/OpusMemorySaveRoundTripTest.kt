package cc.machado.audioblackbox.export

import android.net.Uri
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cc.machado.audioblackbox.audio.AudioConfig
import cc.machado.audioblackbox.audio.OpusMemoryWorker
import cc.machado.audioblackbox.audio.OpusPacketBlockStore
import cc.machado.audioblackbox.audio.OpusPcmQueue
import java.io.File
import java.io.FileDescriptor
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OpusMemorySaveRoundTripTest {
    /** Two codec sessions remain one Ogg serial with an audible silence between their tones. */
    @Test fun resumedSegmentAndGapDecodeAsOneStream() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val config = AudioConfig(sampleRateHz = 16_000, channelCount = 1)
        val store = OpusPacketBlockStore()
        val worker = OpusMemoryWorker(config, store,
            OpusPcmQueue(config, slotBytes = 4096, capacityBytes = 4096))
        val first = ToneGenerator.tone(440.0, 16_000, 128)
        val lost = ToneGenerator.tone(660.0, 16_000, 128)
        val resumed = ToneGenerator.tone(880.0, 16_000, 128)
        val file = File(context.cacheDir, "opus_memory_gap_${System.nanoTime()}.ogg")
        try {
            assertEquals(OpusPcmQueue.OfferResult.ADDED,
                worker.offerPcm(first, 0, first.size, SystemClock.elapsedRealtimeNanos()))
            assertEquals(OpusPcmQueue.OfferResult.FULL,
                worker.offerPcm(lost, 0, lost.size, SystemClock.elapsedRealtimeNanos()))
            worker.pumpOnce()
            worker.pumpOnce()
            assertEquals(OpusPcmQueue.OfferResult.ADDED,
                worker.offerPcm(resumed, 0, resumed.size, SystemClock.elapsedRealtimeNanos()))
            worker.pumpOnce()
            worker.requestFinish()
            worker.pumpOnce()
            assertTrue("worker failure: ${worker.status}", worker.status.finished)
            assertEquals(2, worker.segments.size)
            val result = OpusMemorySave(store, { worker.segments }, fileSink(file))
                .save("blackbox_memory_gap.ogg") { it }
            assertTrue("save failed: $result", result is OpusMemorySave.Result.Saved)
            var rate = 0
            val decoded = OggPrefixQualificationTest().decode(file) { format ->
                rate = format.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE)
            }
            val frames = decoded.size / 2
            assertTrue("decoded $frames frames at $rate",
                kotlin.math.abs(frames - rate * 384L / 1000) <= rate / 50)
            fun slice(startMs: Int, endMs: Int) = decoded.copyOfRange(
                startMs * rate / 1000 * 2, endMs * rate / 1000 * 2)
            assertEquals(440.0, GoertzelDetector.dominantFrequency(slice(25, 105),
                listOf(440.0, 660.0, 880.0), rate, 1), 0.0)
            assertEquals(880.0, GoertzelDetector.dominantFrequency(slice(280, 355),
                listOf(440.0, 660.0, 880.0), rate, 1), 0.0)
            fun rms(pcm: ByteArray): Double {
                var squares = 0.0
                for (index in pcm.indices step 2) {
                    val value = ((pcm[index + 1].toInt() shl 8) or (pcm[index].toInt() and 255)).toShort().toInt()
                    squares += value.toDouble() * value
                }
                return kotlin.math.sqrt(squares / (pcm.size / 2))
            }
            assertTrue("gap leaked tone", rms(slice(155, 215)) < rms(slice(25, 105)) * 0.2)
        } finally {
            worker.close()
            file.delete()
        }
    }

    /** Real codec + small store force a cut; the saved first and last audio remain decodable. */
    @Test fun cutStartWithPreRollAndDrainedEndDecodeInOneOggStream() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val config = AudioConfig(sampleRateHz = 16_000, channelCount = 1)
        val store = OpusPacketBlockStore(blockSizeBytes = 512, maxBytes = 4096,
            encoderDelaySamples48k = 312, cutPreRollSamples48k = 3840,
            saveReserveBytes = 0, allocationPageBytes = 1)
        val worker = OpusMemoryWorker(config, store)
        val source = ToneGenerator.tone(440.0, 16_000, 1000) +
            ToneGenerator.tone(880.0, 16_000, 1000)
        val file = File(context.cacheDir, "opus_memory_save_${System.nanoTime()}.ogg")
        try {
            var offset = 0
            while (offset < source.size) {
                val size = minOf(4096, source.size - offset)
                assertEquals(OpusPcmQueue.OfferResult.ADDED,
                    worker.offerPcm(source, offset, size, SystemClock.elapsedRealtimeNanos()))
                offset += size
            }
            worker.start()
            worker.requestFinish()
            assertTrue(worker.awaitTermination(30, TimeUnit.SECONDS))
            assertNull("worker failure: ${worker.status}", worker.status.failure)
            assertTrue("store never cut", store.oldestAudibleSample48k > 48_000L)
            val retained = store.pinWindow()!!.use { it.window }
            val result = OpusMemorySave(store, { worker.segments }, fileSink(file))
                .save("blackbox_memory_cut.ogg") { it }
            assertTrue("save failed: $result", result is OpusMemorySave.Result.Saved)

            var rate = 0
            val decoded = OggPrefixQualificationTest().decode(file) { format ->
                rate = format.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE)
            }
            val frames = decoded.size / 2
            val expected = (store.endSample48k - store.oldestAudibleSample48k) * rate / 48_000
            assertTrue("decoded $frames frames, expected $expected; retained=$retained, " +
                "segment=${worker.segments.single()}, result=$result",
                kotlin.math.abs(frames - expected) <= rate / 50)
            assertTrue("too little audio after cut: $frames", frames > rate / 5)
            val early = decoded.copyOfRange(rate / 20 * 2, rate / 5 * 2)
            val late = decoded.copyOfRange((frames - rate / 5) * 2, (frames - rate / 20) * 2)
            assertEquals(880.0, GoertzelDetector.dominantFrequency(early,
                listOf(440.0, 880.0), rate, 1), 0.0)
            assertEquals(880.0, GoertzelDetector.dominantFrequency(late,
                listOf(440.0, 880.0), rate, 1), 0.0)
        } finally {
            worker.close()
            file.delete()
        }
    }

    private fun fileSink(file: File) = object : StreamingExportSink {
        override fun openStreaming(displayName: String, mimeType: String): StreamingExportTarget {
            val output = file.outputStream()
            return object : StreamingExportTarget {
                override val uri: Uri = Uri.EMPTY
                override val fileDescriptor = FileDescriptor()
                override val outputStream: OutputStream = output
                override fun prepare() = Unit
                override fun finish() { output.close() }
                override fun refinalizeMetadata() = Unit
                override fun abortAndDelete() { output.close(); file.delete() }
                override fun close() { output.close() }
            }
        }
    }
}
