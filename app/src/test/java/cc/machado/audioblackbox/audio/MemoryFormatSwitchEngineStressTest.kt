package cc.machado.audioblackbox.audio

import android.media.AudioRecord
import android.net.Uri
import cc.machado.audioblackbox.BuildConfig
import cc.machado.audioblackbox.export.StreamingAudioWriter
import cc.machado.audioblackbox.export.StreamingExportSink
import cc.machado.audioblackbox.export.StreamingExportTarget
import cc.machado.audioblackbox.service.RecorderService
import cc.machado.audioblackbox.settings.SaveAudioFormat
import java.io.ByteArrayOutputStream
import java.io.FileDescriptor
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

class MemoryFormatSwitchEngineStressTest {
    /** Oracle: the second quality turn waits for the first microphone handoff before sealing. */
    @Test fun twoImmediateOpusQualityTurnsKeepTheNewMemoryAcceptingCapture() {
        assumeTrue(BuildConfig.IS_TEST_VERSION)
        val voice = AudioConfig(16_000, 1)
        val stereo = AudioConfig(44_100, 2)
        val microphones = mutableListOf<ScriptedMic>()
        val sessions = mutableListOf<ShortSession>()
        lateinit var coordinator: MemoryFormatSwitchCoordinator
        val engine = AudioCaptureEngine(config = voice,
            captureNanoTime = { System.nanoTime() }, minBufferSizeProvider = { 8_192 },
            audioRecordFactory = { config, _ ->
                ScriptedMic(config).also { synchronized(microphones) { microphones += it } }.record
            }, captureFailureLogger = { _, failure -> throw AssertionError(failure) })
        engine.installPcmCoordinatorFactory { ring ->
            val initial = PcmMemorySession(MemoryFormatSwitchCoordinator.MemoryProfile(
                SaveAudioFormat.AAC, voice), ring, Sink())
            MemoryFormatSwitchCoordinator(initial,
                MemoryFormatSwitchCoordinator.SessionFactory { profile ->
                    ShortSession(profile).also(sessions::add)
                }, MemoryFormatSwitchCoordinator.InputTransitionFactory { from, to ->
                    engine.prepareMemoryInputTransition(from.config, to.config)
                }, {}).also { coordinator = it }
        }
        val pool = Executors.newSingleThreadExecutor()
        engine.start()
        try {
            await("first microphone") { synchronized(microphones) { microphones.size == 1 } }
            val first = MemoryFormatSwitchCoordinator.MemoryProfile(SaveAudioFormat.OPUS, stereo)
            val second = MemoryFormatSwitchCoordinator.MemoryProfile(SaveAudioFormat.OPUS, voice)
            assertTrue(coordinator.switchTo(first, "short_aac.aac") is
                MemoryFormatSwitchCoordinator.SwitchResult.Switched)
            await("staged stereo microphone") { synchronized(microphones) { microphones.size == 2 } }
            val secondTurn = pool.submit<MemoryFormatSwitchCoordinator.SwitchResult> {
                coordinator.switchTo(second, "short_ogg.ogg")
            }
            // The first AudioRecord.read is deliberately blocked. Releasing it lets capture
            // finish the staged stereo handoff; only then may the second turn seal that session.
            synchronized(microphones) { microphones[0] }.wake()
            assertTrue("second turn must not seal a session with a pending microphone",
                secondTurn.get(5, TimeUnit.SECONDS) is
                    MemoryFormatSwitchCoordinator.SwitchResult.Switched)
            val stereoMic = synchronized(microphones) { microphones[1] }
            stereoMic.wake()
            val finalMic = synchronized(microphones) { microphones[2] }
            finalMic.send(3_584)
            await("new Opus memory accepts audio") { sessions.last().accepted.get() > 0 }
            assertEquals(second, coordinator.profile)
        } finally {
            synchronized(microphones) { microphones.forEach(ScriptedMic::close) }
            coordinator.requestStop()
            engine.stop()
            pool.shutdownNow()
        }
    }

