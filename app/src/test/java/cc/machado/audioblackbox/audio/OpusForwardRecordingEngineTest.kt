package cc.machado.audioblackbox.audio

import android.net.Uri
import cc.machado.audioblackbox.export.ForwardRecordingState
import cc.machado.audioblackbox.export.OggTestParser
import cc.machado.audioblackbox.export.StreamingExportSink
import cc.machado.audioblackbox.export.StreamingExportTarget
import cc.machado.audioblackbox.settings.SaveAudioFormat
import java.io.ByteArrayOutputStream
import java.io.FileDescriptor
import org.junit.Assert.*
import org.junit.Test

class OpusForwardRecordingEngineTest {
    private val config = AudioConfig(sampleRateHz = 16_000, channelCount = 1)

    private class FakeCodec : OpusCodecSession {
        override val preSkipSamples48k = 0
        override val outputChannels = 1
        override fun feed(pcm: ByteArray, offset: Int, length: Int,
            packet: (ByteArray) -> Unit) { packet(byteArrayOf(0xf8.toByte(), 0x11, 0x22)) }
        override fun poll(packet: (ByteArray) -> Unit) = Unit
        override fun finish(packet: (ByteArray) -> Unit) = Unit
        override fun close() = Unit
    }

    private class FakeSink : StreamingExportSink {
        val output = ByteArrayOutputStream()
        var prepared = false
        var finished = false
        override fun openStreaming(displayName: String, mimeType: String): StreamingExportTarget =
            object : StreamingExportTarget {
                override val uri: Uri get() = error("not used")
                override val fileDescriptor = FileDescriptor()
                override val outputStream = output
                override fun prepare() { prepared = true }
                override fun finish() { finished = true }
                override fun refinalizeMetadata() = Unit
                override fun close() = Unit
            }
    }

    @Test(timeout = 60_000) fun liveFileContainsPastAndCaptureThroughStop() {
        val sink = FakeSink()
        val session = OpusMemorySession(
            MemoryFormatSwitchCoordinator.MemoryProfile(SaveAudioFormat.OPUS, config), sink,
            codecFactory = { FakeCodec() }, workerNanoTime = System::nanoTime)
        assertTrue(session.store.ceilingBytes + OpusPcmQueue.DEFAULT_CAPACITY_BYTES +
            OPUS_TRANSITION_RING_BYTES <= 32L * 1024 * 1024)
        session.start()
        val pcm = ByteArray(640)
        assertEquals(MemoryFormatSwitchCoordinator.OfferResult.ACCEPTED,
            session.offerFrame(pcm, 0, pcm.size, 1_000_000))
        assertTrue(session.store.awaitSequence(session.store.sessionGeneration, 0, 5_000))
        val live = OpusForwardRecordingEngine(session, sink)
        assertTrue(live.start("blackbox_live.ogg") is ForwardRecordingState.Recording)
        assertEquals(MemoryFormatSwitchCoordinator.OfferResult.ACCEPTED,
            session.offerFrame(pcm, 0, pcm.size, 2_000_000))
        assertTrue(session.store.awaitSequence(session.store.sessionGeneration, 1, 5_000))
        val result = live.stop()
        assertTrue(result is ForwardRecordingState.Success)
        assertTrue(sink.prepared && sink.finished)
        assertTrue((result as ForwardRecordingState.Success).bytesWritten > 0)
        val packets = OggTestParser.parse(sink.output.toByteArray()).packets
        assertEquals("Live must include the packet captured before the tap and the later packet",
            4, packets.size)
        assertArrayEquals(byteArrayOf(0xf8.toByte(), 0x11, 0x22), packets[2])
        assertArrayEquals(byteArrayOf(0xf8.toByte(), 0x11, 0x22), packets[3])
        session.close()
        assertTrue(session.discard())
    }
}
