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
    /**
     * Oracle: irregular microphone reads across two format boundaries must still let the AAC
     * saver catch the capture head. A zero-tolerance comparison fails for this fixed seed.
     */
    @Test fun seededIrregularQualitySequencesCatchUpWithoutAcceptingAShortRead() {
        val seed = 0x311208
        val random = kotlin.random.Random(seed)
        val configs = listOf(AudioConfig(16_000, 1), AudioConfig(32_000, 1),
            AudioConfig(44_100, 2))
        repeat(200) { case ->
            val sequence = List(3) { configs[(case + it) % configs.size] }
            val target = sequence.last()
            val ring = RingBuffer(768 * 1024, initialConfig = sequence.first())
            var writtenBytes = 0L
            val writer = object : StreamingAudioWriter {
                override var totalBytesWritten = 0L
                override var isSessionFinished = false
                override var isSessionClosed = false
                override fun write(pcmData: ByteArray, offset: Int, length: Int) {
                    writtenBytes += length
                    totalBytesWritten += length
                }
                override fun writeGap(gapDurationMillis: Long) = Unit
                override fun finish() { isSessionFinished = true }
                override fun close() { isSessionClosed = true }
            }
            val old = PcmMemorySession(MemoryFormatSwitchCoordinator.MemoryProfile(
                SaveAudioFormat.AAC, sequence.first()), ring, FakeSink(),
                writerFactory = { _, config -> assertEquals(target, config); writer })
            val nextProfile = MemoryFormatSwitchCoordinator.MemoryProfile(SaveAudioFormat.OPUS, target)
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
            val coordinator = MemoryFormatSwitchCoordinator(old,
                MemoryFormatSwitchCoordinator.SessionFactory { next },
                MemoryFormatSwitchCoordinator.InputTransitionFactory { _, _ ->
                    MemoryFormatSwitchCoordinator.PreparedInput(false) }, {})
            var expectedSeconds = 0.0
            var now = 0L
            sequence.forEachIndexed { segment, config ->
                if (segment > 0) {
                    old.prepareConfigChange(config)
                    ring.setFormat(config)
                    old.onCaptureConfigChanged()
                }
                repeat(10 + random.nextInt(15)) { block ->
                    val bytes = (if ((block + case) % 2 == 0) 3_584 else 7_168)
                        .coerceAtMost(config.bytesPerSecond / 4)
                    val aligned = bytes / config.bytesPerFrame * config.bytesPerFrame
                    val pcm = ByteArray(aligned)
                    val duration = aligned.toLong() / config.bytesPerFrame * 1_000_000_000L /
                        config.sampleRateHz
                    val result = coordinator.routeFrame(coordinator.beginRead(), pcm, 0, pcm.size,
                        now, now + duration)
                    assertTrue("seed=$seed case=$case segment=$segment block=$block: $result",
                        result is MemoryFormatSwitchCoordinator.FrameResult.Routed)
                    now += duration
                    expectedSeconds += aligned.toDouble() / config.bytesPerSecond
                }
                if (segment == 1 && case % 3 == 0) {
                    assertTrue(coordinator.recordInterruption(4_800L))
                    expectedSeconds += 0.1
                }
            }
            val before = coordinator.capturedSamples48k
            assertTrue("seed=$seed case=$case retained too short", before >= 48_000L)
            assertEquals("seed=$seed case=$case", MemoryFormatSwitchCoordinator.SwitchResult.Switched(
                before, true), coordinator.switchTo(nextProfile, "seeded_$case.aac"))
            assertTrue("seed=$seed case=$case converted file empty", writtenBytes > 0)
            assertTrue("seed=$seed case=$case duration", kotlin.math.abs(
                before / 48_000.0 - expectedSeconds) < 0.001)
        }
    }

    /** Three PCM formats and a pause stay in one save, with capture after both changes. */
    @Test fun twoQualityChangesThenPauseStillSaveTheWholeTimeline() {
        val profiles = listOf(AudioConfig(16_000, 1), AudioConfig(32_000, 1),
            AudioConfig(44_100, 2))
        for (rotation in profiles.indices) {
            val sequence = List(3) { profiles[(rotation + it) % profiles.size] }
            val targetConfig = sequence.last()
            var written = 0L
            var gapMillis = 0L
            val writer = object : StreamingAudioWriter {
                override var totalBytesWritten = 0L
                override var isSessionFinished = false
                override var isSessionClosed = false
                override fun write(pcmData: ByteArray, offset: Int, length: Int) {
                    written += length
                    totalBytesWritten += length
                }
                override fun writeGap(gapDurationMillis: Long) { gapMillis += gapDurationMillis }
                override fun finish() { isSessionFinished = true }
                override fun close() { isSessionClosed = true }
            }
            val ring = RingBuffer(512 * 1024, initialConfig = sequence.first())
            val old = PcmMemorySession(MemoryFormatSwitchCoordinator.MemoryProfile(
                SaveAudioFormat.AAC, sequence.first()), ring, FakeSink(),
                writerFactory = { _, config -> assertEquals(targetConfig, config); writer })
            val nextProfile = MemoryFormatSwitchCoordinator.MemoryProfile(
                SaveAudioFormat.OPUS, targetConfig)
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
            val coordinator = MemoryFormatSwitchCoordinator(old,
                MemoryFormatSwitchCoordinator.SessionFactory { next },
                MemoryFormatSwitchCoordinator.InputTransitionFactory { _, _ ->
                    MemoryFormatSwitchCoordinator.PreparedInput(false) }, {})
            for (index in sequence.indices) {
                val config = sequence[index]
                if (index > 0) {
                    old.prepareConfigChange(config)
                    ring.setFormat(config)
                    old.onCaptureConfigChanged()
                }
                val frame = tone(config)
                assertTrue(coordinator.routeFrame(coordinator.beginRead(), frame, 0, frame.size,
                    index * 1_000_000_000L, (index + 1L) * 1_000_000_000L) is
                    MemoryFormatSwitchCoordinator.FrameResult.Routed)
            }
            assertTrue(coordinator.recordInterruption(4_800L))
            assertEquals(MemoryFormatSwitchCoordinator.SwitchResult.Switched(148_800L, true),
                coordinator.switchTo(nextProfile, "three_profiles.aac"))
            assertEquals(100L, gapMillis)
            assertTrue("three seconds converted at ${targetConfig.sampleRateHz} Hz: $written",
                kotlin.math.abs(written - 3L * targetConfig.bytesPerSecond) <=
                    targetConfig.bytesPerFrame * 12L)
        }
    }

    /** The switch saves both PCM formats at the target rate, with the original 440 Hz pitch. */
    @Test fun aacToOggAfterQualityChangeConvertsEachSegmentInBothDirections() {
        val profiles = listOf(
            AudioConfig(sampleRateHz = 16_000, channelCount = 1),
            AudioConfig(sampleRateHz = 32_000, channelCount = 1),
            AudioConfig(sampleRateHz = 44_100, channelCount = 2),
        )
        for (firstConfig in profiles) for (secondConfig in profiles) {
            if (firstConfig == secondConfig) continue
            val output = ByteArrayOutputStream()
            val writer = object : StreamingAudioWriter {
                override var totalBytesWritten = 0L
                override var isSessionFinished = false
                override var isSessionClosed = false
                override fun write(pcmData: ByteArray, offset: Int, length: Int) {
                    output.write(pcmData, offset, length)
                    totalBytesWritten += length
                }
                override fun writeGap(gapDurationMillis: Long) = Unit
                override fun finish() { isSessionFinished = true }
                override fun close() { isSessionClosed = true }
            }
            val ring = RingBuffer(512 * 1024, initialConfig = firstConfig)
            val old = PcmMemorySession(MemoryFormatSwitchCoordinator.MemoryProfile(
                SaveAudioFormat.AAC, firstConfig), ring, FakeSink(),
                writerFactory = { _, config -> assertEquals(secondConfig, config); writer })
            val nextProfile = MemoryFormatSwitchCoordinator.MemoryProfile(
                SaveAudioFormat.OPUS, secondConfig)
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
            val coordinator = MemoryFormatSwitchCoordinator(old,
                MemoryFormatSwitchCoordinator.SessionFactory { next },
                MemoryFormatSwitchCoordinator.InputTransitionFactory { _, _ ->
                    MemoryFormatSwitchCoordinator.PreparedInput(false) }, {})
            val first = tone(firstConfig)
            val second = tone(secondConfig)
            assertTrue(coordinator.routeFrame(coordinator.beginRead(), first, 0, first.size,
                0L, 1_000_000_000L) is MemoryFormatSwitchCoordinator.FrameResult.Routed)
            old.prepareConfigChange(secondConfig)
            ring.setFormat(secondConfig)
            old.onCaptureConfigChanged()
            assertTrue(coordinator.routeFrame(coordinator.beginRead(), second, 0, second.size,
                1_000_000_000L, 2_000_000_000L) is
                MemoryFormatSwitchCoordinator.FrameResult.Routed)
            assertEquals(MemoryFormatSwitchCoordinator.SwitchResult.Switched(96_000L, true),
                coordinator.switchTo(nextProfile, "before_ogg.aac"))
            val pcm = output.toByteArray()
            val expectedBytes = secondConfig.bytesPerSecond * 2
            assertTrue("saved two seconds at ${secondConfig.sampleRateHz} Hz: ${pcm.size}",
                kotlin.math.abs(pcm.size - expectedBytes) <= secondConfig.bytesPerFrame * 4)
            val half = pcm.size / 2 / secondConfig.bytesPerFrame * secondConfig.bytesPerFrame
            assertTrue("first second keeps its pitch", crossings(pcm, 0, half,
                secondConfig.channelCount) in 435..445)
            assertTrue("second second keeps its pitch", crossings(pcm, half, pcm.size,
                secondConfig.channelCount) in 435..445)
        }
    }

    private fun tone(config: AudioConfig): ByteArray {
        val pcm = ByteArray(config.bytesPerSecond)
        for (frame in 0 until config.sampleRateHz) {
            val sample = (kotlin.math.sin(2.0 * Math.PI * 440.0 * frame /
                config.sampleRateHz) * 15_000).toInt()
            for (channel in 0 until config.channelCount) {
                val offset = (frame * config.channelCount + channel) * 2
                pcm[offset] = sample.toByte()
                pcm[offset + 1] = (sample shr 8).toByte()
            }
        }
        return pcm
    }

    private fun crossings(pcm: ByteArray, start: Int, end: Int, channels: Int): Int {
        var count = 0
        var previous = false
        val step = channels * 2
        for (index in start until end - 1 step step) {
            val value = (pcm[index].toInt() and 0xff) or (pcm[index + 1].toInt() shl 8)
            val positive = value.toShort() >= 0
            if (index > start && positive && !previous) count++
            previous = positive
        }
        return count
    }

    /** A config change must still admit the microphone frames that follow it. */
    @Test fun coordinatorKeepsPcmAfterMinutesAndQualityChanges() {
        val profiles = listOf(AudioConfig(16_000, 1), AudioConfig(32_000, 1),
            AudioConfig(44_100, 2))
        for (initial in profiles) for (newConfig in profiles.map {
            it.copy(bufferDurationMinutes = 30)
        } + initial.copy(bufferDurationMinutes = 35)) {
            if (initial == newConfig) continue
            val ring = RingBuffer(512 * 1024, initialConfig = initial)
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
    private class FakeWriter(private val onWrite: () -> Unit = {}) : StreamingAudioWriter {
        val events = mutableListOf<String>()
        override var totalBytesWritten = 0L
        override var isSessionFinished = false
        override var isSessionClosed = false
        override fun write(pcmData: ByteArray, offset: Int, length: Int) {
            events += "pcm:${pcmData[offset].toInt()}:${length}"
            totalBytesWritten += length
            onWrite()
        }
        override fun writeGap(gapDurationMillis: Long) { events += "gap:$gapDurationMillis" }
        override fun finish() { isSessionFinished = true }
        override fun close() { isSessionClosed = true }
    }

    private class FakeSink(private val failPrepare: Boolean = false,
        private val failAbort: Boolean = false,
        private val onPrepare: () -> Unit = {}) : StreamingExportSink {
        var finished = false
        override fun openStreaming(displayName: String, mimeType: String): StreamingExportTarget {
            assertEquals("audio/aac", mimeType)
            return object : StreamingExportTarget {
                override val uri: Uri get() = error("not used")
                override val fileDescriptor = FileDescriptor()
                override val outputStream = ByteArrayOutputStream()
                override fun prepare() { if (failPrepare) error("prepare failed"); onPrepare() }
                override fun abortAndDelete() { if (failAbort) error("cleanup failed") }
                override fun finish() { finished = true }
                override fun refinalizeMetadata() = Unit
                override fun close() = Unit
            }
        }
    }

    /** Oracle: a full manual ring survives microphone reads during a slow MediaStore open. */
    @Test fun fullManualMemorySwitchStartsAfterSlowOpenAtAllThreeProfiles() {
        val profiles = listOf(AudioConfig(16_000, 1), AudioConfig(32_000, 1),
            AudioConfig(44_100, 2))
        for (config in profiles) for (openMillis in listOf(30, 100, 500)) {
            val ring = RingBuffer(config.bytesPerSecond * 2, initialConfig = config)
            val writer = FakeWriter()
            lateinit var coordinator: MemoryFormatSwitchCoordinator
            val sink = FakeSink(onPrepare = {
                // Advance real capture during the simulated open; no wall-clock sleep or retry.
                val frames = config.sampleRateHz * openMillis / 1_000
                val bytes = ByteArray(frames * config.bytesPerFrame) { 2 }
                assertTrue(coordinator.routeFrame(coordinator.beginRead(), bytes, 0, bytes.size,
                    2_000_000_000L, (2_000 + openMillis) * 1_000_000L) is
                    MemoryFormatSwitchCoordinator.FrameResult.Routed)
            })
            val old = PcmMemorySession(MemoryFormatSwitchCoordinator.MemoryProfile(
                SaveAudioFormat.AAC, config), ring, sink,
                writerFactory = { _, _ -> writer })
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
            coordinator = MemoryFormatSwitchCoordinator(old,
                MemoryFormatSwitchCoordinator.SessionFactory { next },
                MemoryFormatSwitchCoordinator.InputTransitionFactory { _, _ ->
                    MemoryFormatSwitchCoordinator.PreparedInput(false) }, {})
            val initial = ByteArray(config.bytesPerSecond * 2) { 1 }
            assertTrue(coordinator.routeFrame(coordinator.beginRead(), initial, 0, initial.size,
                0L, 2_000_000_000L) is MemoryFormatSwitchCoordinator.FrameResult.Routed)
            val result = coordinator.switchTo(nextProfile, "full_${openMillis}.aac")
            assertTrue("${config.sampleRateHz} Hz, ${config.channelCount} ch, $openMillis ms: $result",
                result is MemoryFormatSwitchCoordinator.SwitchResult.Switched)
            assertEquals(config.bytesPerSecond.toLong() * openMillis / 1_000,
                old.lastSwitchLostBytes)
            assertTrue("old audio saved", writer.totalBytesWritten > 0L)
        }
    }

    /** Oracle: a second lap mid-drain advances the timeline and records the actual missing PCM. */
    @Test fun fullManualMemorySwitchRecoversWhenWriterIsOvertakenMidDrain() {
        val config = AudioConfig(16_000, 1)
        val ring = RingBuffer(config.bytesPerSecond * 4, initialConfig = config)
        lateinit var coordinator: MemoryFormatSwitchCoordinator
        var injected = false
        val writer = FakeWriter(onWrite = {
            if (!injected) {
                injected = true
                val later = ByteArray(config.bytesPerSecond * 3) { 2 }
                assertTrue(coordinator.routeFrame(coordinator.beginRead(), later, 0, later.size,
                    4_000_000_000L, 7_000_000_000L) is
                    MemoryFormatSwitchCoordinator.FrameResult.Routed)
            }
        })
        val old = PcmMemorySession(MemoryFormatSwitchCoordinator.MemoryProfile(
            SaveAudioFormat.AAC, config), ring, FakeSink(), writerFactory = { _, _ -> writer })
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
        coordinator = MemoryFormatSwitchCoordinator(old,
            MemoryFormatSwitchCoordinator.SessionFactory { next },
            MemoryFormatSwitchCoordinator.InputTransitionFactory { _, _ ->
                MemoryFormatSwitchCoordinator.PreparedInput(false) }, {})
        val initial = ByteArray(config.bytesPerSecond * 4) { 1 }
        assertTrue(coordinator.routeFrame(coordinator.beginRead(), initial, 0, initial.size,
            0L, 4_000_000_000L) is MemoryFormatSwitchCoordinator.FrameResult.Routed)
        assertEquals(MemoryFormatSwitchCoordinator.SwitchResult.Switched(7L * 48_000L, true),
            coordinator.switchTo(nextProfile, "mid_drain.aac"))
        assertEquals(3L * config.bytesPerSecond - 64L * 1024L, old.lastSwitchLostBytes)
        assertEquals(7L * config.bytesPerSecond - old.lastSwitchLostBytes,
            writer.totalBytesWritten)
    }

    /** Oracle: a 60+ second encode may still retry at the head for its own 30-second window. */
    @Test fun longHighFidelitySaveStartsCatchUpDeadlineOnlyAtLiveHead() {
        val config = AudioConfig(44_100, 2)
        val bytes = config.bytesPerSecond * 60
        val ring = RingBuffer(bytes, initialConfig = config)
        var clockNanos = 0L
        val writer = FakeWriter(onWrite = {
            clockNanos += java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(500)
        })
        val session = PcmMemorySession(MemoryFormatSwitchCoordinator.MemoryProfile(
            SaveAudioFormat.AAC, config), ring, FakeSink(),
            writerFactory = { _, _ -> writer }, nanoTime = { clockNanos })
        assertEquals(MemoryFormatSwitchCoordinator.OfferResult.ACCEPTED,
            session.offerFrame(ByteArray(bytes) { 1 }, 0, bytes, 1L))
        var headChecks = 0
        val result = session.saveCatchingUp("long_high_fidelity.aac", { false }) { copied ->
            assertEquals(60L * 48_000L, copied)
            if (++headChecks == 1) null else {
                session.sealAt(copied)
                copied
            }
        }
        assertEquals(MemoryFormatSwitchCoordinator.SaveResult.Saved, result)
        assertEquals(2, headChecks)
        assertTrue("simulated encode exceeded 60 seconds",
            clockNanos > java.util.concurrent.TimeUnit.SECONDS.toNanos(60))
        assertEquals(bytes.toLong(), writer.totalBytesWritten)
    }

    /** Oracle: repeated laps fail before the turn, leaving the original memory writable. */
    @Test fun repeatedlyOvertakenSaverStopsAndPreservesOriginalMemory() {
        val config = AudioConfig(16_000, 1)
        val ring = RingBuffer(config.bytesPerSecond * 4, initialConfig = config)
        lateinit var session: PcmMemorySession
        var injected = 0
        val writer = FakeWriter(onWrite = {
            if (injected++ < 3) {
                val capture = ByteArray(config.bytesPerSecond * 3) { 2 }
                assertEquals(MemoryFormatSwitchCoordinator.OfferResult.ACCEPTED,
                    session.offerFrame(capture, 0, capture.size, injected.toLong()))
            }
        })
        session = PcmMemorySession(MemoryFormatSwitchCoordinator.MemoryProfile(
            SaveAudioFormat.AAC, config), ring, FakeSink(),
            writerFactory = { _, _ -> writer })
        val initial = ByteArray(config.bytesPerSecond * 4) { 1 }
        assertEquals(MemoryFormatSwitchCoordinator.OfferResult.ACCEPTED,
            session.offerFrame(initial, 0, initial.size, 0L))
        assertEquals(MemoryFormatSwitchCoordinator.SaveResult.Failed(
            MemoryFormatSwitchCoordinator.SaveFailure.TIMEOUT),
            session.saveCatchingUp("overrun.aac", { false }) { null })
        assertTrue("all three laps were counted", session.lastSwitchLostBytes > 0L)
        assertEquals(MemoryFormatSwitchCoordinator.OfferResult.ACCEPTED,
            session.offerFrame(ByteArray(3_200), 0, 3_200, 4L))
        assertTrue("original memory remains readable", ring.bufferedBytes() > 0L)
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
