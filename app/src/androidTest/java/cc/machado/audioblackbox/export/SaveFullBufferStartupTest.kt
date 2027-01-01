package cc.machado.audioblackbox.export

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cc.machado.audioblackbox.audio.AudioConfig
import cc.machado.audioblackbox.audio.RingBuffer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SaveFullBufferStartupTest {
    /** Real AAC/Opus codec startup, with deterministic capture progress during destination open
     * and after codec preparation. A pre-open start fails because the full ring evicts it. */
    @Test fun threeProfilesAndThreeOpenTimesKeepReadableAudioInBothFormats() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val tempDir = File(context.cacheDir, "save-full-${System.nanoTime()}").apply { mkdirs() }
        try {
            for (config in listOf(AudioConfig(16_000, 1), AudioConfig(32_000, 1),
                AudioConfig(44_100, 2))) for (format in listOf("AAC", "OGG"))
                for (openMillis in listOf(30, 100, 500)) {
                    val ring = RingBuffer(config.bytesPerSecond * 2, initialConfig = config)
                    ring.write(ByteArray(ring.capacityBytes) { 1 })
                    val fixedEnd = ring.writeCursor()
                    val output = ByteArrayOutputStream()
                    var committed = false
                    var aborted = false
                    val sink = object : ExportSink {
                        override fun open(displayName: String, mimeType: String): ExportTarget {
                            ring.write(ByteArray(config.bytesPerSecond * openMillis / 1_000) { 2 })
                            return object : ExportTarget {
                                override val outputStream: OutputStream = output
                                override fun commit() { committed = true }
                                override fun abort() { aborted = true }
                            }
                        }
                    }
                    val real = if (format == "AAC") AacPayloadEncoder(tempDir)
                        else OpusPayloadEncoder(tempDir)
                    var readyOldest = -1L
                    val encoder = object : PayloadEncoder by real {
                        override fun prepare(config: AudioConfig): PreparedPayloadEncoder {
                            val prepared = real.prepare(config)
                            ring.write(ByteArray(config.bytesPerSecond / 10) { 3 })
                            readyOldest = ring.oldestCursor()
                            return prepared
                        }
                    }
                    val engine = ExportEngine(config = config, readSinceProvider = ring::readSince,
                        writeCursorProvider = ring::writeCursor,
                        oldestCursorProvider = ring::oldestCursor,
                        capacityBytesProvider = { ring.capacityBytes },
                        exportFloorAdvancerProvider = { ring::advanceExportFloor },
                        estimateTimestampProvider = ring::estimateTimestamp,
                        gapsProvider = { emptyList() }, sink = sink, payloadEncoder = encoder)

                    val result = engine.export(2_000, 1)

                    assertTrue("$config $format $openMillis ms: $result", result is ExportState.Success)
                    val input = (result as ExportState.Success).input!!
                    assertTrue("cursor fixed before codec startup: $input", input.startCursor >= readyOldest)
                    assertEquals(fixedEnd, input.endCursor)
                    assertEquals(fixedEnd, ring.exportFloor())
                    assertTrue(committed)
                    assertFalse(aborted)
                    val bytes = output.toByteArray()
                    assertTrue("empty $format output", bytes.isNotEmpty())
                    if (format == "OGG") assertEquals("OggS", bytes.copyOfRange(0, 4).toString(Charsets.US_ASCII))
                    else assertEquals("ftyp", bytes.copyOfRange(4, 8).toString(Charsets.US_ASCII))
                }
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
