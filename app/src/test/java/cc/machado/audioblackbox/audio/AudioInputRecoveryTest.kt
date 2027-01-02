package cc.machado.audioblackbox.audio

import android.media.AudioRecord
import android.media.AudioDeviceInfo
import cc.machado.audioblackbox.BuildConfig
import cc.machado.audioblackbox.settings.SaveAudioFormat
import cc.machado.audioblackbox.export.StreamingExportSink
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import cc.machado.audioblackbox.service.applyServiceSilencingDecision
import cc.machado.audioblackbox.service.decideServiceSilencing
import cc.machado.audioblackbox.service.SilencingDecision
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** A fake recorder drives the real capture loop and ring; no Android audio backend is needed. */
class AudioInputRecoveryTest {
    /** Recovery is compiled out of the final version, whose dispatch runs this suite too. */
    @Before fun onlyInTheTestVersion() = assumeTrue(BuildConfig.IS_TEST_VERSION)

    private val cfg = AudioConfig(sampleRateHz = 16_000, channelCount = 1,
        bufferDurationMinutes = 1)

    private fun recorder(read: (ByteArray) -> Int): AudioRecord = mock<AudioRecord>().also { r ->
        whenever(r.state).thenReturn(AudioRecord.STATE_INITIALIZED)
        whenever(r.recordingState).thenReturn(AudioRecord.RECORDSTATE_RECORDING)
        whenever(r.read(any<ByteArray>(), any(), any())).thenAnswer { call ->
            read(call.getArgument(0))
        }
    }

    private fun engine(factory: (AudioConfig, Int) -> AudioRecord,
                       reports: MutableList<AudioInputRecoveryReport> = mutableListOf(),
                       stallMillis: Long = 1_500,
                       zeroMillis: Long = 1_000,
                       retryMillis: (Int) -> Long = { 50L },
                       elapsedNanos: () -> Long = System::nanoTime): AudioCaptureEngine = AudioCaptureEngine(
        config = cfg, audioRecordFactory = factory, minBufferSizeProvider = { 4_096 },
        recoveryEnabled = true, recoveryAllowed = { true },
        recoveryLogger = { synchronized(reports) { reports += it } },
        readStallTimeoutMillis = stallMillis,
        zeroReadTimeoutMillis = zeroMillis,
        retryDelayMillis = retryMillis,
        elapsedRealtimeNanos = elapsedNanos,
        captureNanoTime = System::nanoTime,
    )

