package cc.machado.audioblackbox.audio

import android.net.Uri
import cc.machado.audioblackbox.export.StreamingAudioWriter
import cc.machado.audioblackbox.export.StreamingExportSink
import cc.machado.audioblackbox.export.StreamingExportTarget
import cc.machado.audioblackbox.settings.SaveAudioFormat
import java.io.ByteArrayOutputStream
import java.io.FileDescriptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PcmMemorySessionTest {
    private class FakeWriter : StreamingAudioWriter {
        val events = mutableListOf<String>()
        override var totalBytesWritten = 0L
        override var isSessionFinished = false
        override var isSessionClosed = false
        override fun write(pcmData: ByteArray, offset: Int, length: Int) {
            events += "pcm:${pcmData[offset].toInt()}:${length}"
            totalBytesWritten += length
        }
        override fun writeGap(gapDurationMillis: Long) { events += "gap:$gapDurationMillis" }
        override fun finish() { isSessionFinished = true }
        override fun close() { isSessionClosed = true }
    }

    private class FakeSink : StreamingExportSink {
        var finished = false
        override fun openStreaming(displayName: String, mimeType: String): StreamingExportTarget {
            assertEquals("audio/aac", mimeType)
            return object : StreamingExportTarget {
                override val uri: Uri get() = error("not used")
                override val fileDescriptor = FileDescriptor()
                override val outputStream = ByteArrayOutputStream()
                override fun prepare() = Unit
                override fun finish() { finished = true }
                override fun refinalizeMetadata() = Unit
                override fun close() = Unit
            }
        }
    }

    /** Oracle: the old file contains both sides of a live catch-up and the real pause interval. */
    @Test fun switchSaveCatchesNewPcmAndWritesGapAtItsCaptureBoundary() {
        val config = AudioConfig(sampleRateHz = 16_000, channelCount = 1)
        val sink = FakeSink()
        val writer = FakeWriter()
        val session = PcmMemorySession(
            MemoryFormatSwitchCoordinator.MemoryProfile(SaveAudioFormat.AAC, config),
            RingBuffer(32_000, initialConfig = config), sink, writerFactory = { _, _ -> writer })
        val first = ByteArray(3_200) { 1 }
        val second = ByteArray(3_200) { 2 }
        session.offerFrame(first, 0, first.size, 1L)
        var freezes = 0
        val result = session.saveCatchingUp("blackbox_switch.aac", { session.isDrained() }) { end ->
            if (++freezes == 1) {
                assertEquals(4_800L, end)
                assertTrue(session.offerGap(4_800,
                    MemoryFormatSwitchCoordinator.GapReason.INTERRUPTION))
                session.offerFrame(second, 0, second.size, 2L)
                null
            } else {
                assertEquals(9_600L, end)
                session.sealAt(end)
                end
            }
        }
        assertEquals(MemoryFormatSwitchCoordinator.SaveResult.Saved, result)
        assertEquals(listOf("pcm:1:3200", "gap:100", "pcm:2:3200"), writer.events)
        assertTrue(writer.isSessionFinished && sink.finished)
        session.close()
        assertTrue(session.discard())
    }
}
