package cc.machado.audioblackbox.export

import android.media.MediaScannerConnection
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cc.machado.audioblackbox.audio.AudioConfig
import cc.machado.audioblackbox.audio.RingBuffer
import cc.machado.audioblackbox.settings.SaveAudioFormat
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OpusSaveRoundTripTest {
    /** The actual Opus encoder must receive converted PCM from both quality segments. */
    @Test fun qualityChangeThroughOpusEncoderKeepsConvertedTotalNearPlan() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val voice = AudioConfig(16_000, 1)
        val highFidelity = AudioConfig(44_100, 2)
        val ring = RingBuffer(500_000, voice.bytesPerSecond)
        ring.write(ToneGenerator.tone(440.0, voice.sampleRateHz, 500, 1))
        ring.setFormat(highFidelity)
        ring.write(ToneGenerator.tone(440.0, highFidelity.sampleRateHz, 700, 2))
        val planned = BoundedExportPlanner.plan(ring.oldestCursor(), ring.writeCursor(),
            ring.estimateTimestamp(ring.oldestCursor())!!, emptyList(), ring.activeSegments(),
            highFidelity, 1_200)
        val sink = MediaStoreSink(context)
        val name = "blackbox_opus_quality_${System.nanoTime()}.ogg"
        var savedName = name
        val copy = File(context.cacheDir, name)
        try {
            val engine = ExportEngine(config = voice, readSinceProvider = ring::readSince,
                writeCursorProvider = ring::writeCursor,
                oldestCursorProvider = ring::oldestCursor,
                capacityBytesProvider = { ring.capacityBytes },
                exportFloorAdvancerProvider = { ring::advanceExportFloor },
                estimateTimestampProvider = ring::estimateTimestamp,
                gapsProvider = { emptyList() }, segmentsProvider = { ring.activeSegments() },
                sink = object : ExportSink {
                    override fun open(displayName: String, mimeType: String): ExportTarget {
                        assertEquals("audio/ogg", mimeType)
                        val target = sink.open(name, mimeType)
                        return object : ExportTarget by target {
                            override fun publish(displayName: String): String {
                                return target.publish(displayName).also { savedName = it }
                            }
                        }
                    }
                }, payloadEncoder = OpusPayloadEncoder(context.cacheDir))
            val result = engine.export(1_200, 1)
            assertTrue("$result", result is ExportState.Success)
            val delivered = (result as ExportState.Success).bytesWritten.toLong()
            assertTrue("converted PCM $delivered differs from plan ${planned.totalOutputBytes}",
                kotlin.math.abs(delivered - planned.totalOutputBytes) <= 64)
            assertEquals(ring.writeCursor(), ring.exportFloor())
            val row = sink.queryRecordings().single { it.displayName == savedName }
            context.contentResolver.openInputStream(row.uri)!!.use { input ->
                copy.outputStream().use { input.copyTo(it) }
            }
            var decodedRate = 0
            var decodedChannels = 0
            val decoded = OggPrefixQualificationTest().decode(copy) { format ->
                decodedRate = format.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE)
                decodedChannels = format.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT)
            }
            assertEquals(2, decodedChannels)
            val frames = decoded.size / (decodedChannels * 2)
            assertTrue("decoded duration from both formats: $frames at $decodedRate Hz",
                kotlin.math.abs(frames - decodedRate * 1.2) <= decodedRate / 50.0)
        } finally {
            sink.queryRecordings().filter { it.displayName == savedName || it.displayName == name }.forEach {
                context.contentResolver.delete(it.uri, null, null)
            }
            copy.delete()
        }
    }

    /** Oracle: every preset traverses the production Save encoder and sink; the scanned row
     * retains an Ogg name/MIME and the saved payload decodes to PCM, without mocked codecs. */
    @Test fun everyPresetSavesScansAndDecodes() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for ((rate, channels) in listOf(16_000 to 1, 32_000 to 1, 44_100 to 2)) {
            val config = AudioConfig(sampleRateHz = rate, channelCount = channels)
            val pcm = ToneGenerator.tone(440.0, rate, 2000, channels)
            val ring = RingBuffer(pcm.size * 2, config.bytesPerSecond).apply { write(pcm) }
            val sink = MediaStoreSink(context)
            val selector = RecordingFormatSelector({ SaveAudioFormat.OPUS }, context.cacheDir)
            val name = "blackbox_save_roundtrip_${System.nanoTime()}.ogg"
            var savedName = name
            val engine = ExportEngine(config = config,
                readSinceProvider = ring::readSince, writeCursorProvider = ring::writeCursor,
                oldestCursorProvider = ring::oldestCursor, capacityBytesProvider = { ring.capacityBytes },
                exportFloorAdvancerProvider = { ring::advanceExportFloor },
                estimateTimestampProvider = ring::estimateTimestamp, gapsProvider = { emptyList() },
                sink = object : ExportSink {
                    override fun open(displayName: String, mimeType: String): ExportTarget {
                        assertTrue(displayName.endsWith(".ogg"))
                        val target = sink.open(name, mimeType)
                        return object : ExportTarget by target {
                            override fun publish(displayName: String): String =
                                target.publish(displayName).also { savedName = it }
                        }
                    }
                }, payloadEncoder = WavPayloadEncoder, payloadEncoderProvider = selector::saveEncoder)
            val copy = File(context.cacheDir, name)
            try {
                val result = engine.export(2000, 0)
                assertTrue("$result", result is ExportState.Success)
                assertEquals(savedName, (result as ExportState.Success).displayName)
                val uri = sink.queryRecordings().single { it.displayName == savedName }.uri
                val path = context.contentResolver.query(uri, arrayOf(MediaStore.Audio.Media.DATA),
                    null, null, null)!!.use { check(it.moveToFirst()); it.getString(0) }
                val scanned = CountDownLatch(1)
                var success = false
                MediaScannerConnection.scanFile(context, arrayOf(path), arrayOf("audio/ogg")) { _, row ->
                    success = row != null
                    scanned.countDown()
                }
                assertTrue(scanned.await(30, TimeUnit.SECONDS))
                assertTrue(success)
                val row = sink.queryRecordings().single { it.uri == uri }
                assertTrue(row.displayName.endsWith(".ogg"))
                assertTrue(row.mimeType in setOf("audio/ogg", "audio/opus", "application/ogg", "audio/x-ogg"))
                context.contentResolver.openInputStream(uri)!!.use { input -> copy.outputStream().use { input.copyTo(it) } }
                // Oracle: decoder output after pre-skip is 2000ms +/- one 20ms frame.
                var decodedRate = 0
                var decodedChannels = 0
                val decoded = OggPrefixQualificationTest().decode(copy) { format ->
                    decodedRate = format.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE)
                    decodedChannels = format.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT)
                }
                assertTrue("Decoder must report its PCM rate", decodedRate > 0)
                assertEquals(channels, decodedChannels)
                val frames = decoded.size / (decodedChannels * 2)
                assertTrue("$rate/$channels decoded $frames frames at $decodedRate Hz",
                    kotlin.math.abs(frames - decodedRate * 2) <= decodedRate / 50)
                assertEquals(pcm.size.toLong(), ring.exportFloor())
            } finally {
                sink.queryRecordings().filter { it.displayName == name || it.displayName == savedName }.forEach {
                    context.contentResolver.delete(it.uri, null, null)
                }
                copy.delete()
            }
        }
    }
}