    private class ShortSession(override val profile: MemoryFormatSwitchCoordinator.MemoryProfile) :
        MemoryFormatSwitchCoordinator.MemorySession {
        val accepted = AtomicInteger()
        @Volatile private var sealed = false
        override val retainedSamples48k = 0L
        override fun offerFrame(pcm: ByteArray, offset: Int, length: Int, captureEndNanos: Long) =
            if (sealed) MemoryFormatSwitchCoordinator.OfferResult.REFUSED else {
                accepted.incrementAndGet()
                MemoryFormatSwitchCoordinator.OfferResult.ACCEPTED
            }
        override fun offerGap(durationSamples48k: Long,
            reason: MemoryFormatSwitchCoordinator.GapReason) = !sealed
        override fun sealAt(captureEndSample48k: Long): Boolean { sealed = true; return true }
        override fun saveCatchingUp(displayName: String, sourceDrained: () -> Boolean,
            freezeWhenCaughtUp: (Long) -> Long?) = MemoryFormatSwitchCoordinator.SaveResult.Saved
        override fun isDrained() = sealed
        override fun close() { sealed = true }
        override fun discard() = true
    }

    private class ScriptedMic(val config: AudioConfig) {
        val record = mock<AudioRecord>()
        private val queue = LinkedBlockingQueue<ByteArray>()
        private val closed = AtomicBoolean(false)
        val reads = AtomicInteger(0)
        private var nextFrame = 0L
        init {
            whenever(record.state).thenReturn(AudioRecord.STATE_INITIALIZED)
            whenever(record.recordingState).thenReturn(AudioRecord.RECORDSTATE_RECORDING)
            whenever(record.read(any<ByteArray>(), any(), any())).thenAnswer { call ->
                if (closed.get()) return@thenAnswer 0
                val pcm = queue.take()
                if (closed.get()) return@thenAnswer 0
                val dst = call.getArgument<ByteArray>(0)
                check(pcm.size <= call.getArgument<Int>(2))
                pcm.copyInto(dst)
                reads.incrementAndGet()
                pcm.size
            }
        }
        fun send(bytes: Int): Int {
            val length = bytes / config.bytesPerFrame * config.bytesPerFrame
            val frames = length / config.bytesPerFrame
            val pcm = ByteArray(length)
            for (i in 0 until frames) {
                val sample = (sin(2.0 * PI * 440.0 * (nextFrame + i) / config.sampleRateHz) *
                    15_000.0).toInt()
                for (channel in 0 until config.channelCount) {
                    val p = (i * config.channelCount + channel) * 2
                    pcm[p] = sample.toByte()
                    pcm[p + 1] = (sample shr 8).toByte()
                }
            }
            nextFrame += frames
            queue.put(pcm)
            return length
        }
        fun wake() { queue.put(ByteArray(0)) }
        fun close() { closed.set(true); wake() }
    }

    private class Sink : StreamingExportSink {
        override fun openStreaming(displayName: String, mimeType: String) = object : StreamingExportTarget {
            override val uri: Uri get() = error("not used")
            override val fileDescriptor = FileDescriptor()
            override val outputStream: OutputStream = ByteArrayOutputStream()
            override fun prepare() = Unit
            override fun finish() = Unit
            override fun refinalizeMetadata() = Unit
            override fun abortAndDelete() = Unit
            override fun close() = Unit
        }
    }

