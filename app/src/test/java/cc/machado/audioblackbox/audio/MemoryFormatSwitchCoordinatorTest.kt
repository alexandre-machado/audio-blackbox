package cc.machado.audioblackbox.audio

import cc.machado.audioblackbox.audio.MemoryFormatSwitchCoordinator.FrameResult
import cc.machado.audioblackbox.audio.MemoryFormatSwitchCoordinator.GapReason
import cc.machado.audioblackbox.audio.MemoryFormatSwitchCoordinator.MemoryProfile
import cc.machado.audioblackbox.audio.MemoryFormatSwitchCoordinator.MemorySession
import cc.machado.audioblackbox.audio.MemoryFormatSwitchCoordinator.OfferResult
import cc.machado.audioblackbox.audio.MemoryFormatSwitchCoordinator.Reason
import cc.machado.audioblackbox.audio.MemoryFormatSwitchCoordinator.SaveFailure
import cc.machado.audioblackbox.audio.MemoryFormatSwitchCoordinator.SaveResult
import cc.machado.audioblackbox.audio.MemoryFormatSwitchCoordinator.SwitchResult
import cc.machado.audioblackbox.settings.SaveAudioFormat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class MemoryFormatSwitchCoordinatorTest {
    private val mono16 = AudioConfig(sampleRateHz = 16_000, channelCount = 1)
    private val stereo44 = AudioConfig(sampleRateHz = 44_100, channelCount = 2)
    private fun profile(format: SaveAudioFormat, config: AudioConfig = mono16) =
        MemoryProfile(format, config)

    private class FakeSession(override val profile: MemoryProfile) : MemorySession {
        var roundingTolerance = 0L
        override val catchUpRoundingTolerance48k: Long get() = roundingTolerance
        var acceptedFrames = 0
        var acceptedSamples48k = 0L
        private var totalInputFrames = 0L
        var retainedOverride: Long? = null
        override val retainedSamples48k: Long get() = retainedOverride ?: acceptedSamples48k
        var savedNames = mutableListOf<String>()
        var sealedAt: Long? = null
        var sealSucceeds = true
        var discarded = false
        var discardSucceeds = true
        var closed = false
        var gaps = mutableListOf<Pair<Long, GapReason>>()
        var offerAction: (() -> Unit)? = null
        var drainedOverride: (() -> Boolean)? = null
        var saveAction: ((String, () -> Boolean, (Long) -> Long?) -> SaveResult)? = null
        override fun offerFrame(pcm: ByteArray, offset: Int, length: Int,
            captureEndNanos: Long): OfferResult {
            offerAction?.invoke()
            acceptedFrames++
            totalInputFrames += length / profile.config.bytesPerFrame
            acceptedSamples48k = totalInputFrames * 48_000L / profile.config.sampleRateHz +
                gaps.sumOf { it.first }
            return OfferResult.ACCEPTED
        }
        override fun offerGap(durationSamples48k: Long, reason: GapReason): Boolean {
            gaps += durationSamples48k to reason
            acceptedSamples48k += durationSamples48k
            return true
        }
        override fun sealAt(captureEndSample48k: Long): Boolean {
            if (!sealSucceeds) return false
            sealedAt = captureEndSample48k
            return true
        }
        override fun saveCatchingUp(displayName: String, sourceDrained: () -> Boolean,
            freezeWhenCaughtUp: (Long) -> Long?): SaveResult {
            savedNames += displayName
            return saveAction?.invoke(displayName, sourceDrained, freezeWhenCaughtUp) ?: run {
                assertFalse("old source sealed before the catch-up barrier", sourceDrained())
                assertEquals(acceptedSamples48k, freezeWhenCaughtUp(acceptedSamples48k))
                assertTrue("old source did not seal at the barrier", sourceDrained())
                SaveResult.Saved
            }
        }
        override fun isDrained(): Boolean = drainedOverride?.invoke() ?: (sealedAt != null)
        override fun close() { closed = true }
        override fun discard(): Boolean {
            if (!discardSucceeds) return false
            discarded = true
            return true
        }
    }

    private fun coordinator(old: FakeSession, next: FakeSession,
        commits: MutableList<MemoryProfile>, recreate: Boolean = false) =
        MemoryFormatSwitchCoordinator(old,
            MemoryFormatSwitchCoordinator.SessionFactory { requested ->
                assertEquals(next.profile, requested)
                next
            },
            MemoryFormatSwitchCoordinator.InputTransitionFactory { _, _ ->
                MemoryFormatSwitchCoordinator.PreparedInput(recreate)
            }, commits::add)

    private fun oneSecond(coordinator: MemoryFormatSwitchCoordinator, config: AudioConfig = mono16) =
        coordinator.routeFrame(coordinator.beginRead(), ByteArray(config.bytesPerSecond), 0, config.bytesPerSecond,
            0, 1_000_000_000L)

    @Test fun roundingToleranceDoesNotAcceptARealShortRead() {
        val old = FakeSession(profile(SaveAudioFormat.AAC)).apply { roundingTolerance = 2 }
        val next = FakeSession(profile(SaveAudioFormat.OPUS))
        val coordinator = coordinator(old, next, mutableListOf())
        oneSecond(coordinator)
        old.saveAction = { _, _, freeze ->
            assertEquals(null, freeze(47_997L)) // three samples missing, tolerance is two
            SaveResult.Failed(SaveFailure.SESSION_RESET)
        }
        assertEquals(SwitchResult.FailedBeforeTurn(Reason.SAVE),
            coordinator.switchTo(next.profile, "short_read.aac"))
        assertEquals(old, coordinator.activeSession)
        assertEquals(null, old.sealedAt)
    }

    /** Oracle: failed deletion is distinguishable from a normal failed switch before the turn. */
    @Test fun cleanupFailureBeforeTurnKeepsThePartialFileWarning() {
        val old = FakeSession(profile(SaveAudioFormat.OPUS))
        val next = FakeSession(profile(SaveAudioFormat.AAC))
        val coordinator = coordinator(old, next, mutableListOf())
        oneSecond(coordinator)
        old.saveAction = { _, _, _ -> SaveResult.Failed(SaveFailure.CLEANUP) }
        assertEquals(SwitchResult.FailedBeforeTurn(Reason.CLEANUP),
            coordinator.switchTo(next.profile, "blackbox_old.ogg"))
        assertEquals(old, coordinator.activeSession)
    }

    /** Oracle: Stop releases the staged microphone before a blocked old-file save finishes. */
    @Test fun stopCancelsBlockedSwitchWithoutWaitingForItsSave() {
        val old = FakeSession(profile(SaveAudioFormat.OPUS))
        val next = FakeSession(profile(SaveAudioFormat.AAC))
        val enteredSave = CountDownLatch(1)
        val allowSaveToFinish = CountDownLatch(1)
        val releasedInput = CountDownLatch(1)
        val commits = mutableListOf<MemoryProfile>()
        old.saveAction = { _, _, _ ->
            enteredSave.countDown()
            assertTrue(allowSaveToFinish.await(5, TimeUnit.SECONDS))
            SaveResult.Saved
        }
        val coordinator = MemoryFormatSwitchCoordinator(old,
            MemoryFormatSwitchCoordinator.SessionFactory { next },
            MemoryFormatSwitchCoordinator.InputTransitionFactory { _, _ ->
                MemoryFormatSwitchCoordinator.PreparedInput(true,
                    releaseAction = { releasedInput.countDown() })
            }, commits::add)
        oneSecond(coordinator)
        val pool = Executors.newSingleThreadExecutor()
        try {
            val result = pool.submit<SwitchResult> {
                coordinator.switchTo(next.profile, "blackbox_switch.ogg")
            }
            assertTrue(enteredSave.await(5, TimeUnit.SECONDS))
            coordinator.requestStop()
            assertEquals(0L, releasedInput.count)
            assertFalse("Stop must not wait for the disk writer", coordinator.discardAll())
            allowSaveToFinish.countDown()
            assertEquals(SwitchResult.FailedBeforeTurn(Reason.CANCELLED),
                result.get(5, TimeUnit.SECONDS))
            assertTrue(coordinator.discardAll())
            assertTrue(old.closed && old.discarded)
            assertTrue(next.closed && next.discarded)
            assertTrue(commits.isEmpty())
        } finally {
            allowSaveToFinish.countDown()
            pool.shutdownNow()
        }
    }

    @Test fun userStopClosesAndErasesActiveMemory() {
        val old = FakeSession(profile(SaveAudioFormat.OPUS))
        val coordinator = coordinator(old, FakeSession(profile(SaveAudioFormat.AAC)), mutableListOf())
        assertTrue(coordinator.discardAll())
        assertTrue(old.closed)
        assertTrue(old.discarded)
    }

    @Test fun interruptionAdvancesMemoryTimelineWithoutInventingFrames() {
        val old = FakeSession(profile(SaveAudioFormat.OPUS))
        val coordinator = coordinator(old, FakeSession(profile(SaveAudioFormat.AAC)), mutableListOf())
        oneSecond(coordinator)
        assertTrue(coordinator.recordInterruption(4_800))
        assertEquals(52_800L, coordinator.capturedSamples48k)
        assertEquals(listOf(4_800L to GapReason.INTERRUPTION), old.gaps)
    }

    /** Oracle: fractional 48 kHz samples across small 44.1 kHz reads are not lost. */
    @Test fun fractionalFrameDurationsAccumulateAcrossReads() {
        val from = FakeSession(profile(SaveAudioFormat.OPUS, stereo44))
        val to = FakeSession(profile(SaveAudioFormat.AAC))
        val coordinator = coordinator(from, to, mutableListOf())
        from.saveAction = { _, _, freeze ->
            assertEquals(48_000L, freeze(48_000L))
            SaveResult.Saved
        }
        repeat(441) { chunk ->
            val end = (chunk + 1) * 1_000_000_000L / 441
            val start = chunk * 1_000_000_000L / 441
            coordinator.routeFrame(coordinator.beginRead(), ByteArray(100 * stereo44.bytesPerFrame), 0,
                100 * stereo44.bytesPerFrame, start, end)
        }
        assertEquals(48_000L, coordinator.capturedSamples48k)
        assertEquals(SwitchResult.Switched(48_000L, true),
            coordinator.switchTo(to.profile, "blackbox_old.ogg"))
    }

    /** Oracle: all old/new format and quality combinations save one old-format file at the frame boundary. */
    @Test fun opusQualityAndBothFormatDirectionsCommitOnlyAtTurn() {
        val cases = listOf(
            profile(SaveAudioFormat.OPUS) to profile(SaveAudioFormat.OPUS, stereo44),
            profile(SaveAudioFormat.OPUS) to profile(SaveAudioFormat.AAC),
            profile(SaveAudioFormat.AAC) to profile(SaveAudioFormat.OPUS),
            profile(SaveAudioFormat.AAC) to profile(SaveAudioFormat.AAC, stereo44),
        )
        cases.forEach { (from, to) ->
            val old = FakeSession(from)
            val next = FakeSession(to)
            val commits = mutableListOf<MemoryProfile>()
            val coordinator = coordinator(old, next, commits)
            oneSecond(coordinator, from.config)
            val oldExtension = if (from.format == SaveAudioFormat.OPUS) "ogg" else "m4a"
            val oldName = "blackbox_old_${from.format}.$oldExtension"
            assertEquals(SwitchResult.Switched(48_000, true),
                coordinator.switchTo(to, oldName))
            assertEquals(48_000L, old.sealedAt)
            assertEquals(listOf(to), commits)
            assertEquals(to, coordinator.profile)
            assertEquals(listOf(oldName), old.savedNames)
            assertTrue(old.discarded)
            assertFalse(next.discarded)
            assertFalse(coordinator.hasRetainedOldMemory)
        }
    }

    /** Oracle: less than one second flips without creating any file. */
    @Test fun subsecondTurnDoesNotCreateFile() {
        val old = FakeSession(profile(SaveAudioFormat.AAC))
        val next = FakeSession(profile(SaveAudioFormat.OPUS))
        val commits = mutableListOf<MemoryProfile>()
        val coordinator = coordinator(old, next, commits)
        assertTrue(coordinator.routeFrame(coordinator.beginRead(), ByteArray(3200), 0, 3200,
            0, 100_000_000) is FrameResult.Routed)

        assertEquals(SwitchResult.Switched(4800, false),
            coordinator.switchTo(next.profile, "blackbox_old.aac"))
        assertTrue(old.savedNames.isEmpty())
        assertEquals(4800L, old.sealedAt)
        assertEquals(listOf(next.profile), commits)
        assertTrue(old.discarded)
    }

    /** Oracle: an unavailable new session does not change memory, route or preference. */
    @Test fun failedPreparationLeavesOldSessionUntouched() {
        val old = FakeSession(profile(SaveAudioFormat.OPUS))
        val commits = mutableListOf<MemoryProfile>()
        val coordinator = MemoryFormatSwitchCoordinator(old,
            MemoryFormatSwitchCoordinator.SessionFactory { error("codec unavailable") },
            MemoryFormatSwitchCoordinator.InputTransitionFactory { _, _ -> error("never") },
            commits::add)
        oneSecond(coordinator)

        assertEquals(SwitchResult.FailedBeforeTurn(Reason.PREPARE_SESSION),
            coordinator.switchTo(profile(SaveAudioFormat.AAC), "blackbox_old.ogg"))
        assertEquals(old.profile, coordinator.profile)
        assertNull(old.sealedAt)
        assertTrue(commits.isEmpty())
        assertEquals(FrameResult.Routed(old.profile, 52_800),
            coordinator.routeFrame(coordinator.beginRead(), ByteArray(3200), 0, 3200, 1_000_000_000, 1_100_000_000))
    }

    /** Oracle: allocation failure while preparing the new codec leaves the old route alive. */
    @Test fun outOfMemoryDuringPreparationIsAReportedSwitchFailure() {
        val old = FakeSession(profile(SaveAudioFormat.OPUS))
        val coordinator = MemoryFormatSwitchCoordinator(old,
            MemoryFormatSwitchCoordinator.SessionFactory { throw OutOfMemoryError("injected") },
            MemoryFormatSwitchCoordinator.InputTransitionFactory { _, _ -> error("never") }, {})
        oneSecond(coordinator)
        assertEquals(SwitchResult.FailedBeforeTurn(Reason.PREPARE_SESSION),
            coordinator.switchTo(profile(SaveAudioFormat.AAC), "blackbox_old.ogg"))
        assertEquals(old.profile, coordinator.profile)
        assertNull(old.sealedAt)
    }

    /** Oracle: storage failure before the barrier leaves old capture and preference active. */
    @Test fun diskFailureBeforeTurnRollsBackPreparedMemory() {
        val old = FakeSession(profile(SaveAudioFormat.OPUS))
        val next = FakeSession(profile(SaveAudioFormat.AAC))
        old.saveAction = { _, _, _ -> SaveResult.Failed(SaveFailure.STORAGE) }
        val commits = mutableListOf<MemoryProfile>()
        val coordinator = coordinator(old, next, commits)
        oneSecond(coordinator)

        assertEquals(SwitchResult.FailedBeforeTurn(Reason.SAVE),
            coordinator.switchTo(next.profile, "blackbox_old.ogg"))
        assertEquals(old.profile, coordinator.profile)
        assertNull(old.sealedAt)
        assertTrue(commits.isEmpty())
        assertTrue(next.discarded)
        assertFalse(old.discarded)
    }

    /** Oracle: the preference and route stay old while the saver lags a live frame. */
    @Test fun saverMustCatchLiveCaptureBeforeTurning() {
        val old = FakeSession(profile(SaveAudioFormat.OPUS))
        val next = FakeSession(profile(SaveAudioFormat.AAC))
        val commits = mutableListOf<MemoryProfile>()
        val coordinator = coordinator(old, next, commits)
        oneSecond(coordinator)
        old.saveAction = { _, drained, freeze ->
            assertEquals(FrameResult.Routed(old.profile, 96_000),
                coordinator.routeFrame(coordinator.beginRead(), ByteArray(32_000), 0, 32_000,
                    1_000_000_000L, 2_000_000_000L))
            assertNull(freeze(48_000L))
            assertEquals(old.profile, coordinator.profile)
            assertTrue(commits.isEmpty())
            assertFalse(drained())
            assertEquals(96_000L, freeze(96_000L))
            assertTrue("preference must remain outside freeze callback", commits.isEmpty())
            assertTrue(drained())
            SaveResult.Saved
        }
        assertEquals(SwitchResult.Switched(96_000L, true),
            coordinator.switchTo(next.profile, "blackbox_old.ogg"))
        assertEquals(96_000L, old.sealedAt)
        assertEquals(listOf(next.profile), commits)
    }

    /** Oracle: a failed publication after the barrier keeps old packets for their own retry file. */
    @Test fun diskFailureAfterTurnRetainsOldMemoryUntilOwnFileSucceeds() {
        val old = FakeSession(profile(SaveAudioFormat.OPUS))
        val next = FakeSession(profile(SaveAudioFormat.AAC))
        var firstSave = true
        old.saveAction = { _, drained, freeze ->
            if (firstSave) {
                firstSave = false
                assertFalse(drained())
                assertEquals(48_000L, freeze(48_000))
                assertTrue(drained())
                SaveResult.Failed(SaveFailure.STORAGE)
            } else SaveResult.Saved
        }
        val commits = mutableListOf<MemoryProfile>()
        val coordinator = coordinator(old, next, commits)
        oneSecond(coordinator)

        assertEquals(SwitchResult.OldMemoryRetained(48_000, Reason.SAVE),
            coordinator.switchTo(next.profile, "blackbox_failed.ogg"))
        assertEquals(next.profile, coordinator.profile)
        assertEquals(listOf(next.profile), commits)
        assertTrue(coordinator.hasRetainedOldMemory)
        assertFalse(old.discarded)
        assertTrue(coordinator.close())
        assertTrue(old.closed && next.closed)
        assertTrue(coordinator.hasRetainedOldMemory)
        assertEquals(SwitchResult.FailedBeforeTurn(Reason.RETAINED_OLD_MEMORY),
            coordinator.switchTo(old.profile, "blackbox_again.aac"))
        assertEquals(MemoryFormatSwitchCoordinator.RetryResult.SavedOldFile,
            coordinator.retryRetainedOld("blackbox_old_retry.ogg"))
        assertEquals(listOf("blackbox_failed.ogg", "blackbox_old_retry.ogg"), old.savedNames)
        assertTrue(old.discarded)
        assertFalse(coordinator.hasRetainedOldMemory)
    }

    /** Oracle: retry waits for the old worker's late EOS, not merely the route's seal. */
    @Test fun retainedRetryPassesActualDrainStateToSaver() {
        val old = FakeSession(profile(SaveAudioFormat.OPUS))
        val next = FakeSession(profile(SaveAudioFormat.AAC))
        var drained = false
        var saves = 0
        old.drainedOverride = { drained }
        old.saveAction = { _, sourceDrained, freeze ->
            saves++
            if (saves == 1) {
                assertEquals(48_000L, freeze(48_000L))
                SaveResult.Failed(SaveFailure.STORAGE)
            } else {
                assertFalse("retry must observe unfinished EOS", sourceDrained())
                drained = true
                assertTrue(sourceDrained())
                SaveResult.Saved
            }
        }
        val coordinator = coordinator(old, next, mutableListOf())
        oneSecond(coordinator)
        assertEquals(SwitchResult.OldMemoryRetained(48_000L, Reason.SAVE),
            coordinator.switchTo(next.profile, "blackbox_old.ogg"))
        assertEquals(MemoryFormatSwitchCoordinator.RetryResult.SavedOldFile,
            coordinator.retryRetainedOld("blackbox_retry.ogg"))
        assertEquals(2, saves)
    }

    /** Oracle: failed preference publication stays visible and blocks release of old memory. */
    @Test fun preferenceFailureRemainsPendingUntilRetryCommits() {
        val old = FakeSession(profile(SaveAudioFormat.OPUS))
        val next = FakeSession(profile(SaveAudioFormat.AAC))
        var commitAttempts = 0
        val coordinator = MemoryFormatSwitchCoordinator(old,
            MemoryFormatSwitchCoordinator.SessionFactory { next },
            MemoryFormatSwitchCoordinator.InputTransitionFactory { _, _ ->
                MemoryFormatSwitchCoordinator.PreparedInput(false)
            }, { commitAttempts++; if (commitAttempts < 3) error("preference unavailable") })
        oneSecond(coordinator)
        assertEquals(SwitchResult.OldMemoryRetained(48_000L, Reason.PREFERENCE),
            coordinator.switchTo(next.profile, "blackbox_old.ogg"))
        assertEquals(next.profile, coordinator.profile)
        assertEquals(next.profile, coordinator.pendingPreferenceProfile)
        assertTrue(coordinator.hasRetainedOldMemory)
        assertFalse(old.discarded)
        val savedBeforeRetry = old.savedNames.size
        assertEquals(MemoryFormatSwitchCoordinator.RetryResult.PreferenceStillPending,
            coordinator.retryRetainedOld("blackbox_retry.ogg"))
        assertEquals(savedBeforeRetry, old.savedNames.size)
        assertEquals(MemoryFormatSwitchCoordinator.RetryResult.ReleasedWithoutFile,
            coordinator.retryRetainedOld("blackbox_retry.ogg"))
        assertEquals(savedBeforeRetry, old.savedNames.size)
        assertNull(coordinator.pendingPreferenceProfile)
        assertFalse(coordinator.hasRetainedOldMemory)
        assertTrue(old.discarded)
    }

    /** Oracle: a failed seal cannot be mistaken for a completed subsecond turn. */
    @Test fun sealFailureBeforeTurnKeepsOldRoute() {
        val old = FakeSession(profile(SaveAudioFormat.OPUS)).apply { sealSucceeds = false }
        val next = FakeSession(profile(SaveAudioFormat.AAC))
        val commits = mutableListOf<MemoryProfile>()
        val coordinator = coordinator(old, next, commits)
        assertEquals(SwitchResult.FailedBeforeTurn(Reason.OLD_SEAL),
            coordinator.switchTo(next.profile, "blackbox_old.ogg"))
        assertEquals(old.profile, coordinator.profile)
        assertTrue(commits.isEmpty())
        assertTrue(next.discarded)
    }

    /** Oracle: the exact old frame completes before the saver can flip routing. */
    @Test fun frameReadAndTurnCannotSplitAcrossSessions() {
        val old = FakeSession(profile(SaveAudioFormat.OPUS))
        val next = FakeSession(profile(SaveAudioFormat.AAC))
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        old.offerAction = {
            entered.countDown()
            assertTrue(release.await(5, TimeUnit.SECONDS))
        }
        val commits = mutableListOf<MemoryProfile>()
        val coordinator = coordinator(old, next, commits)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val frame = pool.submit<FrameResult> {
                coordinator.routeFrame(coordinator.beginRead(), ByteArray(32_000), 0, 32_000, 0, 1_000_000_000)
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val turn = pool.submit<SwitchResult> {
                coordinator.switchTo(next.profile, "blackbox_old.ogg")
            }
            release.countDown()
            assertEquals(FrameResult.Routed(old.profile, 48_000), frame.get(5, TimeUnit.SECONDS))
            assertEquals(SwitchResult.Switched(48_000, true), turn.get(5, TimeUnit.SECONDS))
            assertEquals(1, old.acceptedFrames)
            assertEquals(0, next.acceptedFrames)
            assertTrue(coordinator.routeFrame(coordinator.beginRead(), ByteArray(3200), 0, 3200,
                1_000_000_000, 1_100_000_000) is FrameResult.Routed)
            assertEquals(1, next.acceptedFrames)
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    /** Oracle: a recreated microphone yields the measured missing interval before new PCM. */
    @Test fun microphoneRecreationMarksMeasuredGap() {
        val old = FakeSession(profile(SaveAudioFormat.AAC))
        val next = FakeSession(profile(SaveAudioFormat.OPUS, AudioConfig(48_000, 1)))
        val coordinator = coordinator(old, next, mutableListOf(), recreate = true)
        coordinator.routeFrame(coordinator.beginRead(), ByteArray(3200), 0, 3200, 0, 100_000_000)
        assertEquals(SwitchResult.Switched(4800, false),
            coordinator.switchTo(next.profile, "blackbox_old.aac"))

        assertEquals(FrameResult.Routed(next.profile, 12_960),
            coordinator.routeFrame(coordinator.beginRead(), ByteArray(1920), 0, 1920,
                350_000_000, 370_000_000))
        assertEquals(listOf(12_000L to GapReason.MICROPHONE_RECREATED), next.gaps)
        assertEquals(960L, next.acceptedSamples48k - 12_000L)
    }

    /** Oracle: a read begun on the old microphone cannot enter the new format after the turn. */
    @Test fun lateOldReadIsRejectedBySessionIdentity() {
        val old = FakeSession(profile(SaveAudioFormat.OPUS))
        val next = FakeSession(profile(SaveAudioFormat.AAC))
        val coordinator = coordinator(old, next, mutableListOf(), recreate = true)
        val oldRead = coordinator.beginRead()
        oneSecond(coordinator)
        assertEquals(SwitchResult.Switched(48_000L, true),
            coordinator.switchTo(next.profile, "blackbox_old.ogg"))
        assertEquals(FrameResult.StaleInput(old.profile), coordinator.routeFrame(oldRead,
            ByteArray(3200), 0, 3200, 1_000_000_000L, 1_100_000_000L))
        assertEquals(0, next.acceptedFrames)
        assertEquals(listOf(4_800L to GapReason.MICROPHONE_RECREATED), next.gaps)
        assertEquals(FrameResult.Routed(next.profile, 9600L), coordinator.routeFrame(
            coordinator.beginRead(), ByteArray(3200), 0, 3200,
            1_100_000_000L, 1_200_000_000L))
    }

    @Test fun lateOldReadWithSameMicrophoneFormatEntersNewMemory() {
        val old = FakeSession(profile(SaveAudioFormat.OPUS))
        val next = FakeSession(profile(SaveAudioFormat.AAC))
        val coordinator = coordinator(old, next, mutableListOf())
        val oldRead = coordinator.beginRead()
        oneSecond(coordinator)
        assertEquals(SwitchResult.Switched(48_000L, true),
            coordinator.switchTo(next.profile, "blackbox_old.ogg"))
        assertEquals(FrameResult.Routed(next.profile, 4_800L), coordinator.routeFrame(oldRead,
            ByteArray(3200), 0, 3200, 1_000_000_000L, 1_100_000_000L))
        assertEquals(1, next.acceptedFrames)
        assertTrue(next.gaps.isEmpty())
    }

    /** Oracle: the file decision uses retained audio even after many seconds were captured. */
    @Test fun shortRetainedWindowSkipsOldFile() {
        val old = FakeSession(profile(SaveAudioFormat.OPUS))
        val next = FakeSession(profile(SaveAudioFormat.AAC))
        val coordinator = coordinator(old, next, mutableListOf())
        oneSecond(coordinator)
        old.retainedOverride = 47_999L
        assertEquals(SwitchResult.Switched(48_000L, false),
            coordinator.switchTo(next.profile, "blackbox_old.ogg"))
        assertTrue(old.savedNames.isEmpty())
    }

    /** Oracle: a staged microphone is released if sealing fails before the turn. */
    @Test fun preparedInputIsReleasedOnFailedSeal() {
        val old = FakeSession(profile(SaveAudioFormat.OPUS)).apply { sealSucceeds = false }
        val next = FakeSession(profile(SaveAudioFormat.AAC))
        var released = 0
        val coordinator = MemoryFormatSwitchCoordinator(old,
            MemoryFormatSwitchCoordinator.SessionFactory { next },
            MemoryFormatSwitchCoordinator.InputTransitionFactory { _, _ ->
                MemoryFormatSwitchCoordinator.PreparedInput(false, releaseAction = { released++ })
            }, {})
        oneSecond(coordinator)
        assertEquals(SwitchResult.FailedBeforeTurn(Reason.OLD_SEAL),
            coordinator.switchTo(next.profile, "blackbox_old.ogg"))
        assertEquals(1, released)
        assertEquals(old.profile, coordinator.profile)
    }

    /** Oracle: only an explicit discard releases memory after a failed old-file retry. */
    @Test fun retainedOldRequiresExplicitDiscard() {
        val old = FakeSession(profile(SaveAudioFormat.OPUS))
        val next = FakeSession(profile(SaveAudioFormat.AAC))
        old.saveAction = { _, _, freeze ->
            freeze(48_000L)
            SaveResult.Failed(SaveFailure.STORAGE)
        }
        val coordinator = coordinator(old, next, mutableListOf())
        oneSecond(coordinator)
        assertEquals(SwitchResult.OldMemoryRetained(48_000L, Reason.SAVE),
            coordinator.switchTo(next.profile, "blackbox_old.ogg"))
        assertEquals(MemoryFormatSwitchCoordinator.RetryResult.Failed(SaveFailure.STORAGE),
            coordinator.retryRetainedOld("blackbox_retry.ogg"))
        assertFalse(old.discarded)
        assertTrue(coordinator.hasRetainedOldMemory)
        assertTrue(coordinator.discardRetainedOld())
        assertTrue(old.discarded)
        assertFalse(coordinator.hasRetainedOldMemory)
    }

    /** Oracle: explicit discard still leaves a failed preference with its own retry path. */
    @Test fun discardedOldMemoryDoesNotStrandPendingPreference() {
        val old = FakeSession(profile(SaveAudioFormat.OPUS))
        val next = FakeSession(profile(SaveAudioFormat.AAC))
        var attempts = 0
        val coordinator = MemoryFormatSwitchCoordinator(old,
            MemoryFormatSwitchCoordinator.SessionFactory { next },
            MemoryFormatSwitchCoordinator.InputTransitionFactory { _, _ ->
                MemoryFormatSwitchCoordinator.PreparedInput(false)
            }, { if (++attempts == 1) error("preference unavailable") })
        assertEquals(SwitchResult.OldMemoryRetained(0, Reason.PREFERENCE),
            coordinator.switchTo(next.profile, "blackbox_old.ogg"))
        assertTrue(coordinator.discardRetainedOld())
        assertEquals(next.profile, coordinator.pendingPreferenceProfile)
        assertEquals(MemoryFormatSwitchCoordinator.RetryResult.ReleasedWithoutFile,
            coordinator.retryRetainedOld("blackbox_unused.ogg"))
        assertNull(coordinator.pendingPreferenceProfile)
        assertEquals(2, attempts)
    }

    /** Oracle: a timed-out worker erase never clears the retained-memory record. */
    @Test fun failedExplicitDiscardStillKeepsOldMemoryForRetry() {
        val old = FakeSession(profile(SaveAudioFormat.OPUS))
        val next = FakeSession(profile(SaveAudioFormat.AAC))
        old.saveAction = { _, _, freeze ->
            freeze(48_000L)
            SaveResult.Failed(SaveFailure.STORAGE)
        }
        val coordinator = coordinator(old, next, mutableListOf())
        oneSecond(coordinator)
        assertEquals(SwitchResult.OldMemoryRetained(48_000L, Reason.SAVE),
            coordinator.switchTo(next.profile, "blackbox_old.ogg"))
        old.discardSucceeds = false
        assertFalse(coordinator.discardRetainedOld())
        assertTrue(coordinator.hasRetainedOldMemory)
        old.discardSucceeds = true
        assertTrue(coordinator.discardRetainedOld())
        assertFalse(coordinator.hasRetainedOldMemory)
    }

    /** Oracle: activation can acquire the capture lock from another thread before the turn. */
    @Test fun preparedInputActivatesOutsideCaptureLock() {
        val old = FakeSession(profile(SaveAudioFormat.OPUS))
        val next = FakeSession(profile(SaveAudioFormat.AAC))
        val pool = Executors.newSingleThreadExecutor()
        lateinit var coordinator: MemoryFormatSwitchCoordinator
        coordinator = MemoryFormatSwitchCoordinator(old,
            MemoryFormatSwitchCoordinator.SessionFactory { next },
            MemoryFormatSwitchCoordinator.InputTransitionFactory { _, _ ->
                MemoryFormatSwitchCoordinator.PreparedInput(false, activateAction = {
                    pool.submit<MemoryFormatSwitchCoordinator.ReadIdentity> {
                        coordinator.beginRead()
                    }.get(2, TimeUnit.SECONDS)
                    true
                })
            }, {})
        try {
            oneSecond(coordinator)
            assertEquals(SwitchResult.Switched(48_000L, true),
                coordinator.switchTo(next.profile, "blackbox_old.ogg"))
        } finally { pool.shutdownNow() }
    }

    /** Oracle: activation refusal has its own reason and releases the staged microphone. */
    @Test fun failedActivationReportsInputReasonAndReleasesPreparation() {
        val old = FakeSession(profile(SaveAudioFormat.OPUS))
        val next = FakeSession(profile(SaveAudioFormat.AAC))
        var released = 0
        val coordinator = MemoryFormatSwitchCoordinator(old,
            MemoryFormatSwitchCoordinator.SessionFactory { next },
            MemoryFormatSwitchCoordinator.InputTransitionFactory { _, _ ->
                MemoryFormatSwitchCoordinator.PreparedInput(false,
                    activateAction = { false }, releaseAction = { released++ })
            }, {})
        oneSecond(coordinator)
        assertEquals(SwitchResult.FailedBeforeTurn(Reason.PREPARE_INPUT),
            coordinator.switchTo(next.profile, "blackbox_old.ogg"))
        assertEquals(1, released)
        assertEquals(old.profile, coordinator.profile)
    }
}
