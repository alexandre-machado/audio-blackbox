package cc.machado.audioblackbox.export

import android.net.Uri
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cc.machado.audioblackbox.audio.AudioConfig
import cc.machado.audioblackbox.audio.OpusMemoryWorker
import cc.machado.audioblackbox.audio.OpusPacketBlockStore
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.OutputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OpusMemorySaveLatencyTest {
    /** Measure a full 32 MiB copy against today's encoder for the same 48 kHz duration.
     * Synthetic large packets isolate copy cost; decoding is covered by the round-trip test. */
    @Test fun fullMemoryCopyVsCurrentExportSameDuration() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val copiedFile = File(context.cacheDir, "opus_copy_benchmark_${System.nanoTime()}.ogg")
        val encodedFile = File(context.cacheDir, "opus_encode_benchmark_${System.nanoTime()}.ogg")
        val store = OpusPacketBlockStore(maxBytes = 32L * 1024 * 1024,
            encoderDelaySamples48k = 312, saveReserveBytes = 0)
        val packet = ByteArray(1275).apply { this[0] = 0x80.toByte() } // TOC: 120 samples
        try {
            while (store.budgetedBytes < 32L * 1024 * 1024 - 16L * 1024) {
                assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
                    store.append(packet, 120, segmentId = 1))
            }
            assertTrue(store.budgetedBytes >= 31L * 1024 * 1024)
            val audibleSamples = store.endSample48k - store.oldestAudibleSample48k
            val segment = OpusMemoryWorker.Segment(1, 0, 312, 1, 0, store.endSample48k)
            val copyStart = SystemClock.elapsedRealtimeNanos()
            val result = OpusMemorySave(store, { listOf(segment) }, fileSink(copiedFile))
                .save("blackbox_copy_benchmark.ogg") { it }
            val copyNanos = SystemClock.elapsedRealtimeNanos() - copyStart
            assertTrue("memory save failed: $result", result is OpusMemorySave.Result.Saved)
            assertEquals(audibleSamples, (result as OpusMemorySave.Result.Saved).audibleSamples48k)
            assertTrue(copiedFile.length() > 31L * 1024 * 1024)

            val config = AudioConfig(sampleRateHz = 16_000, channelCount = 1)
            val pcm = ByteArray(4096)
            var remaining = audibleSamples / 3 * config.bytesPerFrame
            val encodeStart = SystemClock.elapsedRealtimeNanos()
            FileOutputStream(encodedFile).use { output ->
                val writer = StreamingOpusWriter(output.fd, config)
                while (remaining > 0) {
                    val count = minOf(remaining, pcm.size.toLong()).toInt()
                    writer.write(pcm, 0, count)
                    remaining -= count
                }
                writer.finish()
            }
            val encodeNanos = SystemClock.elapsedRealtimeNanos() - encodeStart
            assertTrue(encodedFile.length() > 0)
            System.out.println("[OpusMemorySaveLatency] retainedBytes=${store.budgetedBytes} " +
                "audibleSamples48k=$audibleSamples copyMs=${copyNanos / 1_000_000} " +
                "currentExportMs=${encodeNanos / 1_000_000}")
        } finally {
            copiedFile.delete()
            encodedFile.delete()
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