    private fun await(description: String, predicate: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!predicate()) {
            if (System.nanoTime() >= deadline) error("Timed out waiting for $description")
            Thread.onSpinWait()
        }
    }

    /**
     * Seed 0x311208 drives 200 irregular three-block sequences through the real engine. The
     * blocked save leaves capture running while RecorderService must refuse an AAC quality edit.
     */
    @Test fun seededEngineCaptureKeepsToneAndRejectsAnEditDuringBlockedSave() {
        assumeTrue(BuildConfig.IS_TEST_VERSION)
        val seed = 0x311208
        val random = Random(seed)
        val voice = AudioConfig(16_000, 1, bufferDurationMinutes = 5)
        val stereo = AudioConfig(44_100, 2, bufferDurationMinutes = 5)
        val sink = Sink()
        val microphones = mutableListOf<ScriptedMic>()
        val clockMillis = AtomicLong(1_000_000L)
        val clockNanos = AtomicLong(1_000_000_000L)
        lateinit var engine: AudioCaptureEngine
        lateinit var coordinator: MemoryFormatSwitchCoordinator
        lateinit var old: PcmMemorySession
        lateinit var opus: OpusMemorySession
        val oldPcm = ByteArrayOutputStream()
        val opusPcm = ByteArrayOutputStream()
        val enteredSave = CountDownLatch(1)
        val finishSave = CountDownLatch(1)
        val saved = AtomicBoolean(false)
        val writer = object : StreamingAudioWriter {
            override var totalBytesWritten = 0L
            override var isSessionFinished = false
            override var isSessionClosed = false
            override fun write(pcmData: ByteArray, offset: Int, length: Int) {
                if (totalBytesWritten == 0L) {
                    enteredSave.countDown()
                    assertTrue("blocked save was not released", finishSave.await(15, TimeUnit.SECONDS))
                }
                oldPcm.write(pcmData, offset, length)
                totalBytesWritten += length
            }
            override fun writeGap(gapDurationMillis: Long) = Unit
            override fun finish() { isSessionFinished = true; saved.set(true) }
            override fun close() { isSessionClosed = true }
        }
        engine = AudioCaptureEngine(config = voice, clock = clockMillis::get,
            captureNanoTime = { clockNanos.getAndAdd(20_000_000L) },
            minBufferSizeProvider = { 8_192 },
            audioRecordFactory = { config, _ ->
                ScriptedMic(config).also { synchronized(microphones) { microphones += it } }.record
            }, captureFailureLogger = { _, failure -> throw AssertionError(failure) })
        engine.installPcmCoordinatorFactory { ring ->
            old = PcmMemorySession(MemoryFormatSwitchCoordinator.MemoryProfile(
                SaveAudioFormat.AAC, voice), ring, sink,
                writerFactory = { _, _ -> writer })
            coordinator = MemoryFormatSwitchCoordinator(old,
                MemoryFormatSwitchCoordinator.SessionFactory { profile ->
                    OpusMemorySession(profile, sink, totalCeilingBytes = 32L * 1024 * 1024,
                        workerNanoTime = System::nanoTime,
                        codecFactory = { config -> object : OpusCodecSession {
                            override val outputChannels = config.channelCount
                            override val preSkipSamples48k = 0
                            private var pending = 0L
                            override fun feed(pcm: ByteArray, offset: Int, length: Int,
                                packet: (ByteArray) -> Unit) {
                                opusPcm.write(pcm, offset, length)
                                pending += length.toLong() / config.bytesPerFrame * 48_000L /
                                    config.sampleRateHz
                                while (pending >= 960L) {
                                    packet(byteArrayOf(0xf8.toByte(), 1, 2))
                                    pending -= 960L
                                }
                            }
                            override fun poll(packet: (ByteArray) -> Unit) = Unit
                            override fun finish(packet: (ByteArray) -> Unit) = Unit
                            override fun close() = Unit
                        } },
                    ).also { opus = it; it.bridgeRing; it.start() }
                },
                MemoryFormatSwitchCoordinator.InputTransitionFactory { from, to ->
                    engine.prepareMemoryInputTransition(from.config, to.config)
                }, {})
            coordinator
        }
        engine.start()
        val pool = Executors.newSingleThreadExecutor()
        fun mic(): ScriptedMic = synchronized(microphones) { microphones.last() }
        fun send(microphone: ScriptedMic, bytes: Int): Int {
            val before = old.ring.writeCursor()
            val length = microphone.send(bytes)
            await("$length PCM bytes entering the real engine") {
                old.ring.writeCursor() >= before + length
            }
            return length
        }
        try {
            await("engine Recording") { engine.state.value is CaptureState.Recording }
            var expectedAudioSeconds = 0.0
            repeat(200) { sequence ->
                if (sequence == 40) {
                    val minuteOnly = voice.copy(bufferDurationMinutes = 10)
                    assertEquals(SwitchConfigResult.Applied, engine.switchConfig(minuteOnly))
                    mic().wake()
                    await("minute change") { coordinator.profile.config == minuteOnly }
                }
                if (sequence == 42) {
                    assertEquals(SwitchConfigResult.Applied, engine.switchConfig(voice))
                    mic().wake()
                    await("minute reset") { coordinator.profile.config == voice }
                }
                if (sequence == 65 || sequence == 130) {
                    val next = if (sequence == 65) stereo else voice
                    val previous = mic()
                    assertEquals(SwitchConfigResult.Applied, engine.switchConfig(next))
                    previous.wake()
                    await("microphone swap to ${next.sampleRateHz}") {
                        coordinator.profile.config == next && mic().config == next
                    }
                }
                if (sequence == 100) {
                    engine.pause()
                    val microphone = mic()
                    val readsBefore = microphone.reads.get()
                    repeat(3) { microphone.send(3_584) }
                    await("paused reads") { microphone.reads.get() >= readsBefore + 3 }
                    clockMillis.addAndGet(100L)
                    engine.resume()
                }
                if (sequence == 150) {
                    // Keep the random tail longer than this window so the switch runs with
                    // a genuinely saturated manual PCM memory.
                    assertEquals(ResizeOutcome.Applied,
                        old.ring.resize(voice.bytesPerSecond * 2))
                }
                repeat(3) { block ->
                    val microphone = mic()
                    val bytes = if (random.nextBoolean()) 3_584 else 7_168
                    val length = send(microphone, bytes)
                    expectedAudioSeconds += length.toDouble() / microphone.config.bytesPerSecond
                    assertTrue("seed=$seed sequence=$sequence block=$block capture stopped",
                        engine.state.value is CaptureState.Recording)
                }
            }
            val pcmFramesBeforeSave = coordinator.capturedSamples48k
            val retainedAtSaveSeconds = old.ring.bufferedDurationMillis() / 1_000.0
            assertTrue("manual memory must be full before Save and switch",
                retainedAtSaveSeconds in 1.99..2.01)
            assertTrue("captured duration", abs(pcmFramesBeforeSave / 48_000.0 -
                expectedAudioSeconds - 0.1) < 0.002)
            fun field(name: String) = RecorderService::class.java.getDeclaredField(name).apply {
                isAccessible = true
            }
            val engineField = field("_engine")
            val coordinatorField = field("_memoryCoordinator")
            val gate = field("memoryTransitionLock").get(null) as java.util.concurrent.locks.ReentrantLock
            val priorEngine = engineField.get(null)
            val priorCoordinator = coordinatorField.get(null)
            engineField.set(null, engine)
            coordinatorField.set(null, coordinator)
            try {
                val target = MemoryFormatSwitchCoordinator.MemoryProfile(SaveAudioFormat.OPUS, voice)
                val switch = pool.submit<MemoryFormatSwitchCoordinator.SwitchResult> {
                    gate.lock()
                    try { coordinator.switchTo(target, "stress_old.aac") }
                    finally { gate.unlock() }
                }
                assertTrue("save did not reach its writer", enteredSave.await(15, TimeUnit.SECONDS))
                val duringSaveBytes = send(mic(), 3_584)
                expectedAudioSeconds += duringSaveBytes.toDouble() / voice.bytesPerSecond
                val expectedBoundary = coordinator.capturedSamples48k
                assertFalse("AAC quality edit must be refused while the save is blocked",
                    RecorderService.switchSettings(newBufferDurationMinutes = 5,
                        newPreset = QualityPreset.HIGH_FIDELITY))
                assertEquals(voice, engine.activeConfig)
                finishSave.countDown()
                assertEquals(MemoryFormatSwitchCoordinator.SwitchResult.Switched(
                    expectedBoundary, true), switch.get(15, TimeUnit.SECONDS))
                assertTrue(saved.get())
                engine.adoptMemorySessionRing()
                assertEquals(target, coordinator.profile)
                assertEquals(voice, engine.activeConfig)
                val file = oldPcm.toByteArray()
                assertTrue("AAC PCM file is empty", file.size > 20_000)
                assertTrue("AAC file duration from the full manual window", abs(
                    file.size.toDouble() / voice.bytesPerSecond - retainedAtSaveSeconds -
                        duringSaveBytes.toDouble() / voice.bytesPerSecond) < 0.05)
                assertEquals(440.0, GoertzelDetector.dominantFrequency(file,
                    listOf(80.0, 440.0, 1_213.0), voice.sampleRateHz), 0.0)
                mic().send(7_168)
                await("Opus session accepting microphone frames") {
                    coordinator.capturedSamples48k > 0 && opus.store.endSample48k > 0
                }
                assertTrue("real Opus worker received PCM", opusPcm.size() > 0)
                assertTrue("real Opus store has packets", opus.store.nextPacketSequence > 0)
                val savedOpus = opus.saveCurrent("blackbox_stress_saved.ogg")
                assertTrue("random sequence must reach regular Save: $savedOpus",
                    savedOpus is cc.machado.audioblackbox.export.OpusMemorySave.Result.Saved)
                val packetsBeforeLive = opus.store.nextPacketSequence
                mic().send(if (random.nextBoolean()) 3_584 else 7_168)
                await("post-Save Opus packet") {
                    opus.store.nextPacketSequence > packetsBeforeLive
                }
                val live = OpusForwardRecordingEngine(opus, sink,
                    captureState = { engine.state.value })
                assertTrue("random sequence must start Live",
                    live.start("blackbox_stress_live.ogg") is
                        cc.machado.audioblackbox.export.ForwardRecordingState.Recording)
                mic().send(if (random.nextBoolean()) 3_584 else 7_168)
                val enteredStop = CountDownLatch(1)
                val stoppingLive = pool.submit<cc.machado.audioblackbox.export.ForwardRecordingState> {
                    enteredStop.countDown()
                    live.stop()
                }
                assertTrue(enteredStop.await(5, TimeUnit.SECONDS))
                val liveMic = mic()
                var reads = liveMic.reads.get()
                val stopDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
                var sentDuringStop = 0
                while (!stoppingLive.isDone && System.nanoTime() < stopDeadline) {
                    liveMic.send(if (random.nextBoolean()) 3_584 else 7_168)
                    sentDuringStop++
                    await("microphone block during Live stop") {
                        liveMic.reads.get() > reads || stoppingLive.isDone
                    }
                    reads = liveMic.reads.get()
                }
                assertTrue("Live Stop stalled while microphone was fed ($sentDuringStop blocks)",
                    stoppingLive.isDone)
                val liveResult = stoppingLive.get(15, TimeUnit.SECONDS)
                assertTrue("random sequence must finish Live: $liveResult",
                    liveResult is cc.machado.audioblackbox.export.ForwardRecordingState.Success)
            } finally {
                finishSave.countDown()
                coordinatorField.set(null, priorCoordinator)
                engineField.set(null, priorEngine)
            }
        } finally {
            synchronized(microphones) { microphones.forEach(ScriptedMic::close) }
            coordinator.requestStop()
            engine.stop()
            coordinator.discardAll()
            pool.shutdownNow()
        }
        assertTrue("Stop must finish the real engine", engine.state.value is CaptureState.Idle)
    }
}
