package cc.machado.audioblackbox.audio

import android.net.Uri
import cc.machado.audioblackbox.export.StreamingAudioWriter
import cc.machado.audioblackbox.export.StreamingExportSink
import cc.machado.audioblackbox.export.StreamingExportTarget
import cc.machado.audioblackbox.settings.SaveAudioFormat
import java.io.ByteArrayOutputStream
import java.io.FileDescriptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PcmMemorySessionTest {
    /** A config change must still admit the microphone frames that follow it. */
    @Test fun coordinatorKeepsPcmAfterMinutesAndQualityChanges() {
        for (newConfig in listOf(
            AudioConfig(sampleRateHz = 16_000, bufferDurationMinutes = 35),
            AudioConfig(sampleRateHz = 32_000, bufferDurationMinutes = 30),
        )) {
            val initial = AudioConfig(sampleRateHz = 16_000, bufferDurationMinutes = 30)
            val ring = RingBuffer(128 * 1024, initialConfig = initial)
            val session = PcmMemorySession(
                MemoryFormatSwitchCoordinator.MemoryProfile(SaveAudioFormat.AAC, initial),
                ring, FakeSink(), writerFactory = { _, _ -> FakeWriter() })
            val coordinator = MemoryFormatSwitchCoordinator(session,
                MemoryFormatSwitchCoordinator.SessionFactory { error("no switch") },
                MemoryFormatSwitchCoordinator.InputTransitionFactory { _, _ -> error("no switch") },
                {})
            val first = ByteArray(initial.bytesPerSecond) { 1 }
            val second = ByteArray(newConfig.bytesPerSecond) { 2 }
            coordinator.routeFrame(coordinator.beginRead(), first, 0, first.size,
                0L, 1_000_000_000L)
            session.prepareConfigChange(newConfig)
            if (newConfig.sampleRateHz != initial.sampleRateHz) ring.setFormat(newConfig)
            session.onCaptureConfigChanged()
            assertTrue(coordinator.routeFrame(coordinator.beginRead(), second, 0, second.size,
                1_000_000_000L, 2_000_000_000L) is
                MemoryFormatSwitchCoordinator.FrameResult.Routed)
            assertEquals(first.size + second.size.toLong(), ring.bufferedBytes())
        }
    }

    @Test fun aacSettingsChangeKeepsTheSameMemoryAndAllBufferedPcm() {
        val old = AudioConfig(sampleRateHz = 16_000, channelCount = 1)
        val next = AudioConfig(sampleRateHz = 32_000, channelCount = 1)
        val ring = RingBuffer(64 * 1024, initialConfig = old)
        val session = PcmMemorySession(
            MemoryFormatSwitchCoordinator.MemoryProfile(SaveAudioFormat.AAC, old),
            ring, FakeSink(), writerFactory = { _, _ -> FakeWriter() })
        session.offerFrame(ByteArray(3_200), 0, 3_200, 1)
        session.prepareConfigChange(next)
        ring.setFormat(next)
        session.onCaptureConfigChanged()
        session.offerFrame(ByteArray(4_096), 0, 4_096, 2)
        assertSame(ring, session.ring)
        assertEquals(7_296L, ring.bufferedBytes())
        assertEquals(next, session.profile.config)
        assertEquals(2, ring.activeSegments().size)
    }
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

    private class FakeSink(private val failPrepare: Boolean = false,
        private val failAbort: Boolean = false) : StreamingExportSink {
        var finished = false
        override fun openStreaming(displayName: String, mimeType: String): StreamingExportTarget {
            assertEquals("audio/aac", mimeType)
            return object : StreamingExportTarget {
                override val uri: Uri get() = error("not used")
                override val fileDescriptor = FileDescriptor()
                override val outputStream = ByteArrayOutputStream()
                override fun prepare() { if (failPrepare) error("prepare failed") }
                override fun abortAndDelete() { if (failAbort) error("cleanup failed") }
                override fun finish() { finished = true }
                override fun refinalizeMetadata() = Unit
                override fun close() = Unit
            }
        }
    }

    @Test fun failedCleanupDuringSwitchIsReportedAsPartialFile() {
        val config = AudioConfig(sampleRateHz = 16_000, channelCount = 1)
        val session = PcmMemorySession(
            MemoryFormatSwitchCoordinator.MemoryProfile(SaveAudioFormat.AAC, config),
            RingBuffer(32_000, initialConfig = config),
            FakeSink(failPrepare = true, failAbort = true),
            writerFactory = { _, _ -> FakeWriter() })
        assertEquals(MemoryFormatSwitchCoordinator.SaveResult.Failed(
            MemoryFormatSwitchCoordinator.SaveFailure.CLEANUP),
            session.saveCatchingUp("blackbox_failed.aac", { false }) { null })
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
                assertEquals("the interruption advances the captured timeline", 14_400L, end)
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

    /** Oracle: a paused AAC session crosses the real coordinator turn into OGG with its gap intact. */
    @Test fun aacToOggAfterInterruptionSavesTheOldTimeline() {
        val config = AudioConfig(sampleRateHz = 16_000, channelCount = 1)
        val writer = FakeWriter()
        val sink = FakeSink()
        val old = PcmMemorySession(
            MemoryFormatSwitchCoordinator.MemoryProfile(SaveAudioFormat.AAC, config),
            RingBuffer(64_000, initialConfig = config), sink, writerFactory = { _, _ -> writer })
        val nextProfile = MemoryFormatSwitchCoordinator.MemoryProfile(SaveAudioFormat.OPUS, config)
        val next = object : MemoryFormatSwitchCoordinator.MemorySession {
            override val profile = nextProfile
            override val retainedSamples48k = 0L
            override fun offerFrame(pcm: ByteArray, offset: Int, length: Int,
                captureEndNanos: Long) = MemoryFormatSwitchCoordinator.OfferResult.ACCEPTED
            override fun offerGap(durationSamples48k: Long,
                reason: MemoryFormatSwitchCoordinator.GapReason) = true
            override fun sealAt(captureEndSample48k: Long) = true
            override fun saveCatchingUp(displayName: String, sourceDrained: () -> Boolean,
                freezeWhenCaughtUp: (Long) -> Long?) = MemoryFormatSwitchCoordinator.SaveResult.Saved
            override fun isDrained() = true
            override fun close() = Unit
            override fun discard() = true
        }
        val committed = mutableListOf<MemoryFormatSwitchCoordinator.MemoryProfile>()
        val coordinator = MemoryFormatSwitchCoordinator(old,
            MemoryFormatSwitchCoordinator.SessionFactory { next },
            MemoryFormatSwitchCoordinator.InputTransitionFactory { _, _ ->
                MemoryFormatSwitchCoordinator.PreparedInput(false) }, committed::add)
        val pcm = ByteArray(config.bytesPerSecond) { 3 }
        coordinator.routeFrame(coordinator.beginRead(), pcm, 0, pcm.size,
            0L, 1_000_000_000L)
        assertTrue(coordinator.recordInterruption(4_800))
        assertEquals(MemoryFormatSwitchCoordinator.SwitchResult.Switched(52_800L, true),
            coordinator.switchTo(nextProfile, "blackbox_before_ogg.aac"))
        assertEquals(listOf("pcm:3:32000", "gap:100"), writer.events)
        assertEquals(listOf(nextProfile), committed)
        assertTrue(sink.finished)
    }
}