    private fun await(message: String, condition: () -> Boolean) {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition() && System.nanoTime() < until) Thread.yield()
        assertTrue(message, condition())
    }
    /** Observe the state transition itself; PCM bytes can be committed before Recording is set. */
    private fun awaitRecording(engine: AudioCaptureEngine) = runBlocking {
        withTimeout(5_000) { engine.state.first { it is CaptureState.Recording } }
    }

    @Test fun negativeReadsReopenWithoutChangingTheSessionOrPriorBytes() {
        assertTrue(BuildConfig.IS_TEST_VERSION)
        for (code in listOf(AudioRecord.ERROR_DEAD_OBJECT, AudioRecord.ERROR_INVALID_OPERATION,
            AudioRecord.ERROR_BAD_VALUE)) {
            val before = byteArrayOf(1, 2, 3, 4)
            val after = byteArrayOf(5, 6, 7, 8)
            val firstReads = AtomicInteger()
            val secondReads = AtomicInteger()
            val first = recorder { dest -> when (firstReads.getAndIncrement()) {
                0 -> { before.copyInto(dest); before.size }
                else -> code
            } }
            val second = recorder { dest -> if (secondReads.getAndIncrement() == 0) {
                after.copyInto(dest); after.size
            } else 0 }
            val opens = AtomicInteger()
            val reports = mutableListOf<AudioInputRecoveryReport>()
            val engine = engine({ _, _ -> if (opens.getAndIncrement() == 0) first else second }, reports)
            try {
                engine.start()
                await("recovered bytes after read error $code") {
                    engine.snapshot(60_000)?.data?.size == before.size + after.size
                }
                assertArrayEquals(before + after, engine.snapshot(60_000)!!.data)
                awaitRecording(engine)
                assertEquals(2, opens.get())
                await("one report of the real gap") { synchronized(reports) { reports.size == 1 } }
                assertTrue(reports.single().resumed)
                assertTrue(reports.single().durationMillis >= 0)
            } finally { engine.stop() }
        }
    }

    @Test fun longOutageKeepsTryingAndReturnsWithEarlierBytesAndATimelineGap() {
        for (missingMillis in listOf(3_000L, 60_000L, 600_000L)) {
            val elapsed = AtomicLong(1_000_000_000L)
            val until = elapsed.get() + TimeUnit.MILLISECONDS.toNanos(missingMillis)
            val before = byteArrayOf(9, 8, 7, 6)
            val after = byteArrayOf(5, 4, 3, 2)
            val reads = AtomicInteger()
            val first = recorder { dest -> if (reads.getAndIncrement() == 0) {
                before.copyInto(dest); before.size
            } else AudioRecord.ERROR_DEAD_OBJECT }
            val laterReads = AtomicInteger()
            val restored = recorder { dest -> if (laterReads.getAndIncrement() == 0) {
                after.copyInto(dest); after.size
            } else 0 }
            val opens = AtomicInteger()
            val reports = mutableListOf<AudioInputRecoveryReport>()
            val delays = mutableListOf<Long>()
            val engine = engine({ _, _ -> if (opens.getAndIncrement() == 0) first else {
                if (elapsed.get() < until) throw IllegalStateException("mic unavailable")
                restored
            } }, reports, retryMillis = { attempt ->
                val delay = if (attempt <= 5)
                    longArrayOf(0L, 50L, 100L, 200L, 400L)[attempt - 1]
                else (2_000L + (attempt - 6).coerceAtMost(3) * 1_000L)
                synchronized(delays) { delays += delay }
                elapsed.addAndGet(TimeUnit.MILLISECONDS.toNanos(delay))
                0L
            }, elapsedNanos = elapsed::get)
            try {
                engine.start()
                await("input returned after $missingMillis ms") {
                    engine.snapshot(60_000)?.data?.size == 8
                }
                assertArrayEquals(before + after, engine.snapshot(60_000)!!.data)
                awaitRecording(engine)
                assertTrue("long outage must use slow retries", opens.get() > 6)
                assertTrue(synchronized(delays) { delays.any { it >= 2_000L } })
                assertTrue(engine.gaps.value.any { it.durationMillis >= missingMillis })
                await("gap logged") { synchronized(reports) { reports.size == 1 } }
                assertTrue(reports.single().durationMillis >= missingMillis)
            } finally {
                engine.stop()
                assertNull(engine.snapshot(60_000))
            }
        }
    }

    @Test fun firstOpenFailureRetriesAndLaterReceivesRealPcm() {
        val bytes = byteArrayOf(3, 4, 5, 6)
        val reads = AtomicInteger()
        val working = recorder { dest -> if (reads.getAndIncrement() == 0) {
            bytes.copyInto(dest); bytes.size
        } else 0 }
        val opens = AtomicInteger()
        val engine = engine({ _, _ -> if (opens.getAndIncrement() == 0)
            throw IllegalStateException("first open failed") else working })
        try {
            engine.start()
            await("first open recovered") { engine.snapshot(60_000)?.data?.size == bytes.size }
            assertArrayEquals(bytes, engine.snapshot(60_000)!!.data)
            assertEquals(2, opens.get())
            awaitRecording(engine)
        } finally { engine.stop() }
    }

    @Test fun deviceRemovalRequestsReplacementOnTheCaptureThread() {
        val first = recorder { 0 }
        val secondBytes = byteArrayOf(7, 7, 7, 7)
        val reads = AtomicInteger()
        val second = recorder { dest -> if (reads.getAndIncrement() == 0) {
            secondBytes.copyInto(dest); secondBytes.size
        } else 0 }
        val opens = AtomicInteger()
        val engine = engine({ _, _ -> if (opens.getAndIncrement() == 0) first else second })
        try {
            engine.start()
            engine.notifyInputRouteLost(15)
            await("removed route reopened") { engine.snapshot(60_000)?.data?.size == 4 }
            assertArrayEquals(secondBytes, engine.snapshot(60_000)!!.data)
            assertEquals(2, opens.get())
        } finally { engine.stop() }
    }

    @Test fun stalledReadIsStoppedAndCaptureResumesOnNewRecorder() {
        val entered = CountDownLatch(1)
        val unblocked = CountDownLatch(1)
        val stuck = recorder { entered.countDown(); unblocked.await(5, TimeUnit.SECONDS)
            AudioRecord.ERROR_INVALID_OPERATION }
        whenever(stuck.stop()).thenAnswer { unblocked.countDown(); Unit }
        val bytes = byteArrayOf(2, 2, 2, 2)
        val reads = AtomicInteger()
        val working = recorder { dest -> if (reads.getAndIncrement() == 0) {
            bytes.copyInto(dest); bytes.size
        } else 0 }
        val opens = AtomicInteger()
        val engine = engine({ _, _ -> if (opens.getAndIncrement() == 0) stuck else working },
            stallMillis = 50)
        try {
            engine.start()
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            await("watchdog released blocked read") { unblocked.count == 0L }
            await("stalled route replaced") { engine.snapshot(60_000)?.data?.size == 4 }
            assertArrayEquals(bytes, engine.snapshot(60_000)!!.data)
        } finally { engine.stop() }
    }
    @Test fun repeatedZeroLengthReadsRecoverButSilentPcmDoesNot() {
        val silentPcm = byteArrayOf(0, 0, 0, 0)
        val silentReads = AtomicInteger()
        val first = recorder { dest -> if (silentReads.getAndIncrement() == 0) {
            silentPcm.copyInto(dest); silentPcm.size
        } else 0 }
        val after = byteArrayOf(1, 0, 1, 0)
        val recoveredReads = AtomicInteger()
        val second = recorder { dest -> if (recoveredReads.getAndIncrement() == 0) {
            after.copyInto(dest); after.size
        } else 0 }
        val opens = AtomicInteger()
        val reports = mutableListOf<AudioInputRecoveryReport>()
        val engine = engine({ _, _ -> if (opens.getAndIncrement() == 0) first else second },
            reports, zeroMillis = 50)
        try {
            engine.start()
            await("zero-length read timeout recovers") {
                engine.snapshot(60_000)?.data?.size == 8
            }
            assertArrayEquals(silentPcm + after, engine.snapshot(60_000)!!.data)
            assertEquals("actual silence must remain PCM, not trigger an immediate retry", 2,
                opens.get())
            await("zero-read gap reported") { synchronized(reports) { reports.size == 1 } }
            assertEquals("zero_reads", reports.single().reason)
        } finally { engine.stop() }
    }

    @Test fun stopInterruptsRecoveryBackoffBeforeTheNextAttempt() {
        val attempted = CountDownLatch(1)
        val first = recorder { AudioRecord.ERROR_DEAD_OBJECT }
        val opens = AtomicInteger()
        val engine = engine({ _, _ -> if (opens.getAndIncrement() == 0) first else {
            attempted.countDown()
            throw IllegalStateException("device still absent")
        } }, retryMillis = { 5_000L })
        engine.start()
        assertTrue(attempted.await(5, TimeUnit.SECONDS))
        val started = System.nanoTime()
        engine.stop()
        assertTrue("stop must wake recovery backoff", System.nanoTime() - started <
            TimeUnit.SECONDS.toNanos(1))
        assertTrue(engine.state.value is CaptureState.Idle)
        assertEquals(2, opens.get())
    }

    @Test fun repeatedFallsKeepEveryEarlierPcmByteInOrder() {
        val blocks = listOf(byteArrayOf(1, 1, 1, 1), byteArrayOf(2, 2, 2, 2),
            byteArrayOf(3, 3, 3, 3))
        val recorders = blocks.mapIndexed { index, block ->
            val reads = AtomicInteger()
            recorder { dest -> if (reads.getAndIncrement() == 0) {
                block.copyInto(dest); block.size
            } else if (index < 2) AudioRecord.ERROR_DEAD_OBJECT else 0 }
        }
        val opens = AtomicInteger()
        val engine = engine({ _, _ -> recorders[opens.getAndIncrement()] })
        try {
            engine.start()
            await("all three recorders contributed to one ring") {
                engine.snapshot(60_000)?.data?.size == 12
            }
            assertArrayEquals(blocks[0] + blocks[1] + blocks[2],
                engine.snapshot(60_000)!!.data)
            assertEquals(3, opens.get())
            awaitRecording(engine)
        } finally { engine.stop() }
    }

    @Test fun saveAndLiveReadersCanDrainTheOldAudioWhileReplacementOpens() {
        val before = byteArrayOf(4, 3, 2, 1)
        val firstReads = AtomicInteger()
        val first = recorder { dest -> if (firstReads.getAndIncrement() == 0) {
            before.copyInto(dest); before.size
        } else AudioRecord.ERROR_DEAD_OBJECT }
        val enteringOpen = CountDownLatch(1)
        val releaseOpen = CountDownLatch(1)
        val second = recorder { 0 }
        val opens = AtomicInteger()
        val engine = engine({ _, _ -> if (opens.getAndIncrement() == 0) first else {
            enteringOpen.countDown()
            check(releaseOpen.await(5, TimeUnit.SECONDS))
            second
        } })
        try {
            engine.start()
            assertTrue(enteringOpen.await(5, TimeUnit.SECONDS))
            assertArrayEquals(before, engine.snapshot(60_000)!!.data) // Save seam
            val live = engine.readSince(0, 16) as ReadSinceResult.Data
            assertArrayEquals(before, live.bytes) // Live seam
            assertEquals(before.size.toLong(), live.nextCursor)
        } finally {
            releaseOpen.countDown()
            engine.stop()
        }
    }

    @Test fun qualityChangedDuringRecoveryOpensTheRequestedFormatBeforeMarkingIt() {
        val next = cfg.copy(sampleRateHz = 48_000)
        val oldBytes = byteArrayOf(1, 2, 3, 4)
        val newBytes = byteArrayOf(5, 6, 7, 8)
        val firstReads = AtomicInteger()
        val first = recorder { dest -> if (firstReads.getAndIncrement() == 0) {
            oldBytes.copyInto(dest); oldBytes.size
        } else AudioRecord.ERROR_DEAD_OBJECT }
        val enteredFailure = CountDownLatch(1)
        val finishFailure = CountDownLatch(1)
        val newReads = AtomicInteger()
        val nextRecord = recorder { dest -> if (newReads.getAndIncrement() == 0) {
            newBytes.copyInto(dest); newBytes.size
        } else 0 }
        val opens = AtomicInteger()
        val requested = mutableListOf<AudioConfig>()
        val engine = engine({ requestedConfig, _ ->
            synchronized(requested) { requested += requestedConfig }
            when (opens.getAndIncrement()) {
                0 -> first
                1 -> {
                    enteredFailure.countDown()
                    check(finishFailure.await(5, TimeUnit.SECONDS))
                    throw IllegalStateException("old format unavailable")
                }
                else -> nextRecord
            }
        })
        try {
            engine.start()
            assertTrue(enteredFailure.await(5, TimeUnit.SECONDS))
            assertTrue(engine.switchConfig(next) is SwitchConfigResult.Applied)
            finishFailure.countDown()
            await("new format resumed") { engine.snapshot(60_000)?.data?.size == 8 }
            assertArrayEquals(oldBytes + newBytes, engine.snapshot(60_000)!!.data)
            assertEquals(next, synchronized(requested) { requested.last() })
            assertEquals(listOf(cfg, next), engine.activeSegments()?.map { it.config })
        } finally {
            finishFailure.countDown()
            engine.stop()
        }
    }

    @Test fun opusMemoryKeepsTheSameSessionAndFrameStreamAcrossInputFall() {
        for (missingMillis in listOf(3_000L, 60_000L, 600_000L)) {
            val elapsed = AtomicLong(1_000_000_000L)
            val until = elapsed.get() + TimeUnit.MILLISECONDS.toNanos(missingMillis)
            val before = byteArrayOf(2, 0, 3, 0)
            val after = byteArrayOf(4, 0, 5, 0)
            val firstReads = AtomicInteger()
            val first = recorder { dest -> if (firstReads.getAndIncrement() == 0) {
                before.copyInto(dest); before.size
            } else AudioRecord.ERROR_DEAD_OBJECT }
            val laterReads = AtomicInteger()
            val second = recorder { dest -> if (laterReads.getAndIncrement() == 0) {
                after.copyInto(dest); after.size
            } else 0 }
            val session = mock<MemoryFormatSwitchCoordinator.MemorySession>()
            whenever(session.profile).thenReturn(MemoryFormatSwitchCoordinator.MemoryProfile(
                SaveAudioFormat.OPUS, cfg))
            whenever(session.offerGap(any(), any())).thenReturn(true)
            val frames = mutableListOf<ByteArray>()
            whenever(session.offerFrame(any<ByteArray>(), any(), any(), any())).thenAnswer { call ->
                val bytes = call.getArgument<ByteArray>(0)
                val offset = call.getArgument<Int>(1)
                val length = call.getArgument<Int>(2)
                synchronized(frames) { frames += bytes.copyOfRange(offset, offset + length) }
                MemoryFormatSwitchCoordinator.OfferResult.ACCEPTED
            }
            val coordinator = MemoryFormatSwitchCoordinator(session,
                MemoryFormatSwitchCoordinator.SessionFactory { error("must keep existing worker") },
                MemoryFormatSwitchCoordinator.InputTransitionFactory { _, _ ->
                    error("microphone recovery must not switch memory format")
                }, {})
            val opens = AtomicInteger()
            val engine = engine({ _, _ -> if (opens.getAndIncrement() == 0) first else {
                if (elapsed.get() < until) throw IllegalStateException("mic unavailable")
                second
            } }, retryMillis = { attempt ->
                val delay = if (attempt <= 5)
                    longArrayOf(0L, 50L, 100L, 200L, 400L)[attempt - 1]
                else (2_000L + (attempt - 6).coerceAtMost(3) * 1_000L)
                elapsed.addAndGet(TimeUnit.MILLISECONDS.toNanos(delay))
                0L
            }, elapsedNanos = elapsed::get)
            engine.installMemoryCoordinator(coordinator)
            try {
                engine.start(opusMemory = true)
                await("Opus resumed after $missingMillis ms") {
                    synchronized(frames) { frames.size == 2 }
                }
                assertArrayEquals(before + after,
                    synchronized(frames) { frames[0] + frames[1] })
                assertTrue(coordinator.activeSession === session)
                assertTrue(coordinator.totalInterruptionGapSamples48k >= missingMillis * 48L)
                assertTrue(opens.get() > 6)
            } finally { engine.stop() }
        }
    }

    @Test fun readFailureWhilePausedKeepsPriorAudioAndReopensOnlyAfterResume() {
        val before = byteArrayOf(1, 2, 3, 4)
        val after = byteArrayOf(5, 6, 7, 8)
        val secondReadEntered = CountDownLatch(1)
        val releaseSecondRead = CountDownLatch(1)
        val firstReads = AtomicInteger()
        val first = recorder { dest -> if (firstReads.getAndIncrement() == 0) {
            before.copyInto(dest); before.size
        } else {
            secondReadEntered.countDown()
            check(releaseSecondRead.await(5, TimeUnit.SECONDS))
            AudioRecord.ERROR_DEAD_OBJECT
        } }
        val secondReads = AtomicInteger()
        val second = recorder { dest -> if (secondReads.getAndIncrement() == 0) {
            after.copyInto(dest); after.size
        } else 0 }
        val opens = AtomicInteger()
        val engine = engine({ _, _ -> if (opens.getAndIncrement() == 0) first else second })
        try {
            engine.start()
            assertTrue(secondReadEntered.await(5, TimeUnit.SECONDS))
            engine.pause()
            releaseSecondRead.countDown()
            await("paused read did not erase the buffer") {
                engine.state.value is CaptureState.Paused &&
                    engine.snapshot(60_000)?.data?.contentEquals(before) == true
            }
            assertEquals(1, opens.get())
            await("paused recovery did not release microphone") { engine.audioSessionId == null }
            assertEquals(SilencingDecision.NOT_CAPTURING,
                decideServiceSilencing(CaptureState.Idle, null, emptyList()))
            assertEquals(SilencingDecision.RESUME,
                decideServiceSilencing(engine.state.value, engine.audioSessionId, emptyList()))
            applyServiceSilencingDecision(engine, emptyList())
            await("resume reopened microphone") { engine.snapshot(60_000)?.data?.size == 8 }
            assertArrayEquals(before + after, engine.snapshot(60_000)!!.data)
            awaitRecording(engine)
        } finally {
            releaseSecondRead.countDown()
            engine.stop()
        }
    }

    @Test fun oneFrameThenFailureDoesNotResetRetryBackoff() {
        val first = recorder { AudioRecord.ERROR_DEAD_OBJECT }
        val oneRead = AtomicInteger()
        val flaky = recorder { dest -> if (oneRead.getAndIncrement() == 0) {
            byteArrayOf(1, 2, 3, 4).copyInto(dest); 4
        } else AudioRecord.ERROR_DEAD_OBJECT }
        val steadyRead = AtomicInteger()
        val steady = recorder { dest -> if (steadyRead.getAndIncrement() == 0) {
            byteArrayOf(5, 6, 7, 8).copyInto(dest); 4
        } else 0 }
        val opens = AtomicInteger()
        val delays = mutableListOf<Int>()
        val engine = engine({ _, _ -> when (opens.getAndIncrement()) {
            0 -> first
            1 -> flaky
            else -> steady
        } }, retryMillis = { attempt -> synchronized(delays) { delays += attempt }; 0L })
        try {
            engine.start()
            await("second recovery resumed") { engine.snapshot(60_000)?.data?.size == 8 }
            assertEquals(listOf(2), synchronized(delays) { delays.toList() })
            assertEquals(3, opens.get())
        } finally { engine.stop() }
    }

    @Test fun newlyAttachedInputWakesSlowRetryImmediately() {
        val first = recorder { AudioRecord.ERROR_DEAD_OBJECT }
        val enteredSlowRetry = CountDownLatch(1)
        val bytes = byteArrayOf(2, 3, 4, 5)
        val reads = AtomicInteger()
        val restored = recorder { dest -> if (reads.getAndIncrement() == 0) {
            bytes.copyInto(dest); bytes.size
        } else 0 }
        val opens = AtomicInteger()
        val engine = engine({ _, _ -> when (opens.getAndIncrement()) {
            0 -> first
            in 1..5 -> throw IllegalStateException("absent")
            else -> restored
        } }, retryMillis = { attempt ->
            if (attempt == 6) enteredSlowRetry.countDown()
            if (attempt > 5) 5_000L else 0L
        })
        try {
            engine.start()
            assertTrue(enteredSlowRetry.await(5, TimeUnit.SECONDS))
            assertTrue(engine.state.value is CaptureState.Recovering)
            engine.notifyInputAvailable()
            await("input-added event skipped the five-second wait") {
                engine.snapshot(60_000)?.data?.size == bytes.size
            }
            assertArrayEquals(bytes, engine.snapshot(60_000)!!.data)
        } finally { engine.stop() }
    }

    @Test fun disabledRecoveryKeepsMainReadBlockAndDoesNotReopen() {
        val readSize = AtomicInteger()
        val record = recorder { dest ->
            readSize.set(dest.size)
            AudioRecord.ERROR_DEAD_OBJECT
        }
        val opens = AtomicInteger()
        val engine = AudioCaptureEngine(config = cfg,
            minBufferSizeProvider = { 1_280 },
            audioRecordFactory = { _, _ -> opens.incrementAndGet(); record },
            recoveryEnabled = false,
            captureNanoTime = System::nanoTime)
        engine.start()
        await("main read error remains terminal when recovery disabled") {
            engine.state.value is CaptureState.Error
        }
        assertEquals(1_280, readSize.get())
        assertEquals(1, opens.get())
        engine.stop()
    }

    @Test fun disabledRecoveryStillPropagatesStartRecordingException() {
        val record = recorder { 0 }
        whenever(record.startRecording()).thenThrow(IllegalStateException("framework failure"))
        val engine = AudioCaptureEngine(config = cfg,
            minBufferSizeProvider = { 1_280 },
            audioRecordFactory = { _, _ -> record },
            recoveryEnabled = false)
        assertTrue(runCatching { engine.start() }.exceptionOrNull() is IllegalStateException)
    }

    @Test fun returnNoticeRequiresAnExternalRouteBeforeTheFailure() {
        val phone = AudioInputDescriptor(1, AudioDeviceInfo.TYPE_BUILTIN_MIC)
        val headset = AudioInputDescriptor(2, AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        for (prior in listOf(phone, headset)) {
            val first = recorder { AudioRecord.ERROR_DEAD_OBJECT }
            val laterReads = AtomicInteger()
            val second = recorder { dest -> if (laterReads.getAndIncrement() == 0) {
                byteArrayOf(1, 2, 3, 4).copyInto(dest); 4
            } else 0 }
            val routed = mock<AudioDeviceInfo>()
            whenever(routed.type).thenReturn(AudioDeviceInfo.TYPE_BUILTIN_MIC)
            whenever(second.routedDevice).thenReturn(routed)
            val registry = AudioInputRegistry(AudioDeviceInfo.TYPE_BUILTIN_MIC)
            registry.updateDevices(listOf(phone, headset))
            registry.actualRoute(prior)
            val opens = AtomicInteger()
            val engine = engine({ _, _ -> if (opens.getAndIncrement() == 0) first else second })
            engine.installAudioInputRegistry(registry)
            try {
                engine.start()
                await("replacement delivered PCM") { engine.snapshot(60_000)?.data?.size == 4 }
                assertEquals(prior == headset, engine.inputReturnedToDevice.value)
            } finally { engine.stop() }
        }
    }

    @Test fun automaticMemoryCanCutDuringARecoveryAndContinueTheSession() {
        val firstReads = AtomicInteger()
        val first = recorder { dest -> if (firstReads.getAndIncrement() == 0) {
            byteArrayOf(1, 2, 3, 4).copyInto(dest); 4
        } else AudioRecord.ERROR_DEAD_OBJECT }
        val opening = CountDownLatch(1)
        val finishOpen = CountDownLatch(1)
        val laterReads = AtomicInteger()
        val second = recorder { dest -> if (laterReads.getAndIncrement() == 0) {
            byteArrayOf(5, 6, 7, 8).copyInto(dest); 4
        } else 0 }
        val opens = AtomicInteger()
        val engine = engine({ _, _ -> if (opens.getAndIncrement() == 0) first else {
            opening.countDown()
            check(finishOpen.await(5, TimeUnit.SECONDS))
            second
        } })
        try {
            engine.start(automaticMemory = true,
                automaticCeilingBlocks = AutomaticMemoryPolicy.minimumBlocks(cfg.bytesPerSecond))
            assertTrue(opening.await(5, TimeUnit.SECONDS))
            assertTrue(engine.state.value is CaptureState.Recovering)
            assertTrue(engine.automaticMemorySnapshot() != null)
            assertTrue("cut remains available during input loss",
                engine.cutAutomaticMemoryBlock() != null)
            finishOpen.countDown()
            await("capture resumed after automatic cut") {
                engine.state.value is CaptureState.Recording &&
                    engine.snapshot(60_000)?.data?.isNotEmpty() == true
            }
        } finally {
            finishOpen.countDown()
            engine.stop()
        }
    }

    @Test fun retentionChangedDuringRecoveryUpdatesThePcmMemoryProfile() {
        val next = cfg.copy(bufferDurationMinutes = 2)
        val first = recorder { AudioRecord.ERROR_DEAD_OBJECT }
        val entered = CountDownLatch(1)
        val resumeOpen = CountDownLatch(1)
        val laterReads = AtomicInteger()
        val restored = recorder { dest -> if (laterReads.getAndIncrement() == 0) {
            byteArrayOf(1, 2, 3, 4).copyInto(dest); 4
        } else 0 }
        val opens = AtomicInteger()
        val engine = engine({ _, _ -> when (opens.getAndIncrement()) {
            0 -> first
            1 -> {
                entered.countDown()
                check(resumeOpen.await(5, TimeUnit.SECONDS))
                throw IllegalStateException("first replacement unavailable")
            }
            else -> restored
        } })
        lateinit var pcm: PcmMemorySession
        engine.installPcmCoordinatorFactory { ring ->
            pcm = PcmMemorySession(MemoryFormatSwitchCoordinator.MemoryProfile(
                SaveAudioFormat.AAC, cfg), ring, mock<StreamingExportSink>())
            MemoryFormatSwitchCoordinator(pcm,
                MemoryFormatSwitchCoordinator.SessionFactory { error("no format turn") },
                MemoryFormatSwitchCoordinator.InputTransitionFactory { _, _ ->
                    MemoryFormatSwitchCoordinator.PreparedInput(false)
                }, {})
        }
        try {
            engine.start()
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            assertTrue(engine.switchConfig(next) is SwitchConfigResult.Applied)
            assertEquals(cfg, pcm.profile.config)
            resumeOpen.countDown()
            await("retention profile follows reopened recorder") {
                engine.state.value is CaptureState.Recording && pcm.profile.config == next
            }
        } finally {
            resumeOpen.countDown()
            engine.stop()
        }
    }

    @Test fun qualityChangedWhileReplacementOpensIsAppliedBeforeTheNextRead() {
        val next = cfg.copy(sampleRateHz = 48_000)
        val first = recorder { AudioRecord.ERROR_DEAD_OBJECT }
        val releaseOldRead = CountDownLatch(1)
        val oldQuality = recorder {
            check(releaseOldRead.await(5, TimeUnit.SECONDS))
            0
        }
        val newBytes = byteArrayOf(1, 2, 3, 4)
        val newReads = AtomicInteger()
        val newQuality = recorder { dest -> if (newReads.getAndIncrement() == 0) {
            newBytes.copyInto(dest); newBytes.size
        } else 0 }
        val enteredOldOpen = CountDownLatch(1)
        val finishOldOpen = CountDownLatch(1)
        val opens = AtomicInteger()
        val openedConfigs = mutableListOf<AudioConfig>()
        val engine = engine({ config, _ ->
            synchronized(openedConfigs) { openedConfigs += config }
            when (opens.getAndIncrement()) {
                0 -> first
                1 -> {
                    enteredOldOpen.countDown()
                    check(finishOldOpen.await(5, TimeUnit.SECONDS))
                    oldQuality
                }
                else -> newQuality
            }
        })
        try {
            engine.start()
            assertTrue("replacement open was not reached", enteredOldOpen.await(5, TimeUnit.SECONDS))
            assertTrue(engine.state.value is CaptureState.Recovering)
            assertTrue(engine.switchConfig(next) is SwitchConfigResult.Applied)
            finishOldOpen.countDown()
            await("new quality did not deliver audio") {
                engine.snapshot(60_000)?.data?.contentEquals(newBytes) == true
            }
            awaitRecording(engine)
            assertEquals(listOf(cfg.sampleRateHz, cfg.sampleRateHz, next.sampleRateHz),
                synchronized(openedConfigs) { openedConfigs.map { it.sampleRateHz } })
        } finally {
            finishOldOpen.countDown()
            releaseOldRead.countDown()
            engine.stop()
        }
    }
}
