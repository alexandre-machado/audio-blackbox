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
    enum class GapReason { MICROPHONE_RECREATED }
    enum class OfferResult { ACCEPTED, REFUSED, GAP_REFUSED }
    enum class SaveFailure { STORAGE, TIMEOUT, SESSION_RESET, ENCODER, OTHER }
    sealed interface SaveResult {
        data object Saved : SaveResult
        data class Failed(val reason: SaveFailure) : SaveResult
    }

    /** All methods except [saveCatchingUp], [discard] and [isDrained] must be capture-safe. */
    interface MemorySession {
        val profile: MemoryProfile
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
        fun discard()
    }

    /** Prepare a fresh memory and worker off capture; no prior session may share its store. */
    fun interface SessionFactory { fun prepare(profile: MemoryProfile): MemorySession }
    data class PreparedInput(val microphoneRecreated: Boolean)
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
        RETAINED_OLD_MEMORY, SWITCH_IN_PROGRESS }
    sealed interface FrameResult {
        data class Routed(val profile: MemoryProfile, val endSample48k: Long) : FrameResult
        data class Refused(val profile: MemoryProfile, val reason: OfferResult) : FrameResult
    }
    sealed interface RetryResult {
        data object NothingToRetry : RetryResult
        data object PreferenceStillPending : RetryResult
        data object SavedOldFile : RetryResult
        data object ReleasedWithoutFile : RetryResult
        data class Failed(val reason: SaveFailure) : RetryResult
    }

    private data class Active(val session: MemorySession,
        var capturedSamples48k: Long = 0L, var capturedFrames: Long = 0L)
    private data class Retained(val session: MemorySession, val boundarySample48k: Long,
        var needsFile: Boolean)
    private val lock = Any()
    private var active = Active(initial)
    private var retained: Retained? = null
    private var pendingPreference: MemoryProfile? = null
    private var switching = false
    private var retrying = false
    private var pendingMicrophoneGap = false
    private var lastOldFrameEndNanos: Long? = null
    private var lastFrameEndNanos: Long? = null

    val profile: MemoryProfile get() = synchronized(lock) { active.session.profile }
    val capturedSamples48k: Long get() = synchronized(lock) { active.capturedSamples48k }
    val hasRetainedOldMemory: Boolean get() = synchronized(lock) { retained != null }
    val pendingPreferenceProfile: MemoryProfile? get() = synchronized(lock) { pendingPreference }
    val savingToSwitch: Boolean get() = synchronized(lock) { switching }

    /** One complete AudioRecord read enters under this short lock; no codec, disk or IPC here. */
    fun routeFrame(pcm: ByteArray, offset: Int, length: Int,
        captureStartNanos: Long, captureEndNanos: Long): FrameResult = synchronized(lock) {
        require(captureEndNanos >= captureStartNanos)
        val current = active
        val config = current.session.profile.config
        require(length > 0 && length % config.bytesPerFrame == 0)
        require(offset >= 0 && offset <= pcm.size - length)
        if (pendingMicrophoneGap) {
            val lostNanos = (captureStartNanos - (lastOldFrameEndNanos ?: captureStartNanos))
                .coerceAtLeast(0)
            val lostSamples = lostNanos / 1_000_000_000L * 48_000L +
                lostNanos % 1_000_000_000L * 48_000L / 1_000_000_000L
            if (lostSamples > 0 && !current.session.offerGap(lostSamples, GapReason.MICROPHONE_RECREATED))
                return@synchronized FrameResult.Refused(current.session.profile, OfferResult.GAP_REFUSED)
            current.capturedSamples48k += lostSamples
            pendingMicrophoneGap = false
        }
        val frames = length / config.bytesPerFrame
        val previousSamples = current.capturedFrames * 48_000L / config.sampleRateHz
        current.capturedFrames += frames
        val duration48k = current.capturedFrames * 48_000L / config.sampleRateHz - previousSamples
        val offered = current.session.offerFrame(pcm, offset, length, captureEndNanos)
        current.capturedSamples48k += duration48k // refused capture still consumes real time
        lastFrameEndNanos = captureEndNanos
        if (offered == OfferResult.ACCEPTED)
            FrameResult.Routed(current.session.profile, current.capturedSamples48k)
        else FrameResult.Refused(current.session.profile, offered)
    }

    /** Runs on a control worker. The old session stays active until its saver catches capture. */
    fun switchTo(next: MemoryProfile, oldDisplayName: String): SwitchResult {
        val old: MemorySession
        synchronized(lock) {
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
        try {
            replacement = try { sessions.prepare(next) }
            catch (_: Exception) { return SwitchResult.FailedBeforeTurn(Reason.PREPARE_SESSION) }
            if (replacement.profile != next)
                return SwitchResult.FailedBeforeTurn(Reason.PREPARE_SESSION)
            val prepared = try { inputs.prepare(old.profile, next) }
            catch (_: Exception) { return SwitchResult.FailedBeforeTurn(Reason.PREPARE_INPUT) }

            // A subsecond old session has no useful file. Decide under the same frame lock so
            // another frame cannot cross the one-second boundary while the decision is made.
            var attemptedShort = false
            synchronized(lock) {
                if (active.session === old && active.capturedSamples48k < 48_000L) {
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
                return try { old.discard(); SwitchResult.Switched(checkNotNull(turnedAt), false) }
                catch (_: Exception) { retainOld(old, checkNotNull(turnedAt), Reason.CLEANUP, false) }
            }

            val outcome = try {
                old.saveCatchingUp(oldDisplayName, old::isDrained) { copiedEnd ->
                    val boundary = synchronized(lock) {
                        if (turnedAt != null) return@synchronized turnedAt
                        if (active.session !== old || copiedEnd < active.capturedSamples48k)
                            return@synchronized null
                        turnLocked(old, checkNotNull(replacement), prepared, active.capturedSamples48k)
                            .also { if (it == null) sealFailed = true else turnedAt = it }
                    }
                    if (boundary != null && !preferenceAttempted) {
                        preferenceAttempted = true
                        preferenceFailed = !commitAfterTurn(next)
                    }
                    boundary
                }
            } catch (_: Exception) { SaveResult.Failed(SaveFailure.OTHER) }
            val boundary = turnedAt
            if (boundary == null) return SwitchResult.FailedBeforeTurn(
                if (sealFailed) Reason.OLD_SEAL else Reason.SAVE)
            if (preferenceFailed) return retainOld(old, boundary, Reason.PREFERENCE,
                outcome is SaveResult.Failed)
            if (outcome is SaveResult.Failed) return retainOld(old, boundary, Reason.SAVE, true)
            return try { old.discard(); SwitchResult.Switched(boundary, true) }
            catch (_: Exception) { retainOld(old, boundary, Reason.CLEANUP, false) }
        } finally {
            synchronized(lock) { switching = false }
            if (turnedAt == null) runCatching { replacement?.discard() }
        }
    }

    /** Retry writes a separate old-format file; a failed retry keeps the old memory pinned. */
    fun retryRetainedOld(displayName: String): RetryResult {
        val pending = synchronized(lock) {
            if (switching || retrying) return RetryResult.Failed(SaveFailure.OTHER)
            val value = retained ?: return RetryResult.NothingToRetry
            retrying = true
            value
        }
        try {
            val preference = synchronized(lock) { pendingPreference }
            if (preference != null && !commitAfterTurn(preference))
                return RetryResult.PreferenceStillPending
            val savedNow = pending.needsFile
            if (savedNow) {
                val outcome = try {
                    pending.session.saveCatchingUp(displayName, pending.session::isDrained) {
                        pending.boundarySample48k
                    }
                } catch (_: Exception) { SaveResult.Failed(SaveFailure.OTHER) }
                if (outcome is SaveResult.Failed) return RetryResult.Failed(outcome.reason)
                synchronized(lock) { pending.needsFile = false }
            }
            return try {
                pending.session.discard()
                synchronized(lock) { if (retained === pending) retained = null }
                if (savedNow) RetryResult.SavedOldFile else RetryResult.ReleasedWithoutFile
            } catch (_: Exception) { RetryResult.Failed(SaveFailure.OTHER) }
        } finally {
            synchronized(lock) { retrying = false }
        }
    }

    private fun turnLocked(old: MemorySession, replacement: MemorySession,
        input: PreparedInput, boundary: Long): Long? {
        val sealed = try { old.sealAt(boundary) } catch (_: Exception) { false }
        if (!sealed) return null
        active = Active(replacement)
        pendingMicrophoneGap = input.microphoneRecreated
        lastOldFrameEndNanos = lastFrameEndNanos
        return boundary
    }

    private fun commitAfterTurn(profile: MemoryProfile): Boolean = try {
        commitPreference(profile)
        synchronized(lock) { pendingPreference = null }
        true
    } catch (_: Exception) {
        synchronized(lock) { pendingPreference = profile }
        false
    }

    private fun retainOld(old: MemorySession, boundary: Long, reason: Reason,
        needsFile: Boolean): SwitchResult {
        synchronized(lock) { retained = Retained(old, boundary, needsFile) }
        return SwitchResult.OldMemoryRetained(boundary, reason)
    }
}
