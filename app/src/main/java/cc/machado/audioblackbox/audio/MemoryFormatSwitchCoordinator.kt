package cc.machado.audioblackbox.audio

import cc.machado.audioblackbox.settings.SaveAudioFormat

/** Internal boundary for a future capture integration. No UI or service constructs this yet. */
internal class MemoryFormatSwitchCoordinator(
    initial: MemorySession,
    private val sessions: SessionFactory,
    private val inputs: InputTransitionFactory,
    private val commitPreference: (MemoryProfile) -> Unit,
) {
    data class MemoryProfile(val format: SaveAudioFormat, val config: AudioConfig)
    enum class GapReason { MICROPHONE_RECREATED, INTERRUPTION }
    enum class OfferResult { ACCEPTED, REFUSED, GAP_REFUSED }
    enum class SaveFailure { STORAGE, TIMEOUT, SESSION_RESET, ENCODER, CLEANUP, OTHER }
    sealed interface SaveResult {
        data object Saved : SaveResult
        data class Failed(val reason: SaveFailure) : SaveResult
    }

    /** All methods except [saveCatchingUp], [discard] and [isDrained] must be capture-safe. */
    interface MemorySession {
        val profile: MemoryProfile
        /** Audible samples currently retained, excluding capture already lapped or cut. */
        val retainedSamples48k: Long
        /** At most one 48 kHz sample of floor-rounding loss per prior PCM format segment. */
        val catchUpRoundingTolerance48k: Long get() = 0L
        fun offerFrame(pcm: ByteArray, offset: Int, length: Int, captureEndNanos: Long): OfferResult
        fun offerGap(durationSamples48k: Long, reason: GapReason): Boolean
        /** Seal admission at [captureEndSample48k]; must not wait for codec or disk. */
        fun sealAt(captureEndSample48k: Long): Boolean
        /** Called off capture, may block until the old codec drains and the file is complete. */
        fun saveCatchingUp(
            displayName: String,
            sourceDrained: () -> Boolean,
            freezeWhenCaughtUp: (Long) -> Long?,
        ): SaveResult
        fun isDrained(): Boolean
        /** Stop capture/codec ownership but keep retained audio available for retry. */
        fun close()
        /** True only after retained packets and pending PCM have actually been erased. */
        fun discard(): Boolean
    }

    /** Prepare a fresh memory and worker off capture; no prior session may share its store. */
    fun interface SessionFactory { fun prepare(profile: MemoryProfile): MemorySession }
    class PreparedInput(
        val microphoneRecreated: Boolean,
        private val activateAction: () -> Boolean = { true },
        private val commitTurnAction: () -> Unit = {},
        private val releaseAction: () -> Unit = {},
    ) {
        private val stateLock = Any()
        private var released = false
        private var committed = false
        fun activate(): Boolean = synchronized(stateLock) {
            if (released) false else activateAction()
        }
        /** Only an atomic handoff; no microphone call or allocation under capture's lock. */
        fun commitTurn() = synchronized(stateLock) {
            check(!released) { "Prepared microphone was released" }
            commitTurnAction()
            committed = true
        }
        fun release() = synchronized(stateLock) {
            if (!released) {
                released = true
                if (!committed) releaseAction()
            }
        }
    }
    /** Stage the new AudioRecord off capture; failure here must leave the old route running. */
    fun interface InputTransitionFactory {
        fun prepare(old: MemoryProfile, new: MemoryProfile): PreparedInput
    }

    sealed interface SwitchResult {
        data object AlreadySelected : SwitchResult
        data class Switched(val boundarySample48k: Long, val fileCreated: Boolean) : SwitchResult
        data class FailedBeforeTurn(val reason: Reason) : SwitchResult
        data class OldMemoryRetained(val boundarySample48k: Long, val reason: Reason) : SwitchResult
    }
    enum class Reason { PREPARE_SESSION, PREPARE_INPUT, OLD_SEAL, SAVE, PREFERENCE, CLEANUP,
        RETAINED_OLD_MEMORY, SWITCH_IN_PROGRESS, CANCELLED }
    sealed interface FrameResult {
        data class Routed(val profile: MemoryProfile, val endSample48k: Long) : FrameResult
        data class Refused(val profile: MemoryProfile, val reason: OfferResult) : FrameResult
        data class StaleInput(val profile: MemoryProfile) : FrameResult
    }
    class ReadIdentity internal constructor(
        internal val session: MemorySession,
        val profile: MemoryProfile,
    )
    sealed interface RetryResult {
        data object NothingToRetry : RetryResult
        data object PreferenceStillPending : RetryResult
        data object SavedOldFile : RetryResult
        data object ReleasedWithoutFile : RetryResult
        data class Failed(val reason: SaveFailure) : RetryResult
    }

    private data class Active(val session: MemorySession,
        var capturedSamples48k: Long = 0L, var capturedFrames: Long = 0L) {
        var readIdentity = ReadIdentity(session, session.profile)
    }
    private data class Retained(val session: MemorySession, val boundarySample48k: Long,
        var needsFile: Boolean)
    private val lock = Any()
    private var active = Active(initial)
    private var retained: Retained? = null
    private var pendingPreference: MemoryProfile? = null
    private var switching = false
    private var retrying = false
    @Volatile private var cancelRequested = false
    @Volatile private var preparedInputInFlight: PreparedInput? = null
    private var pendingMicrophoneGap = false
    private var lastOldFrameEndNanos: Long? = null
    private var lastFrameEndNanos: Long? = null
    private var microphoneGapSamples48k = 0L
    private var interruptionGapSamples48k = 0L
    private var discardedMicrophoneFrames = 0L
    private var discardedMicrophoneBytes = 0L

    val profile: MemoryProfile get() = synchronized(lock) { active.session.profile }
    val activeSession: MemorySession get() = synchronized(lock) { active.session }
    val capturedSamples48k: Long get() = synchronized(lock) { active.capturedSamples48k }
    val hasRetainedOldMemory: Boolean get() = synchronized(lock) { retained != null }
    val pendingPreferenceProfile: MemoryProfile? get() = synchronized(lock) { pendingPreference }
    val savingToSwitch: Boolean get() = synchronized(lock) { switching }
    val totalMicrophoneGapSamples48k: Long get() = synchronized(lock) { microphoneGapSamples48k }
    val totalInterruptionGapSamples48k: Long get() = synchronized(lock) { interruptionGapSamples48k }
    val totalDiscardedMicrophoneFrames: Long get() = synchronized(lock) { discardedMicrophoneFrames }
    val totalDiscardedMicrophoneBytes: Long get() = synchronized(lock) { discardedMicrophoneBytes }

    /** Stop never waits for a disk write: reject a late turn and release its staged microphone. */
    fun requestStop() {
        cancelRequested = true
        preparedInputInFlight?.release()
    }

    /** Capture this before starting a blocking microphone read, not after it returns. */
    fun beginRead(): ReadIdentity = synchronized(lock) {
        val current = active
        val profile = current.session.profile
        if (current.readIdentity.profile != profile)
            current.readIdentity = ReadIdentity(current.session, profile)
        current.readIdentity
    }

    private fun samePcmFormat(left: AudioConfig, right: AudioConfig): Boolean =
        left.sampleRateHz == right.sampleRateHz && left.channelCount == right.channelCount &&
            left.encoding == right.encoding

    /** A phone interruption advances the same timeline without creating PCM. */
    fun recordInterruption(durationSamples48k: Long): Boolean = synchronized(lock) {
        if (durationSamples48k < 0 || !active.session.offerGap(durationSamples48k, GapReason.INTERRUPTION))
            return@synchronized false
        active.capturedSamples48k += durationSamples48k
        interruptionGapSamples48k += durationSamples48k
        true
    }

    /** One complete AudioRecord read enters under this short lock; no codec, disk or IPC here. */
    fun routeFrame(read: ReadIdentity, pcm: ByteArray, offset: Int, length: Int,
        captureStartNanos: Long, captureEndNanos: Long): FrameResult =
        checkNotNull(routeFrameInternal(read, pcm, offset, length, captureStartNanos,
            captureEndNanos, report = true))

    /** Capture hot path does not allocate a result object for every microphone read. */
    fun routeFrameFast(read: ReadIdentity, pcm: ByteArray, offset: Int, length: Int,
        captureStartNanos: Long, captureEndNanos: Long) {
        routeFrameInternal(read, pcm, offset, length, captureStartNanos, captureEndNanos,
            report = false)
    }

    private fun routeFrameInternal(read: ReadIdentity, pcm: ByteArray, offset: Int, length: Int,
        captureStartNanos: Long, captureEndNanos: Long, report: Boolean): FrameResult? = synchronized(lock) {
        require(captureEndNanos >= captureStartNanos)
        val current = active
        if (read.session !== current.session || read.profile != current.session.profile) {
            // The read began before the turn. Identical microphone formats can safely enter the
            // new memory; a recreated microphone or changed PCM format cannot be relabelled.
            if (pendingMicrophoneGap || !samePcmFormat(read.profile.config,
                    current.session.profile.config)) {
                val oldConfig = read.profile.config
                val lostSamples = length.toLong() / oldConfig.bytesPerFrame * 48_000L /
                    oldConfig.sampleRateHz
                if (lostSamples > 0 && !current.session.offerGap(lostSamples,
                        GapReason.MICROPHONE_RECREATED))
                    return@synchronized if (report) FrameResult.Refused(current.session.profile,
                        OfferResult.GAP_REFUSED) else null
                current.capturedSamples48k += lostSamples
                microphoneGapSamples48k += lostSamples
                discardedMicrophoneFrames++
                discardedMicrophoneBytes += length
                lastOldFrameEndNanos = captureEndNanos
                return@synchronized if (report) FrameResult.StaleInput(read.profile) else null
            }
        }
        val config = current.session.profile.config
        require(length > 0 && length % config.bytesPerFrame == 0)
        require(offset >= 0 && offset <= pcm.size - length)
        if (pendingMicrophoneGap) {
            val lostNanos = (captureStartNanos - (lastOldFrameEndNanos ?: captureStartNanos))
                .coerceAtLeast(0)
            val lostSamples = lostNanos / 1_000_000_000L * 48_000L +
                lostNanos % 1_000_000_000L * 48_000L / 1_000_000_000L
            if (lostSamples > 0 && !current.session.offerGap(lostSamples, GapReason.MICROPHONE_RECREATED))
                return@synchronized if (report) FrameResult.Refused(current.session.profile,
                    OfferResult.GAP_REFUSED) else null
            current.capturedSamples48k += lostSamples
            microphoneGapSamples48k += lostSamples
            pendingMicrophoneGap = false
        }
        val frames = length / config.bytesPerFrame
        val previousSamples = current.capturedFrames * 48_000L / config.sampleRateHz
        current.capturedFrames += frames
        val duration48k = current.capturedFrames * 48_000L / config.sampleRateHz - previousSamples
        val offered = current.session.offerFrame(pcm, offset, length, captureEndNanos)
        current.capturedSamples48k += duration48k // refused capture still consumes real time
        lastFrameEndNanos = captureEndNanos
        if (!report) null else if (offered == OfferResult.ACCEPTED)
            FrameResult.Routed(current.session.profile, current.capturedSamples48k)
        else FrameResult.Refused(current.session.profile, offered)
    }

    /** Runs on a control worker. The old session stays active until its saver catches capture. */
    fun switchTo(next: MemoryProfile, oldDisplayName: String): SwitchResult {
        val old: MemorySession
        synchronized(lock) {
            if (cancelRequested) return SwitchResult.FailedBeforeTurn(Reason.CANCELLED)
            if (retained != null || pendingPreference != null)
                return SwitchResult.FailedBeforeTurn(Reason.RETAINED_OLD_MEMORY)
            if (switching) return SwitchResult.FailedBeforeTurn(Reason.SWITCH_IN_PROGRESS)
            if (active.session.profile == next) return SwitchResult.AlreadySelected
            switching = true
            old = active.session
        }
        var replacement: MemorySession? = null
        var turnedAt: Long? = null
        var preferenceFailed = false
        var preferenceAttempted = false
        var sealFailed = false
        var activationFailed = false
        var preparedInput: PreparedInput? = null
        try {
            replacement = try { sessions.prepare(next) }
            catch (_: Throwable) { return SwitchResult.FailedBeforeTurn(Reason.PREPARE_SESSION) }
            if (cancelRequested) return SwitchResult.FailedBeforeTurn(Reason.CANCELLED)
            if (replacement.profile != next)
                return SwitchResult.FailedBeforeTurn(Reason.PREPARE_SESSION)
            val prepared = try { inputs.prepare(old.profile, next).also { preparedInput = it } }
            catch (_: Throwable) { return SwitchResult.FailedBeforeTurn(Reason.PREPARE_INPUT) }
            preparedInputInFlight = prepared
            if (cancelRequested) return SwitchResult.FailedBeforeTurn(Reason.CANCELLED)
            var inputActivated = false
            fun activateForTurn(): Boolean {
                if (cancelRequested) return false
                if (inputActivated) return true
                val activated = try { prepared.activate() } catch (_: Throwable) { false }
                if (activated) inputActivated = true else activationFailed = true
                return activated
            }

            // A subsecond old session has no useful file. Decide under the same frame lock so
            // another frame cannot cross the one-second boundary while the decision is made.
            val shortCandidate = synchronized(lock) {
                !cancelRequested && active.session === old && old.retainedSamples48k < 48_000L
            }
            if (shortCandidate && !activateForTurn())
                return SwitchResult.FailedBeforeTurn(Reason.PREPARE_INPUT)
            var attemptedShort = false
            synchronized(lock) {
                if (!cancelRequested && active.session === old && old.retainedSamples48k < 48_000L) {
                    attemptedShort = true
                    turnedAt = turnLocked(old, checkNotNull(replacement), prepared,
                        active.capturedSamples48k)
                }
            }
            if (attemptedShort && turnedAt == null)
                return SwitchResult.FailedBeforeTurn(Reason.OLD_SEAL)
            if (turnedAt != null) {
                preferenceFailed = !commitAfterTurn(next)
                if (preferenceFailed)
                    return retainOld(old, checkNotNull(turnedAt), Reason.PREFERENCE, false)
                return try {
                    old.close()
                    check(old.discard()) { "Old memory discard timed out" }
                    synchronized(lock) { retained = null }
                    SwitchResult.Switched(checkNotNull(turnedAt), false)
                }
                catch (_: Throwable) { retainOld(old, checkNotNull(turnedAt), Reason.CLEANUP, false) }
            }

            val outcome = try {
                old.saveCatchingUp(oldDisplayName, old::isDrained) { copiedEnd ->
                    if (cancelRequested) error("Memory switch cancelled by Stop")
                    val closeEnough = synchronized(lock) {
                        val encoderDelay = if (old.profile.format == SaveAudioFormat.OPUS) 1_920L
                            else old.catchUpRoundingTolerance48k
                        active.session === old && copiedEnd >= active.capturedSamples48k - encoderDelay
                    }
                    if (!closeEnough) return@saveCatchingUp null
                    if (!activateForTurn()) error("Prepared input activation failed")
                    val boundary = synchronized(lock) {
                        if (turnedAt != null) return@synchronized turnedAt
                        // 44.1 kHz Opus can hold 1,272 samples until EOS; the worker
                        // drains this bounded lookahead after the atomic seal.
                        val encoderDelay = if (old.profile.format == SaveAudioFormat.OPUS) 1_920L
                            else old.catchUpRoundingTolerance48k
                        if (active.session !== old ||
                            copiedEnd < active.capturedSamples48k - encoderDelay)
                            return@synchronized null
                        turnLocked(old, checkNotNull(replacement), prepared, active.capturedSamples48k)
                            .also { if (it == null) sealFailed = true else turnedAt = it }
                    }
                    if (sealFailed) error("Old memory seal failed")
                    boundary
                }
            } catch (_: Throwable) { SaveResult.Failed(SaveFailure.OTHER) }
            val boundary = turnedAt
            if (cancelRequested) return SwitchResult.FailedBeforeTurn(Reason.CANCELLED)
            if (boundary == null) return SwitchResult.FailedBeforeTurn(
                if (outcome == SaveResult.Failed(SaveFailure.CLEANUP)) Reason.CLEANUP
                else if (activationFailed) Reason.PREPARE_INPUT
                else if (sealFailed) Reason.OLD_SEAL else Reason.SAVE)
            if (!preferenceAttempted) {
                preferenceAttempted = true
                preferenceFailed = !commitAfterTurn(next)
            }
            if (preferenceFailed) return retainOld(old, boundary, Reason.PREFERENCE,
                outcome is SaveResult.Failed)
            if (outcome is SaveResult.Failed) return retainOld(old, boundary, Reason.SAVE, true)
            return try {
                old.close()
                check(old.discard()) { "Old memory discard timed out" }
                synchronized(lock) { retained = null }
                SwitchResult.Switched(boundary, true)
            }
            catch (_: Throwable) { retainOld(old, boundary, Reason.CLEANUP, false) }
        } catch (_: Throwable) {
            val boundary = turnedAt
            if (boundary != null && !preferenceAttempted)
                synchronized(lock) { pendingPreference = next }
            return if (boundary == null) SwitchResult.FailedBeforeTurn(
                if (activationFailed) Reason.PREPARE_INPUT
                else if (sealFailed) Reason.OLD_SEAL else Reason.SAVE)
                else retainOld(old, boundary, Reason.SAVE, true)
        } finally {
            synchronized(lock) { switching = false }
            preparedInputInFlight = null
            if (turnedAt == null) {
                runCatching { preparedInput?.release() }
                runCatching { replacement?.close() }
                runCatching { replacement?.discard() }
            }
        }
    }

    /** Retry writes a separate old-format file; a failed retry keeps the old memory pinned. */
    fun retryRetainedOld(displayName: String): RetryResult {
        val pending = synchronized(lock) {
            if (switching || retrying) return RetryResult.Failed(SaveFailure.OTHER)
            val value = retained
            if (value == null && pendingPreference == null) return RetryResult.NothingToRetry
            retrying = true
            value
        }
        try {
            val preference = synchronized(lock) { pendingPreference }
            if (preference != null && !commitAfterTurn(preference))
                return RetryResult.PreferenceStillPending
            if (pending == null) return RetryResult.ReleasedWithoutFile
            val savedNow = pending.needsFile
            if (savedNow) {
                val outcome = try {
                    pending.session.saveCatchingUp(displayName, pending.session::isDrained) {
                        pending.boundarySample48k
                    }
                } catch (_: Throwable) { SaveResult.Failed(SaveFailure.OTHER) }
                if (outcome is SaveResult.Failed) return RetryResult.Failed(outcome.reason)
                synchronized(lock) { pending.needsFile = false }
            }
            return try {
                pending.session.close()
                check(pending.session.discard()) { "Retained memory discard timed out" }
                synchronized(lock) { if (retained === pending) retained = null }
                if (savedNow) RetryResult.SavedOldFile else RetryResult.ReleasedWithoutFile
            } catch (_: Throwable) { RetryResult.Failed(SaveFailure.OTHER) }
        } finally {
            synchronized(lock) { retrying = false }
        }
    }

    /** Explicit user choice to abandon a retained old file after retry is no longer wanted. */
    fun discardRetainedOld(): Boolean {
        val pending = synchronized(lock) {
            if (switching || retrying) return false
            val value = retained ?: return false
            retrying = true
            value
        }
        return try {
            pending.session.close()
            check(pending.session.discard()) { "Retained memory discard timed out" }
            synchronized(lock) {
                if (retained === pending) retained = null
            }
            true
        } catch (_: Throwable) { false }
        finally { synchronized(lock) { retrying = false } }
    }

    /** Stop both generations without silently erasing audio retained for a separate file. */
    fun close(): Boolean {
        val pair = synchronized(lock) {
            if (switching || retrying) return false
            retrying = true
            active.session to retained?.session
        }
        return try {
            val activeClosed = runCatching { pair.first.close() }.isSuccess
            val oldClosed = pair.second?.let { runCatching { it.close() }.isSuccess } ?: true
            activeClosed && oldClosed
        } finally { synchronized(lock) { retrying = false } }
    }

    /** User Stop: erase both generations, retrying later if a codec is still terminating. */
    fun discardAll(): Boolean {
        val pair = synchronized(lock) {
            if (switching || retrying) return false
            retrying = true
            active.session to retained?.session
        }
        return try {
            pair.first.close()
            pair.second?.close()
            val currentGone = pair.first.discard()
            val oldGone = pair.second?.discard() ?: true
            if (currentGone && oldGone) synchronized(lock) { retained = null }
            currentGone && oldGone
        } catch (_: Throwable) { false }
        finally { synchronized(lock) { retrying = false } }
    }

    private fun turnLocked(old: MemorySession, replacement: MemorySession,
        input: PreparedInput, boundary: Long): Long? {
        if (cancelRequested) return null
        // Allocate both records before sealing, so OOM cannot strand sealed old audio.
        val nextActive = Active(replacement)
        val oldRetained = Retained(old, boundary, true)
        val sealed = try { old.sealAt(boundary) } catch (_: Throwable) { false }
        if (!sealed) return null
        // A concurrent Stop may have released the staged input. Never publish a replacement
        // whose microphone handoff was refused.
        input.commitTurn()
        retained = oldRetained
        active = nextActive
        pendingMicrophoneGap = input.microphoneRecreated
        lastOldFrameEndNanos = lastFrameEndNanos
        return boundary
    }

    private fun commitAfterTurn(profile: MemoryProfile): Boolean = try {
        commitPreference(profile)
        synchronized(lock) { pendingPreference = null }
        true
    } catch (_: Throwable) {
        synchronized(lock) { pendingPreference = profile }
        false
    }

    private fun retainOld(old: MemorySession, boundary: Long, reason: Reason,
        needsFile: Boolean): SwitchResult {
        synchronized(lock) { retained = Retained(old, boundary, needsFile) }
        return SwitchResult.OldMemoryRetained(boundary, reason)
    }
}
