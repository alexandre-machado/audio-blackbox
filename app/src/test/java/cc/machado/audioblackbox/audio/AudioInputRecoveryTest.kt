package cc.machado.audioblackbox.audio

import android.media.AudioRecord
import cc.machado.audioblackbox.BuildConfig
import cc.machado.audioblackbox.settings.SaveAudioFormat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** A fake recorder drives the real capture loop and ring; no Android audio backend is needed. */
class AudioInputRecoveryTest {
    private val cfg = AudioConfig(sampleRateHz = 16_000, channelCount = 1,
        bufferDurationMinutes = 1)

    private fun recorder(read: (ByteArray) -> Int): AudioRecord = mock<AudioRecord>().also { r ->
        whenever(r.state).thenReturn(AudioRecord.STATE_INITIALIZED)
        whenever(r.recordingState).thenReturn(AudioRecord.RECORDSTATE_RECORDING)
        whenever(r.read(any<ByteArray>(), any(), any(), any())).thenAnswer { call ->
            read(call.getArgument(0))
        }
    }

    private fun engine(factory: (AudioConfig, Int) -> AudioRecord,
                       reports: MutableList<AudioInputRecoveryReport> = mutableListOf(),
                       stallMillis: Long = 1_500,
                       zeroMillis: Long = 1_000,
                       retryMillis: (Int) -> Long = { 50L }): AudioCaptureEngine = AudioCaptureEngine(
        config = cfg, audioRecordFactory = factory, minBufferSizeProvider = { 4_096 },
        recoveryEnabled = true, recoveryAllowed = { true },
        recoveryLogger = { synchronized(reports) { reports += it } },
        readStallTimeoutMillis = stallMillis,
        zeroReadTimeoutMillis = zeroMillis,
        retryDelayMillis = retryMillis,
        captureNanoTime = System::nanoTime,
    )

    private fun await(message: String, condition: () -> Boolean) {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition() && System.nanoTime() < until) Thread.yield()
        assertTrue(message, condition())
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
                assertTrue(engine.state.value is CaptureState.Recording)
                assertEquals(2, opens.get())
                await("one report of the real gap") { synchronized(reports) { reports.size == 1 } }
                assertTrue(reports.single().resumed)
                assertTrue(reports.single().durationMillis >= 0)
            } finally { engine.stop() }
        }
    }

    @Test fun exhaustedRecoveryKeepsPreviouslyCapturedBytesUntilExplicitStop() {
        val before = byteArrayOf(9, 8, 7, 6)
        val reads = AtomicInteger()
        val first = recorder { dest -> if (reads.getAndIncrement() == 0) {
            before.copyInto(dest); before.size
        } else AudioRecord.ERROR_DEAD_OBJECT }
        val opens = AtomicInteger()
        val reports = mutableListOf<AudioInputRecoveryReport>()
        val engine = engine({ _, _ -> if (opens.getAndIncrement() == 0) first
            else throw IllegalStateException("mic unavailable") }, reports)
        engine.start()
        val worker = AudioCaptureEngine::class.java.getDeclaredField("captureThread").let {
            it.isAccessible = true
            it.get(engine) as Thread
        }
        await("bounded attempts end visibly") { engine.state.value is CaptureState.Error }
        worker.join(5_000)
        assertTrue("capture cleanup finished before checking saved audio", !worker.isAlive)
        assertEquals(CaptureErrorReason.INPUT_RECOVERY_EXHAUSTED,
            (engine.state.value as CaptureState.Error).reason)
        assertEquals(6, opens.get()) // initial open plus five bounded retry attempts
        assertArrayEquals(before, engine.snapshot(60_000)!!.data)
        assertEquals(1, synchronized(reports) { reports.size })
        assertEquals(5, reports.single().attempts)
        engine.stop()
        assertNull(engine.snapshot(60_000))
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
            assertTrue(engine.state.value is CaptureState.Recording)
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
            assertTrue(engine.state.value is CaptureState.Recording)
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
        val engine = engine({ _, _ -> if (opens.getAndIncrement() == 0) first else second })
        engine.installMemoryCoordinator(coordinator)
        try {
            engine.start(opusMemory = true)
            await("both PCM blocks reached one Opus session") {
                synchronized(frames) { frames.size == 2 }
            }
            assertArrayEquals(before + after,
                synchronized(frames) { frames[0] + frames[1] })
            assertTrue(coordinator.activeSession === session)
            assertEquals(2, opens.get())
        } finally { engine.stop() }
    }
}
