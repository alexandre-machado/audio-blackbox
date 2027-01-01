package cc.machado.audioblackbox.audio

import android.net.Uri
import cc.machado.audioblackbox.export.ForwardRecordingState
import cc.machado.audioblackbox.export.OggTestParser
import cc.machado.audioblackbox.export.StreamingExportSink
import cc.machado.audioblackbox.export.StreamingExportTarget
import cc.machado.audioblackbox.settings.SaveAudioFormat
import java.io.ByteArrayOutputStream
import java.io.FileDescriptor
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test

class OpusForwardRecordingEngineTest {
    private val config = AudioConfig(sampleRateHz = 16_000, channelCount = 1)

    private class FakeCodec(private val onFeed: () -> Unit = {}) : OpusCodecSession {
        override val preSkipSamples48k = 0
        override val outputChannels = 1
        override fun feed(pcm: ByteArray, offset: Int, length: Int,
            packet: (ByteArray) -> Unit) {
            packet(byteArrayOf(0xf8.toByte(), 0x11, 0x22))
            onFeed()
        }
        override fun poll(packet: (ByteArray) -> Unit) = Unit
        override fun finish(packet: (ByteArray) -> Unit) = Unit
        override fun close() = Unit
    }
    private class DelayedCodec(private val onFeed: () -> Unit) : OpusCodecSession {
        override val preSkipSamples48k = 0
        override val outputChannels = 1
        private var pending: ByteArray? = null
        override fun feed(pcm: ByteArray, offset: Int, length: Int,
            packet: (ByteArray) -> Unit) {
            pending?.let(packet)
            pending = byteArrayOf(0xf8.toByte(), 0x11, 0x22)
            onFeed()
        }
        override fun poll(packet: (ByteArray) -> Unit) = Unit
        override fun finish(packet: (ByteArray) -> Unit) {
            pending?.let(packet)
            pending = null
        }
        override fun close() = Unit
    }

    private class FakeSink(private val failPrepare: Boolean = false,
        private val failAbort: Boolean = false) : StreamingExportSink {
        val output = ByteArrayOutputStream()
        var prepared = false
        var finished = false
        override fun openStreaming(displayName: String, mimeType: String): StreamingExportTarget =
            object : StreamingExportTarget {
                override val uri: Uri get() = error("not used")
                override val fileDescriptor = FileDescriptor()
                override val outputStream = output
                override fun prepare() {
                    prepared = true
                    if (failPrepare) error("prepare failed")
                }
                override fun abortAndDelete() { if (failAbort) error("cleanup failed") }
                override fun finish() { finished = true }
                override fun refinalizeMetadata() = Unit
                override fun close() = Unit
            }
    }

    @Test(timeout = 10_000) fun liveReportsPartialFileWhenCleanupFails() {
        val sink = FakeSink(failPrepare = true, failAbort = true)
        val encoded = CountDownLatch(1)
        val session = OpusMemorySession(
            MemoryFormatSwitchCoordinator.MemoryProfile(SaveAudioFormat.OPUS, config), sink,
            codecFactory = { FakeCodec { encoded.countDown() } },
            workerNanoTime = System::nanoTime)
        session.start()
        val pcm = ByteArray(640)
        assertEquals(MemoryFormatSwitchCoordinator.OfferResult.ACCEPTED,
            session.offerFrame(pcm, 0, pcm.size, 1_000_000L))
        assertTrue(encoded.await(5, TimeUnit.SECONDS))
        val result = OpusForwardRecordingEngine(session, sink).start("blackbox_failed-live.ogg")
        assertTrue("$result", result is ForwardRecordingState.Error &&
            result.reason == cc.machado.audioblackbox.export.ForwardRecordingFailureReason.PARTIAL_FILE)
        session.close()
        assertTrue(session.discard())
    }

