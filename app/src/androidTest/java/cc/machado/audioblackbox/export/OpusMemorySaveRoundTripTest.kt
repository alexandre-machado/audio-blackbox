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
            // MediaExtractor + MediaCodec applies Opus pre-skip again and does not expose the
            // final sub-packet granule trim in its returned PCM. Check the container's exact
            // audible timeline here; decoded PCM below proves both retained ends are usable.
            val (preSkip, eosGranule) = oggTimeline(file)
            assertEquals((retained.audibleStartSample48k - retained.decodeStartSample48k).toInt(),
                preSkip)
            assertEquals("retained=$retained, segment=${worker.segments.single()}, result=$result",
                expected, (eosGranule - preSkip) * rate / 48_000)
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

    private fun oggTimeline(file: File): Pair<Int, Long> {
        val bytes = file.readBytes()
        var offset = 0
        var preSkip: Int? = null
        var eosGranule: Long? = null
        while (offset < bytes.size) {
            check(offset + 27 <= bytes.size &&
                String(bytes, offset, 4, Charsets.US_ASCII) == "OggS")
            val segments = bytes[offset + 26].toInt() and 255
            check(offset + 27 + segments <= bytes.size)
            var bodyBytes = 0
            repeat(segments) { bodyBytes += bytes[offset + 27 + it].toInt() and 255 }
            val bodyStart = offset + 27 + segments
            check(bodyStart + bodyBytes <= bytes.size)
            if (preSkip == null) {
                check(bodyBytes >= 19 &&
                    String(bytes, bodyStart, 8, Charsets.US_ASCII) == "OpusHead")
                preSkip = (bytes[bodyStart + 10].toInt() and 255) or
                    ((bytes[bodyStart + 11].toInt() and 255) shl 8)
            }
            if ((bytes[offset + 5].toInt() and 4) != 0) {
                eosGranule = (0 until 8).fold(0L) { value, index ->
                    value or ((bytes[offset + 6 + index].toLong() and 255L) shl (8 * index))
                }
            }
            offset = bodyStart + bodyBytes
        }
        return checkNotNull(preSkip) to checkNotNull(eosGranule)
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