    @Test(timeout = 60_000) fun liveFileContainsPastAndCaptureThroughStop() {
        val sink = FakeSink()
        val encodedFrame = AtomicReference<CountDownLatch>()
        val session = OpusMemorySession(
            MemoryFormatSwitchCoordinator.MemoryProfile(SaveAudioFormat.OPUS, config), sink,
            codecFactory = { FakeCodec { encodedFrame.get()?.countDown() } },
            workerNanoTime = System::nanoTime)
        assertTrue(session.store.ceilingBytes + OpusPcmQueue.DEFAULT_CAPACITY_BYTES +
            OPUS_TRANSITION_RING_BYTES <= 32L * 1024 * 1024)
        session.start()
        val pcm = ByteArray(640)
        repeat(10) { index ->
            val latch = CountDownLatch(1)
            encodedFrame.set(latch)
            assertEquals(MemoryFormatSwitchCoordinator.OfferResult.ACCEPTED,
                session.offerFrame(pcm, 0, pcm.size, 1_000_000L + index))
            assertTrue("pre-tap frame $index was not encoded", latch.await(5, TimeUnit.SECONDS))
        }
        val live = OpusForwardRecordingEngine(session, sink)
        assertTrue(live.start("blackbox_live.ogg") is ForwardRecordingState.Recording)
        assertTrue(live.isActive)
        assertFalse("a second touch must not create another live worker",
            OpusForwardRecordingEngine.canStartAnother(live))
        assertTrue(live.blocksCaptureFormatChange(config,
            AudioConfig(sampleRateHz = 32_000, channelCount = 1)))
        val laterLatch = CountDownLatch(1)
        encodedFrame.set(laterLatch)
        assertEquals(MemoryFormatSwitchCoordinator.OfferResult.ACCEPTED,
            session.offerFrame(pcm, 0, pcm.size, 2_000_000))
        assertTrue(laterLatch.await(5, TimeUnit.SECONDS))
        val result = live.stop()
        assertTrue(OpusForwardRecordingEngine.canStartAnother(live))
        assertFalse(live.blocksCaptureFormatChange(config,
            AudioConfig(sampleRateHz = 32_000, channelCount = 1)))
        assertTrue(result is ForwardRecordingState.Success)
        assertTrue(sink.prepared && sink.finished)
        assertTrue((result as ForwardRecordingState.Success).bytesWritten > 0)
        val packets = OggTestParser.parse(sink.output.toByteArray()).packets
        assertEquals("Live must include the packet captured before the tap and the later packet",
            13, packets.size)
        assertArrayEquals(byteArrayOf(0xf8.toByte(), 0x11, 0x22), packets[2])
        assertArrayEquals(byteArrayOf(0xf8.toByte(), 0x11, 0x22), packets[12])
        session.close()
        assertTrue(session.discard())
    }

    @Test(timeout = 10_000) fun pausedOrFailedMicrophoneLiveStopFinishesTheFile() {
        for (captureState in listOf(CaptureState.Paused,
            CaptureState.Error(CaptureErrorReason.READ_DEAD_OBJECT, "microphone failed"))) {
        val sink = FakeSink()
        val encodedFrame = AtomicReference<CountDownLatch>()
        val session = OpusMemorySession(
            MemoryFormatSwitchCoordinator.MemoryProfile(SaveAudioFormat.OPUS, config), sink,
            codecFactory = { DelayedCodec { encodedFrame.get()?.countDown() } },
            workerNanoTime = System::nanoTime)
        session.start()
        val pcm = ByteArray(640)
        repeat(10) { index ->
            val latch = CountDownLatch(1)
            encodedFrame.set(latch)
            assertEquals(MemoryFormatSwitchCoordinator.OfferResult.ACCEPTED,
                session.offerFrame(pcm, 0, pcm.size, 1_000_000L + index))
            assertTrue(latch.await(2, TimeUnit.SECONDS))
        }
        val live = OpusForwardRecordingEngine(session, sink, captureState = { captureState })
        val started = live.start("blackbox_paused-live.ogg")
        assertTrue("$started", started is ForwardRecordingState.Recording)
        assertTrue(live.stop() is ForwardRecordingState.Success)
        assertTrue(sink.finished)
        session.close()
        assertTrue(session.discard())
        }
    }
}
