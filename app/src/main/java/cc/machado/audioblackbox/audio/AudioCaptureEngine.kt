package cc.machado.audioblackbox.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioDeviceInfo
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport

/** Observable lifecycle of [AudioCaptureEngine]. Consumed by onboarding/foreground-service
 * (Module 2) and the UI fill-state display (Module 4). */
sealed interface CaptureState {
    /** Never started, or cleanly stopped. No `AudioRecord` held. */
    data object Idle : CaptureState

    /** Actively reading microphone audio into the ring buffer. */
    data object Recording : CaptureState

    /** `AudioRecord` still open, but reads are not being written into the ring buffer (e.g. a
     * phone call in progress). Set/cleared via [AudioCaptureEngine.pause]/[AudioCaptureEngine.resume]. */
    data object Paused : CaptureState

    /** Session and buffered audio remain active, but no microphone is delivering PCM. */
    data object Recovering : CaptureState

    /** Capture cannot continue. [reason] disambiguates why; the engine always releases
     * `AudioRecord` before entering this state. */
    data class Error(val reason: CaptureErrorReason, val message: String) : CaptureState
}

/**
 * A completed [AudioCaptureEngine.pause]/[AudioCaptureEngine.resume] cycle, recorded as
 * wall-clock boundaries rather than a duration alone so a consumer (Module 3's export gap
 * handler) can place the injected silence at the right offset in the exported timeline, not
 * just size it correctly. Exposed as data on [AudioCaptureEngine.gaps] -- deliberately not
 * something the foreground service tracks privately, since the engine is the only thing that
 * knows exactly when writes stopped/resumed being written into the ring buffer.
 */
data class PauseGap(val startTimestampMillis: Long, val endTimestampMillis: Long) {
    val durationMillis: Long get() = endTimestampMillis - startTimestampMillis
}

/** Outcome of [AudioCaptureEngine.switchConfig] (issue #272). */
sealed interface SwitchConfigResult {
    /** The new config took effect: `activeConfig` updated, and the live buffer resized (if any). */
    data object Applied : SwitchConfigResult

    /** Refused before touching anything -- see [AudioCaptureEngine.switchConfig]'s doc. */
    data class BufferResizeRefused(val outcome: ResizeOutcome.Refused) : SwitchConfigResult
}

/** Why [CaptureState.Error] happened, so callers can decide whether retrying makes sense. */
enum class CaptureErrorReason {
    /** `AudioRecord.getMinBufferSize` returned an error for this [AudioConfig]. */
    UNSUPPORTED_CONFIG,

    /** `AudioRecord` was constructed but never reached `STATE_INITIALIZED`. */
    AUDIO_RECORD_INIT_FAILED,

    /** `AudioRecord.read()` returned `ERROR_INVALID_OPERATION`. */
    READ_INVALID_OPERATION,

    /** `AudioRecord.read()` returned `ERROR_BAD_VALUE`. */
    READ_BAD_VALUE,

    /** `AudioRecord.read()` returned `ERROR_DEAD_OBJECT` (server process died). */
    READ_DEAD_OBJECT,

    /** `AudioRecord.read()` returned an error code not covered above. */
    READ_UNKNOWN_ERROR,

    /** Pre-allocating the ring buffer's backing array threw `OutOfMemoryError`. */
    BUFFER_ALLOCATION_FAILED,

    /** The OS refused to promote the hosting service to a foreground service (a
     * `SecurityException` from `Service.startForeground`, e.g. a while-in-use eligibility gate
     * this start attempt did not satisfy -- see issue #267/#275) *before* [AudioCaptureEngine.start]
     * ever ran. Reported via [AudioCaptureEngine.reportForegroundPromotionRefused], not raised
     * from inside this class. */
    FOREGROUND_SERVICE_PROMOTION_REFUSED,

    /** An unexpected `Throwable` escaped the capture thread's read/write step -- something other
     * than `AudioRecord.read()` returning a negative error code (issue #344). Before this reason
     * existed, such a throwable propagated through `captureLoop`'s `finally` with nothing having
     * set [CaptureState.Error], so the engine fell back to [CaptureState.Idle] and looked
     * indistinguishable from "capture was never started" -- this reason is what lets a downstream
     * consumer (e.g. an export failure) tell the two apart. */
    UNEXPECTED_CAPTURE_FAILURE,
}

/** One physical gap, measured from the first missing read until actual PCM resumes. */
data class AudioInputRecoveryReport(
    val reason: String,
    val beforeType: Int?,
    val afterType: Int?,
    val attempts: Int,
    val durationMillis: Long,
    val resumed: Boolean,
) {
    fun diagnostic(): String = "recovery_reason=$reason before_type=${beforeType ?: "none"} " +
        "after_type=${afterType ?: "none"} attempts=$attempts gap_ms=$durationMillis " +
        "result=${if (resumed) "resumed" else "stopped"}"
}

/**
 * Opens `AudioRecord` on a dedicated thread and feeds a [RingBuffer] sized from [config].
 *
 * Callers must hold `RECORD_AUDIO` before calling [start]; this class does not request
 * permissions itself (see `cc.machado.audioblackbox.permissions`).
 *
 * [start]/[stop] are idempotent: calling either while already in the target state is a no-op.
 * The ring buffer is allocated lazily inside [start] (not at construction) specifically so an
 * `OutOfMemoryError` on a low-memory device surfaces as [CaptureState.Error] through [state]
 * rather than crashing construction. `AudioRecord` is always released before this class leaves
 * the Recording/Paused states, whether via [stop] or a read error, so there is no leak across
 * start/stop cycles.
 */
class AudioCaptureEngine(
    private val config: AudioConfig = AudioConfig(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val audioRecordFactory: (AudioConfig, Int) -> AudioRecord = ::createAudioRecord,
    // Issue #322: the same kind of seam `audioRecordFactory` already is, for the *other* framework
    // call this class makes. `AudioRecord.getMinBufferSize` is static, and Mockito's static mocks
    // are thread-local -- so a JVM test could only ever mock it for calls made on the test thread,
    // which left the capture thread's own format-swap path (`captureLoop`, the one that decides
    // whether `buffer.setFormat` may advance) structurally untestable at Tier 0. That is exactly
    // how the mislabelling this issue is about went unnoticed. Routing the lookup through a
    // function makes both call sites reachable from a test on any thread.
    private val minBufferSizeProvider: (AudioConfig) -> Int = ::defaultMinBufferSize,
    // Issue #344: the seam that lets a JVM test force-inject and observe a logged failure without
    // depending on `android.util.Log`, which is an unmocked framework stub under plain JUnit (see
    // `minBufferSizeProvider`'s doc above for the same "this repo has no Robolectric" constraint).
    // The production default (`::defaultCaptureFailureLogger`) is the same `Log.e` call sites
    // elsewhere in the app already use (e.g. `RecorderService`'s `Log.w`); this is not a new,
    // parallel logging channel for #346 to have to special-case, only this class's own seam for
    // reaching it testably.
    private val captureFailureLogger: (String, Throwable) -> Unit = ::defaultCaptureFailureLogger,
    private val captureNanoTime: () -> Long = android.os.SystemClock::elapsedRealtimeNanos,
    private val recoveryEnabled: Boolean = false,
    private val recoveryAllowed: () -> Boolean = { true },
    private val recoveryLogger: (AudioInputRecoveryReport) -> Unit = {},
    private val readStallTimeoutMillis: Long = 1_500L,
    private val zeroReadTimeoutMillis: Long = 1_000L,
    private val retryDelayMillis: (Int) -> Long = { attempt ->
        if (attempt <= 5) RETRY_DELAYS_MS[attempt - 1]
        else (2_000L + (attempt - 6).coerceAtMost(3) * 1_000L)
    },
    private val elapsedRealtimeNanos: () -> Long = android.os.SystemClock::elapsedRealtimeNanos,
) {
    private val _state = MutableStateFlow<CaptureState>(CaptureState.Idle)
    val state: StateFlow<CaptureState> = _state.asStateFlow()

    // Completed pause/resume cycles for the *current* session, oldest first. Reset to empty by
    // start() so a new session never carries a stale gap from a previous one forward (see
    // start()). Written only inside `synchronized(lock)`, from pause()/resume()/start().
    private val _gaps = MutableStateFlow<List<PauseGap>>(emptyList())
    val gaps: StateFlow<List<PauseGap>> = _gaps.asStateFlow()

    // Live microphone input level in 0f..1f, recomputed from the PCM of every read() (see
    // captureLoop). Written only from the capture thread; MutableStateFlow's setter is thread-safe
    // and conflates for a slow collector, so the UI reads whatever the most recent block measured
    // without the capture loop ever blocking on it.
    //
    // Forced back to 0f whenever audio is not reaching the ring buffer -- paused, stopped, or
    // errored. That is the honesty requirement this exists for: the meter must read empty exactly
    // when nothing is being captured, including while another app holds the microphone.
    private val _inputLevel = MutableStateFlow(0f)
    val inputLevel: StateFlow<Float> = _inputLevel.asStateFlow()
    /** Signals a real AudioRecord replacement so observers query the new session's route. */
    private val _recorderRevision = MutableStateFlow(0L)
    internal val recorderRevision: StateFlow<Long> = _recorderRevision.asStateFlow()
    private val _inputReturnedToDevice = MutableStateFlow(false)
    val inputReturnedToDevice: StateFlow<Boolean> = _inputReturnedToDevice.asStateFlow()
    @Volatile private var audioInputRegistry: AudioInputRegistry? = null
    @Volatile private var preferredInputBeforeStart: ((AudioRecord, String) -> Unit)? = null
    private val pendingRouteLoss = AtomicReference<Int?>(null)
    private val inputAvailableNotice = java.util.concurrent.atomic.AtomicBoolean(false)
    private val recoveryWait = Object()
    @Volatile private var permissionDeniedDuringRecovery = false
    @Volatile private var inputAwaitingPcm = false

    /** Device-removal callback only requests recovery; the capture thread owns recorder changes. */
    fun notifyInputRouteLost(type: Int) {
        if (!recoveryEnabled || !cc.machado.audioblackbox.BuildConfig.IS_TEST_VERSION) return
        pendingRouteLoss.set(type)
        synchronized(recoveryWait) { recoveryWait.notifyAll() }
    }

    /** A newly attached input wakes a slow retry without waiting for its backoff to expire. */
    fun notifyInputAvailable() {
        if (!recoveryEnabled || !cc.machado.audioblackbox.BuildConfig.IS_TEST_VERSION) return
        inputAvailableNotice.set(true)
        synchronized(recoveryWait) { recoveryWait.notifyAll() }
    }

    internal fun installAudioInputRegistry(registry: AudioInputRegistry?) {
        check(cc.machado.audioblackbox.BuildConfig.IS_TEST_VERSION || registry == null)
        audioInputRegistry = registry
    }

    internal fun installPreferredInputBeforeStart(applier: ((AudioRecord, String) -> Unit)?) {
        check(cc.machado.audioblackbox.BuildConfig.IS_TEST_VERSION || applier == null)
        preferredInputBeforeStart = applier
    }

    private fun applyPreferredInputBeforeStart(record: AudioRecord, trigger: String) {
        if (!cc.machado.audioblackbox.BuildConfig.IS_TEST_VERSION) return
        preferredInputBeforeStart?.invoke(record, trigger)
    }

    /**
     * Applies a preferred input device directly on the currently open AudioRecord without
     * reopening it or touching the capture session. Runs off the capture thread and takes no
     * lock the capture loop waits on.
     */
    internal fun setPreferredInputDevice(device: AudioDeviceInfo?): AudioInputApplyResult {
        if (!cc.machado.audioblackbox.BuildConfig.IS_TEST_VERSION) {
            return AudioInputApplyResult.NoActiveRecorder
        }
        val record = audioRecord ?: return AudioInputApplyResult.NoActiveRecorder
        return try {
            AudioInputApplyResult.Applied(record.setPreferredDevice(device))
        } catch (failure: Throwable) {
            AudioInputApplyResult.Failed(failure.javaClass.simpleName)
        }
    }

    internal fun currentAudioRecord(): AudioRecord? =
        if (cc.machado.audioblackbox.BuildConfig.IS_TEST_VERSION) audioRecord else null

    internal fun clearInputReturnedToDevice() {
        _inputReturnedToDevice.value = false
    }

    // Guards state transitions and the fields below. Only `write()`-equivalent work (the
    // capture loop's read/write) happens outside this lock, on the dedicated capture thread.
    private val lock = Any()

    @Volatile private var audioRecord: AudioRecord? = null
    @Volatile private var captureThread: Thread? = null

    // Written only inside `synchronized(lock)` (start()/captureLoop's finally), but read from
    // arbitrary caller threads by snapshot() without taking `lock` (export/UI call this from
    // their own threads, and routing every snapshot() through `lock` would serialize them behind
    // whatever the capture thread is doing). @Volatile is sufficient -- not a full lock -- because
    // the only cross-thread requirement here is that a write to this reference by the capture
    // thread become visible to a reader thread; RingBuffer itself is independently thread-safe
    // (its own intrinsic lock guards `write`/`snapshot`), so there is no multi-field invariant
    // between `ringBuffer` and other fields that a reader needs a consistent view of.
    @Volatile private var ringBuffer: RingBuffer? = null
    private fun readableRing(): RingBuffer? = when (val session =
        if (cc.machado.audioblackbox.BuildConfig.IS_TEST_VERSION)
            memoryCoordinator?.activeSession else null) {
        is PcmMemorySession -> session.ring
        is OpusMemorySession -> null
        else -> ringBuffer
    }
    /** Installed only by the test-version Opus path before capture starts. */
    @Volatile private var memoryCoordinator: MemoryFormatSwitchCoordinator? = null
    private var pcmCoordinatorFactory: ((RingBuffer) -> MemoryFormatSwitchCoordinator)? = null

    internal fun installPcmCoordinatorFactory(factory: ((RingBuffer) -> MemoryFormatSwitchCoordinator)?) {
        check(cc.machado.audioblackbox.BuildConfig.IS_TEST_VERSION)
        synchronized(lock) {
            check(_state.value !is CaptureState.Recording && _state.value !is CaptureState.Paused)
            pcmCoordinatorFactory = factory
        }
    }
    internal fun adoptMemorySessionRing() {
        check(cc.machado.audioblackbox.BuildConfig.IS_TEST_VERSION)
        val session = memoryCoordinator?.activeSession ?: return
        synchronized(lock) {
            ringBuffer = when (session) {
                is PcmMemorySession -> session.ring
                is OpusMemorySession -> session.bridgeRing
                else -> error("Unknown memory session")
            }
            opusMemorySession = session is OpusMemorySession
            automaticMemorySession = (session as? PcmMemorySession)?.automaticMemory == true
            activeConfig = session.profile.config
        }
    }

    internal fun installMemoryCoordinator(coordinator: MemoryFormatSwitchCoordinator?) {
        check(cc.machado.audioblackbox.BuildConfig.IS_TEST_VERSION)
        synchronized(lock) {
            check(_state.value !is CaptureState.Recording && _state.value !is CaptureState.Paused)
            memoryCoordinator = coordinator
        }
    }
    @Volatile private var automaticMemorySession = false
    @Volatile private var opusMemorySession = false

    @Volatile private var stopRequested = false
    @Volatile private var paused = false

    // Wall-clock start of the pause currently in progress, set by pause() and consumed by
    // resume() to close out a PauseGap. Only meaningful while `paused` is true; only ever
    // written/read inside `synchronized(lock)`.
    private var pauseStartMillis = 0L

    // Incremented under `lock` every time start() installs a new session. The capture thread's
    // own cleanup (captureLoop's `finally`) captures the generation it was started with and only
    // mutates `audioRecord`/`captureThread`/`ringBuffer`/`state` if that generation is still
    // current -- otherwise it means a newer start() has already superseded this thread, and
    // touching those fields would clobber the newer session (see PR #20 review, finding 2).
    private var generation = 0L

    // Set (under `lock`) by stop() to the thread it is about to join, and cleared by that
    // thread's own cleanup once done. @Volatile so start() can wait on it *without* holding
    // `lock` (joining while holding `lock` would deadlock against the capture thread's own
    // `synchronized(lock)` use in its `finally`). This closes the window where a start() arriving
    // between stop() releasing `lock` and the capture thread's `finally` completing would
    // otherwise see stale "still Recording" state and silently no-op instead of starting a new
    // session (see PR #20 review, finding 4).
    @Volatile private var teardownThread: Thread? = null

    private val pendingConfigSwitch = java.util.concurrent.atomic.AtomicReference<AudioConfig?>(null)
    private class PreparedMemoryMic(val record: AudioRecord, val config: AudioConfig,
        val scratch: ByteArray) {
        private val released = java.util.concurrent.atomic.AtomicBoolean(false)
        val handoffFinished = java.util.concurrent.CountDownLatch(1)
        fun releaseOnce() {
            if (released.compareAndSet(false, true)) {
                runCatching { record.stop() }
                runCatching { record.release() }
            }
            handoffFinished.countDown()
        }
    }
    private val pendingMemoryMic = java.util.concurrent.atomic.AtomicReference<PreparedMemoryMic?>(null)
    @Volatile private var lastMemoryMic: PreparedMemoryMic? = null
    private val memoryMicAdmissionOpen = java.util.concurrent.atomic.AtomicBoolean(false)
    private fun releasePendingMemoryMic() {
        pendingMemoryMic.getAndSet(null)?.releaseOnce()
    }

    @SuppressLint("MissingPermission")
    internal fun prepareMemoryInputTransition(old: AudioConfig, next: AudioConfig):
        MemoryFormatSwitchCoordinator.PreparedInput {
        check(cc.machado.audioblackbox.BuildConfig.IS_TEST_VERSION)
        check(memoryMicAdmissionOpen.get()) { "Capture is no longer accepting microphones" }
        // A prior quality turn can return before the capture thread takes its staged mic.
        // Wait on its handoff before sealing another memory; otherwise commitTurn would throw
        // after sealAt and leave a sealed session active until Stop.
        lastMemoryMic?.let { previous ->
            check(previous.handoffFinished.await(2, java.util.concurrent.TimeUnit.SECONDS)) {
                "Previous microphone handoff is still pending"
            }
            check(memoryMicAdmissionOpen.get()) { "Capture stopped during microphone handoff" }
        }
        if (old.sampleRateHz == next.sampleRateHz && old.channelCount == next.channelCount)
            return MemoryFormatSwitchCoordinator.PreparedInput(false)
        val minSize = minBufferSizeProvider(next)
        check(minSize > 0) { "New microphone format is unavailable" }
        val prepared = audioRecordFactory(next, minSize)
        if (prepared.state != AudioRecord.STATE_INITIALIZED) {
            prepared.release()
            error("New microphone could not initialize")
        }
        val mic = PreparedMemoryMic(prepared, next, ByteArray(minSize))
        return MemoryFormatSwitchCoordinator.PreparedInput(true,
            activateAction = {
                try {
                    applyPreferredInputBeforeStart(prepared, "memory_transition")
                    prepared.startRecording()
                    prepared.recordingState == AudioRecord.RECORDSTATE_RECORDING
                } catch (_: Throwable) { false }
            },
            commitTurnAction = {
                check(memoryMicAdmissionOpen.get() && !stopRequested && captureThread?.isAlive == true) {
                    "Capture thread is no longer accepting microphones"
                }
                lastMemoryMic = mic
                if (!pendingMemoryMic.compareAndSet(null, mic)) {
                    lastMemoryMic = null
                    error("Microphone handoff already pending")
                }
                if (!memoryMicAdmissionOpen.get() || stopRequested) {
                    pendingMemoryMic.compareAndSet(mic, null)
                    error("Capture stopped during microphone handoff")
                }
            },
            releaseAction = { mic.releaseOnce() })
    }

    /** Active capture configuration (may be updated across presets without resetting buffer, issue #194). */
    var activeConfig: AudioConfig = config
        private set

    /** The buffer the capture thread is writing into, or `null` before the first [start] or
     * after [stop] (see [RingBuffer.clear] -- capture is not considered stopped until the raw
     * PCM is unreachable through this method). */
    fun snapshot(durationMillis: Long): AudioSnapshot? = readableRing()?.snapshot(durationMillis)

    /** Stream offset of the write head, or `null` before the first [start] or after [stop]. */
    fun writeCursor(): Long? = readableRing()?.writeCursor()

    /** Stream offset of the oldest byte a save may contain (the later of the oldest byte still
     * buffered and the export floor, issue #410), or `null` before the first [start] or after [stop]. */
    fun oldestCursor(): Long? = readableRing()?.oldestCursor()

    /**
     * Issue #410: returns a function that advances the export floor of the ring buffer that is
     * live *right now*, or `null` before the first [start] or after [stop]. Bound to the buffer
     * instance on purpose: a save fixes its window against one session's buffer, and if that
     * session is replaced (stop/start, retention rebuild) before the save commits, the advance must
     * land on the old, abandoned buffer (a harmless no-op) rather than on the new session's, whose
     * stream offsets mean something else entirely. Call it when the window is fixed, invoke it only
     * after the sink commit succeeded.
     */
    fun exportFloorAdvancer(): ((Long) -> Unit)? {
        val buffer = readableRing() ?: return null
        return { cursor -> buffer.advanceExportFloor(cursor) }
    }

    /** Bind a save's pressure-cut guard to the current buffer, even if capture later restarts. */
    fun pinSaveWindow(): AutoCloseable? = readableRing()?.pinSaveWindow()

    /** The live buffer's fixed capacity in bytes, or `null` before the first [start] or after
     * [stop]. Lets a caller (see [cc.machado.audioblackbox.export.ExportEngine]) tell a saturated
     * buffer (where the oldest byte is being evicted as new audio arrives, so a slow reader can
     * race the writer) from one that has not wrapped yet (where nothing is being evicted and no
     * race is possible) -- issue #385. */
    fun capacityBytes(): Int? = readableRing()?.capacityBytes

    /** Automatic retention is managed off the capture thread by RecorderService. */
    fun automaticMemorySnapshot(): AutomaticBufferSnapshot? = readableRing()?.takeIf { automaticMemorySession }?.let {
        AutomaticBufferSnapshot(it.capacityBytes, it.bufferedBytes(), it.queuedAllocationBytes() ?: return null)
    }

    fun growAutomaticMemory(logicalBlocks: Int): ResizeOutcome? =
        readableRing()?.takeIf { automaticMemorySession }?.resize(
            logicalBlocks * AutomaticMemoryPolicy.BLOCK_BYTES,
        )

    fun cutAutomaticMemoryBlock(): BlockDropResult? =
        readableRing()?.takeIf { automaticMemorySession }?.dropOldestBlock()

    /**
     * Incremental drain read from the live buffer, or `null` before the first [start] or after [stop].
     */
    fun readSince(cursor: Long, maxBytes: Int): ReadSinceResult? = readableRing()?.readSince(cursor, maxBytes)

    /** Wall-clock estimate for [streamOffset], or `null` before the first [start] or after [stop].
     * See [RingBuffer.estimateTimestamp] -- backs the bounded "save the past" export path (issue
     * #72), which needs a window's wall-clock start without a full [snapshot]. */
    fun estimateTimestamp(streamOffset: Long): Long? = readableRing()?.estimateTimestamp(streamOffset)

    /** Active format segments covering the range `[startCursor, endCursor)` (issue #194). */
    fun activeSegments(startCursor: Long? = null, endCursor: Long? = null): List<FormatSegment>? {
        val buf = readableRing() ?: return null
        val start = startCursor ?: buf.oldestCursor()
        val end = endCursor ?: buf.writeCursor()
        return buf.activeSegments(start, end)
    }

    /** Format active when [streamOffset] was written (issue #194). */
    fun formatAt(streamOffset: Long): AudioConfig? = readableRing()?.formatAt(streamOffset)

    /**
     * Switches the capture configuration dynamically (issues #194, #223). If recording,
     * resizes the ring buffer in-place (preserving buffered audio) and switches AudioRecord
     * seamlessly on the capture thread if the audio format changed.
     *
     * ## Refusal is all-or-nothing (issue #272)
     * If a live ring buffer's [RingBuffer.resize] refuses (would not fit given the current heap),
     * nothing about this call takes effect: [activeConfig] is left exactly as it was and no
     * config switch is queued for the capture thread. The caller gets that back as
     * [SwitchConfigResult.BufferResizeRefused] instead of a crash, and must surface it -- a
     * refused resize is not silent, per "never fake a signal in the UI" (AGENTS.md §5). Recording
     * (or paused) capture keeps running unaffected at its previous capacity; no buffered audio is
     * discarded either way.
     */
    fun switchConfig(newConfig: AudioConfig, memoryBudget: MemoryBudget = MemoryBudget.REAL): SwitchConfigResult {
        synchronized(lock) {
            val buffer = ringBuffer
            val newCapacityBytes = if (opusMemorySession && buffer != null) {
                buffer.capacityBytes // PCM is only a bounded transition aid in Opus mode.
            } else if (automaticMemorySession && buffer != null) {
                maxOf(buffer.capacityBytes,
                    AutomaticMemoryPolicy.minimumBlocks(newConfig.bytesPerSecond) * AutomaticMemoryPolicy.BLOCK_BYTES)
            } else newConfig.totalBufferBytes.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
            if (buffer == null) {
                DeviceMemoryBudget.idleAllocationRefusal(newCapacityBytes, memoryBudget)?.let {
                    return SwitchConfigResult.BufferResizeRefused(it)
                }
            }
            if (buffer != null) {
                val outcome = try {
                    buffer.resize(newCapacityBytes, memoryBudget)
                } catch (oom: OutOfMemoryError) {
                    // Defense in depth: the pre-flight check above should make this unreachable in
                    // practice, but a resize must never be allowed to crash the process even if the
                    // budget estimate turns out to be wrong on some device.
                    return SwitchConfigResult.BufferResizeRefused(
                        ResizeOutcome.Refused(newCapacityBytes, Long.MAX_VALUE, Long.MAX_VALUE),
                    )
                }
                if (outcome is ResizeOutcome.Refused) {
                    return SwitchConfigResult.BufferResizeRefused(outcome)
                }
            }
            (memoryCoordinator?.activeSession as? PcmMemorySession)?.prepareConfigChange(newConfig)
            activeConfig = newConfig
            if (_state.value is CaptureState.Recording || _state.value is CaptureState.Paused ||
                _state.value is CaptureState.Recovering) {
                pendingConfigSwitch.set(newConfig)
            }
            return SwitchConfigResult.Applied
        }
    }

    /** Whether capture is currently running and the buffer is accessible. */
    fun isRunning(): Boolean = ringBuffer != null && (_state.value is CaptureState.Recording ||
        _state.value is CaptureState.Paused || _state.value is CaptureState.Recovering)

    /** How much audio the ring buffer currently holds, in milliseconds, or `null` before the
     * first [start] / after [stop]. Used by the foreground service's notification to show
     * elapsed buffered duration (issue #3) -- derived from the live multi-format buffer. */
    fun bufferedDurationMillis(): Long? {
        if (cc.machado.audioblackbox.BuildConfig.IS_TEST_VERSION) {
            val opus = memoryCoordinator?.activeSession as? OpusMemorySession
            if (opus != null) return opus.bufferedDurationMillis
        }
        return readableRing()?.bufferedDurationMillis()
    }

    /** The current session's `AudioRecord.getAudioSessionId()`, or `null` when not
     * Recording/Paused. Lets the foreground service match this engine's session against
     * `AudioManager.AudioRecordingCallback`'s `AudioRecordingConfiguration` list to detect when
     * *this* capture (as opposed to some unrelated app's) has been silenced by a higher-priority
     * client. */
    val audioSessionId: Int? get() = synchronized(lock) { audioRecord?.audioSessionId }

    /**
     * Starts a capture session: allocates the ring buffer, opens `AudioRecord`, and launches the
     * dedicated read/write thread. No-op if already [CaptureState.Recording] or
     * [CaptureState.Paused]. Any failure (buffer OOM, `AudioRecord` init failure) is surfaced via
     * [state] as [CaptureState.Error] instead of throwing.
     */
    @SuppressLint("MissingPermission")
    fun start(
        memoryBudget: MemoryBudget = MemoryBudget.REAL,
        automaticMemory: Boolean = false,
        automaticCeilingBlocks: Int = Int.MAX_VALUE,
        opusMemory: Boolean = false,
    ) {
        if (opusMemory) check(cc.machado.audioblackbox.BuildConfig.IS_TEST_VERSION &&
            memoryCoordinator != null && !automaticMemory)
        // Wait out any teardown still in flight from a previous stop()/read-error before
        // deciding whether to start a new session -- otherwise this call could race a stale
        // cleanup (finding 2) or be silently dropped because it still observes the old
        // Recording/Paused state (finding 4). Deliberately outside `lock`: see `teardownThread`.
        teardownThread?.join()

        synchronized(lock) {
            when (_state.value) {
                is CaptureState.Recording, is CaptureState.Paused, is CaptureState.Recovering -> return
                else -> Unit
            }
            releasePendingMemoryMic()
            pendingRouteLoss.set(null)
            inputAvailableNotice.set(false)
            permissionDeniedDuringRecovery = false
            inputAwaitingPcm = false
            _inputReturnedToDevice.value = false
            val preparedPcmFactory = pcmCoordinatorFactory.also { pcmCoordinatorFactory = null }

            val currentCfg = activeConfig
            if (automaticMemory && automaticCeilingBlocks < AutomaticMemoryPolicy.minimumBlocks(currentCfg.bytesPerSecond)) {
                _state.value = CaptureState.Error(
                    CaptureErrorReason.BUFFER_ALLOCATION_FAILED,
                    "Automatic retention cannot safely hold five minutes",
                )
                return
            }
            val capacityBytes = if (opusMemory) {
                OPUS_TRANSITION_RING_BYTES
            } else if (automaticMemory) {
                AutomaticMemoryPolicy.minimumBlocks(currentCfg.bytesPerSecond) * AutomaticMemoryPolicy.BLOCK_BYTES
            } else currentCfg.totalBufferBytes.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
            val physicalBytes = capacityBytes + if (automaticMemory) AutomaticMemoryPolicy.BLOCK_BYTES else 0
            DeviceMemoryBudget.idleAllocationRefusal(physicalBytes, memoryBudget)?.let {
                _state.value = CaptureState.Error(
                    CaptureErrorReason.BUFFER_ALLOCATION_FAILED,
                    "Insufficient memory for $capacityBytes-byte ring buffer",
                )
                return
            }
            val buffer = try {
                RingBuffer(capacityBytes = capacityBytes, initialConfig = currentCfg, clock = clock,
                    blockQueueMode = automaticMemory,
                    queueMaximumBytes = if (automaticMemory) Int.MAX_VALUE else capacityBytes)
            } catch (oom: OutOfMemoryError) {
                _state.value = CaptureState.Error(
                    CaptureErrorReason.BUFFER_ALLOCATION_FAILED,
                    "Failed to allocate $capacityBytes-byte ring buffer: ${oom.message}",
                )
                return
            }
            if (cc.machado.audioblackbox.BuildConfig.IS_TEST_VERSION &&
                !opusMemory && preparedPcmFactory != null) {
                memoryCoordinator = try { preparedPcmFactory.invoke(buffer) }
                catch (failure: Throwable) {
                    buffer.clear()
                    _state.value = CaptureState.Error(CaptureErrorReason.BUFFER_ALLOCATION_FAILED,
                        "Could not prepare PCM memory handoff: ${failure.message}")
                    return
                }
            }

            val canRecoverInput = inputRecoveryAvailable()
            val minBufferSize = if (canRecoverInput) {
                try { minBufferSizeProvider(currentCfg) } catch (_: Exception) { 0 }
            } else minBufferSizeProvider(currentCfg)
            if (minBufferSize <= 0 && !canRecoverInput) {
                _state.value = CaptureState.Error(
                    CaptureErrorReason.UNSUPPORTED_CONFIG,
                    "AudioRecord.getMinBufferSize returned $minBufferSize for $currentCfg",
                )
                return
            }

            // `currentCfg` (== activeConfig), never the constructor's `config` (issue #322).
            // A preset change that reaches this engine while it is not Recording/Paused moves
            // `activeConfig` only -- there is no capture thread to hand a pending swap to -- so the
            // two diverge, and the ring buffer above is already stamped `currentCfg`. Opening
            // AudioRecord at `config` here therefore wrote PCM in one format under a label
            // declaring another: export saw source == target, converted nothing, and declared the
            // wrong rate for real audio. 16 kHz mono PCM declared 44.1 kHz stereo plays 5.5x fast
            // and unintelligible, with a duration that still looks plausible in the container --
            // silent corruption of the one artifact this product exists to produce.
            var record: AudioRecord? = null
            if (minBufferSize > 0) {
                var opening: AudioRecord? = null
                var startingRecord = false
                try {
                    opening = audioRecordFactory(currentCfg, minBufferSize)
                    if (opening.state == AudioRecord.STATE_INITIALIZED) {
                        applyPreferredInputBeforeStart(opening, AudioInputRouteController.TRIGGER_START)
                        startingRecord = true
                        opening.startRecording()
                        if (opening.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                            record = opening
                            opening = null
                        }
                    }
                } catch (denied: SecurityException) {
                    if (!canRecoverInput && startingRecord) throw denied
                    _state.value = CaptureState.Error(CaptureErrorReason.AUDIO_RECORD_INIT_FAILED,
                        if (canRecoverInput) "Microphone permission denied: ${denied.message}"
                        else "AudioRecord construction threw: ${denied.message}")
                    return
                } catch (failure: Exception) {
                    if (!canRecoverInput && startingRecord) throw failure
                    if (!canRecoverInput) {
                        _state.value = CaptureState.Error(CaptureErrorReason.AUDIO_RECORD_INIT_FAILED,
                            "AudioRecord construction threw: ${failure.message}")
                        return
                    }
                } finally {
                    opening?.release()
                }
            }
            if (record == null && !canRecoverInput) {
                _state.value = CaptureState.Error(CaptureErrorReason.AUDIO_RECORD_INIT_FAILED,
                    "AudioRecord did not reach RECORDSTATE_RECORDING")
                return
            }

            ringBuffer = buffer
            automaticMemorySession = automaticMemory
            opusMemorySession = opusMemory
            audioRecord = record
            if (record != null) _recorderRevision.value += 1
            memoryMicAdmissionOpen.set(true)
            stopRequested = false
            paused = false
            _inputLevel.value = 0f
            _gaps.value = emptyList()
            generation += 1
            val myGeneration = generation
            if (record == null && canRecoverInput) inputAwaitingPcm = true
            _state.value = if (record == null && canRecoverInput)
                CaptureState.Recovering else CaptureState.Recording

            val thread = Thread(
                // `currentCfg` again, for the same reason (issue #322): the loop's notion of "the
                // format the open AudioRecord is delivering" must start as the format this session
                // actually opened it with, or the first pending swap compares against the wrong
                // baseline -- a swap to the format already running would be skipped as a no-op
                // while the buffer stayed mislabelled.
                { captureLoop(record, buffer,
                    if (canRecoverInput) minBufferSize.coerceAtLeast(4_096) else minBufferSize,
                    myGeneration, currentCfg) },
                "AudioCaptureEngine",
            )
            thread.isDaemon = true
            captureThread = thread
            thread.start()
        }
    }

    private fun inputRecoveryAvailable(): Boolean = recoveryEnabled &&
        cc.machado.audioblackbox.BuildConfig.IS_TEST_VERSION &&
        runCatching(recoveryAllowed).getOrDefault(false)

    private data class ReopenedInput(
        val record: AudioRecord,
        val config: AudioConfig,
        val scratch: ByteArray,
        val attempts: Int,
    )

    private data class PendingInputGap(
        val reason: String,
        val beforeType: Int?,
        val startedNanos: Long,
        val attempts: Int,
    )

    /** Called only on a failed/removed input. No session buffer or memory worker is replaced. */
    private fun reopenDefaultInput(
        oldRecord: AudioRecord?,
        currentConfig: AudioConfig,
        buffer: RingBuffer,
        attemptsAlready: Int,
    ): ReopenedInput? {
        oldRecord?.let { old ->
            runCatching { old.stop() }
            runCatching { old.release() }
        }
        synchronized(lock) { if (audioRecord === oldRecord) audioRecord = null }
        audioInputRegistry?.actualRoute(null)
        _inputLevel.value = 0f
        var attempt = attemptsAlready
        while (!stopRequested && !paused) {
            if (!inputRecoveryAvailable()) return null
            attempt = (attempt + 1).coerceAtMost(Int.MAX_VALUE - 1)
            if (attempt > 1 && !waitBeforeRecovery(retryDelayMillis(attempt))) return null
            if (stopRequested || paused || !inputRecoveryAvailable()) return null
            // The most recent quality selection wins. The ring's format marker advances only
            // after a recorder delivering that exact format has actually started.
            val target = synchronized(lock) { activeConfig }
            val minimum = runCatching { minBufferSizeProvider(target) }.getOrDefault(0)
            if (minimum <= 0) continue
            var candidate: AudioRecord? = null
            try {
                candidate = audioRecordFactory(target, minimum)
                if (candidate.state != AudioRecord.STATE_INITIALIZED) continue
                applyPreferredInputBeforeStart(candidate, AudioInputRouteController.TRIGGER_RECOVERY)
                candidate.startRecording()
                if (candidate.recordingState != AudioRecord.RECORDSTATE_RECORDING) continue
                if (stopRequested) return null
                val replacementScratch = ByteArray(minimum)
                if (target.sampleRateHz != currentConfig.sampleRateHz ||
                    target.channelCount != currentConfig.channelCount) {
                    buffer.setFormat(target)
                }
                if (target != currentConfig)
                    (memoryCoordinator?.activeSession as? PcmMemorySession)?.onCaptureConfigChanged()
                pendingConfigSwitch.compareAndSet(target, null)
                synchronized(lock) { audioRecord = candidate }
                _recorderRevision.value += 1
                val opened = ReopenedInput(candidate, target, replacementScratch, attempt)
                candidate = null
                pendingRouteLoss.set(null)
                inputAvailableNotice.set(false)
                return opened
            } catch (_: SecurityException) {
                // Revoked permission is handled as before, without a retry loop.
                permissionDeniedDuringRecovery = true
                return null
            } catch (_: Exception) {
                // Refused format/device; keep the existing buffer and try again after backoff.
            } finally {
                candidate?.let { runCatching { it.release() } }
            }
        }
        return null
    }

    private fun waitBeforeRecovery(delayMillis: Long): Boolean {
        if (delayMillis <= 0L) return !stopRequested && !paused
        val deadline = elapsedRealtimeNanos() + delayMillis * 1_000_000L
        while (!stopRequested && !paused) {
            if (inputAvailableNotice.getAndSet(false)) return true
            val remaining = deadline - elapsedRealtimeNanos()
            if (remaining <= 0L) return true
            synchronized(recoveryWait) {
                if (!stopRequested && !paused && !inputAvailableNotice.get()) {
                    try { recoveryWait.wait((remaining / 1_000_000L).coerceAtLeast(1L)) }
                    catch (_: InterruptedException) { if (stopRequested) return false }
                }
            }
        }
        return false
    }

    /** A single daemon observes reads; no task or allocation is created for each PCM block. */
    private inner class ReadWatchdog {
        @Volatile var watched: AudioRecord? = null
        @Volatile var startedNanos = 0L
        @Volatile var timedOut = false
        @Volatile private var closed = false
        private val worker = Thread({
            var stopped: AudioRecord? = null
            while (!closed) {
                val record = watched
                if (record == null) stopped = null
                if (record != null && record !== stopped) {
                    val stalled = !paused && elapsedRealtimeNanos() - startedNanos >=
                        readStallTimeoutMillis * 1_000_000L
                    if (stopRequested || (!paused && pendingRouteLoss.get() != null) || stalled) {
                        if (stalled && !stopRequested) timedOut = true
                        stopped = record
                        runCatching { record.stop() }
                    }
                }
                LockSupport.parkNanos(100_000_000L)
            }
        }, "audio-input-read-watchdog").apply { isDaemon = true }

        fun start() = worker.start()
        fun beforeRead(record: AudioRecord) {
            timedOut = false
            startedNanos = elapsedRealtimeNanos()
            watched = record
        }
        fun afterRead() { watched = null }
        fun close() {
            closed = true
            worker.interrupt()
            worker.join(1_000L)
        }
    }

    /**
     * Forces [state] into [CaptureState.Error] for a failure that happened entirely outside this
     * engine and before [start] could ever run -- specifically, [RecorderService.onStartCommand]
     * catching the OS refusing to promote the hosting service to a foreground service. This is
     * the seam that lets that refusal become a real, observable [CaptureState.Error] instead of
     * an uncaught `SecurityException` killing the process (issue #267/#275; PR #278 review,
     * `@rev` finding 1).
     *
     * No-ops if a session is already [CaptureState.Recording] or [CaptureState.Paused]: an
     * external caller reporting a *start* refusal must never stomp on capture already known to be
     * genuinely running. (The spike behind this feature verified that re-promoting an
     * already-running foreground service is not re-checked against the eligibility gate, so a
     * refusal should never actually reach this method while a session is live -- this guard is
     * defense in depth, mirroring [start]'s own no-op guard, not a fix for an observed collision.)
     *
     * Deliberately does not touch `ringBuffer`/`audioRecord`/`captureThread`: nothing was ever
     * opened, since this always fires before [start] runs, so there is nothing to release.
     */
    fun reportForegroundPromotionRefused(reason: CaptureErrorReason, message: String) {
        synchronized(lock) {
            when (_state.value) {
                is CaptureState.Recording, is CaptureState.Paused, is CaptureState.Recovering -> return
                else -> _state.value = CaptureState.Error(reason, message)
            }
        }
    }

    /** Reports test-only automatic Opus admission refusal through the existing allocation error path. */
    internal fun reportBufferAllocationRefused(message: String) {
        check(cc.machado.audioblackbox.BuildConfig.IS_TEST_VERSION)
        synchronized(lock) {
            when (_state.value) {
                is CaptureState.Recording, is CaptureState.Paused, is CaptureState.Recovering -> return
                else -> _state.value = CaptureState.Error(
                    CaptureErrorReason.BUFFER_ALLOCATION_FAILED, message)
            }
        }
    }

    /** Stops capture and releases `AudioRecord`. No-op if already [CaptureState.Idle]. Blocks
     * until the capture thread has fully exited (including the [CaptureState.Error] case, where
     * the thread may still be mid-cleanup), so it is safe to assume no leak immediately after
     * this returns. */
    fun stop() {
        memoryMicAdmissionOpen.set(false)
        releasePendingMemoryMic()
        var threadToJoin: Thread? = null
        var wasError = false
        var myGeneration = -1L
        synchronized(lock) {
            when (_state.value) {
                is CaptureState.Idle -> return
                is CaptureState.Error -> {
                    // Do NOT write Idle here. The capture thread already exited its read loop
                    // (that's why state is Error) but has not released `AudioRecord`/cleared the
                    // ring buffer yet -- that happens later, in its own `finally`, guarded by
                    // `lock`. Writing Idle before that cleanup runs would let a third thread
                    // observe state == Idle while snapshot() still returns real, un-cleared PCM,
                    // violating Idle's documented "no AudioRecord held" contract (see PR #20
                    // review, second-round finding). We instead join first and write Idle
                    // afterward, once cleanup is guaranteed complete -- see below.
                    wasError = true
                    myGeneration = generation
                    threadToJoin = captureThread
                }
                else -> {
                    stopRequested = true
                    threadToJoin = captureThread
                }
            }
            teardownThread = threadToJoin
        }
        if (recoveryEnabled) synchronized(recoveryWait) { recoveryWait.notifyAll() }
        // Joined outside the lock: the capture thread's cleanup below acquires `lock` itself,
        // and joining while holding it would deadlock.
        threadToJoin?.join()
        releasePendingMemoryMic()
        if (wasError) {
            synchronized(lock) {
                // Only stamp Idle if no newer start() has superseded this session in the
                // meantime (same guard the capture thread's own cleanup uses -- see PR #20
                // review, finding 2). The capture thread's `finally` deliberately leaves Error
                // in place instead of overwriting it with Idle, so this is the only place that
                // ever performs this transition, and only after `threadToJoin?.join()` above has
                // proven cleanup (release + ring buffer clear) already ran.
                if (generation == myGeneration && _state.value is CaptureState.Error) {
                    _state.value = CaptureState.Idle
                }
            }
        }
    }

    /** Suspends writes into the ring buffer without closing `AudioRecord` (Module 2: phone
     * call interruption). No-op unless currently [CaptureState.Recording]. Records the wall-clock
     * start of the gap; see [resume] for where it is closed out. */
    fun pause() {
        synchronized(lock) {
            if (_state.value is CaptureState.Recording || _state.value is CaptureState.Recovering) {
                paused = true
                pauseStartMillis = clock()
                // The capture loop stops measuring while paused, so without this the meter would
                // freeze at the last level it saw instead of dropping to empty -- the exact
                // "looks alive while it is not" failure this meter was rewritten to end.
                _inputLevel.value = 0f
                _state.value = CaptureState.Paused
            }
        }
        if (recoveryEnabled) synchronized(recoveryWait) { recoveryWait.notifyAll() }
    }

    /** Resumes writes into the ring buffer. No-op unless currently [CaptureState.Paused].
     * Appends a [PauseGap] spanning [pauseStartMillis] to now onto [gaps] -- the wall-clock
     * duration the export gap handler (Module 3) needs to inject the right amount of silence.
     * Also prunes [gaps] of any entry that has aged out of the retention window -- see
     * [pruneExpiredGaps]. */
    fun resume() {
        synchronized(lock) {
            if (_state.value is CaptureState.Paused) {
                val now = clock()
                val gap = PauseGap(pauseStartMillis, now)
                memoryCoordinator?.recordInterruption(gap.durationMillis * 48L)
                _gaps.value = pruneExpiredGaps(_gaps.value + gap, now)
                paused = false
                _state.value = if (inputAwaitingPcm) CaptureState.Recovering else CaptureState.Recording
            }
        }
        if (recoveryEnabled) synchronized(recoveryWait) { recoveryWait.notifyAll() }
    }

    /**
     * Drops any [PauseGap] that has scrolled entirely out of the ring buffer's retention window.
     * Not an arbitrary cap: the ring buffer only ever holds the most recent
     * [AudioConfig.bufferDurationMinutes] of audio, so once a gap's end is older than that window,
     * the audio surrounding it no longer exists in the buffer either -- the export gap handler
     * (Module 3) can never need a gap it has nothing left to place, because there is nothing left
     * to export around it. Pruning on this basis keeps [gaps] bounded by the same window the
     * audio itself is bounded by, for a session with arbitrarily many pause/resume cycles (e.g.
     * repeated mic contention) over an arbitrarily long run. Must be called with [lock] held.
     */
    private fun pruneExpiredGaps(gaps: List<PauseGap>, now: Long): List<PauseGap> {
        // activeConfig, not the constructor `config` (issue #322, same family as start()'s bug):
        // a retention-window change moves `bufferDurationMinutes` on activeConfig, so pruning
        // against `config` measured gaps against whatever window this engine happened to be
        // constructed with -- dropping still-relevant gaps after the window grew, or keeping dead
        // ones after it shrank. Not audio corruption, but the gap list feeds export's silence
        // placement, so it is the same "one source of truth for the live format" rule.
        // retentionMillis bounds the ring buffer's AUDIO-byte capacity, not wall-clock time: no
        // byte is written into it while paused. So comparing it directly against a raw wall-clock
        // delta (issue #331, same class as #328/#329) double-counts every later gap's own silence
        // as if it were audio consuming that capacity, making the cutoff too recent and pruning a
        // gap while its surrounding audio is still buffered. For each gap, only the *audio* time
        // recorded since it ended -- wall-clock elapsed minus any later gaps' duration, which wrote
        // no bytes either -- can be compared against retentionMillis.
        val retentionMillis = if (automaticMemorySession) {
            (ringBuffer?.capacityBytes?.toLong() ?: 0L) * 1_000L / activeConfig.bytesPerSecond
        } else activeConfig.bufferDurationMinutes.toLong() * MILLIS_PER_MINUTE
        return gaps.filter { gap ->
            val laterGapMillis = gaps
                .filter { later -> later.startTimestampMillis >= gap.endTimestampMillis }
                .sumOf { it.durationMillis }
            val audioMillisSinceGapEnded = (now - gap.endTimestampMillis) - laterGapMillis
            audioMillisSinceGapEnded < retentionMillis
        }
    }

    private fun captureLoop(
        record: AudioRecord?,
        initialBuffer: RingBuffer,
        minBufferSize: Int,
        myGeneration: Long,
        sessionConfig: AudioConfig,
    ) {
        var currentRecord = record
        var currentConfig = sessionConfig
        var buffer = initialBuffer
        var scratch = ByteArray(minBufferSize)
        var recorderReleased = false
        var pendingGap: PendingInputGap? = null
        var attemptsWithoutAudio = 0
        var zeroReadStartNanos = 0L
        var stableAudioStartedNanos = 0L
        var waitingForResume = false
        val watchdog = if (recoveryEnabled && cc.machado.audioblackbox.BuildConfig.IS_TEST_VERSION)
            ReadWatchdog().also(ReadWatchdog::start) else null

        fun recover(reason: String, routeType: Int?, startedNanos: Long,
                    errorReason: CaptureErrorReason): Boolean {
            val prior = pendingGap
            val beforeType = prior?.beforeType ?: routeType ?:
                audioInputRegistry?.state?.value?.actual?.type
            val gapStart = prior?.startedNanos ?: startedNanos
            val firstReason = prior?.reason ?: reason
            val old = currentRecord
            currentRecord = null
            recorderReleased = true
            _inputReturnedToDevice.value = false
            inputAwaitingPcm = true
            pendingGap = PendingInputGap(firstReason, beforeType, gapStart, attemptsWithoutAudio)
            synchronized(lock) {
                if (!paused && !stopRequested) _state.value = CaptureState.Recovering
            }
            val reopened = reopenDefaultInput(old, currentConfig, buffer, attemptsWithoutAudio)
            if (reopened != null) {
                currentRecord = reopened.record
                currentConfig = reopened.config
                scratch = reopened.scratch
                attemptsWithoutAudio = reopened.attempts
                pendingGap = PendingInputGap(firstReason, beforeType, gapStart,
                    attemptsWithoutAudio)
                zeroReadStartNanos = 0L
                stableAudioStartedNanos = 0L
                recorderReleased = false
                return true
            }
            if (paused && !stopRequested && inputRecoveryAvailable()) return true
            if (!stopRequested) {
                val duration = ((elapsedRealtimeNanos() - gapStart) / 1_000_000L).coerceAtLeast(0L)
                runCatching { recoveryLogger(AudioInputRecoveryReport(firstReason, beforeType,
                    null, attemptsWithoutAudio, duration, resumed = false)) }
                synchronized(lock) {
                    _state.value = CaptureState.Error(errorReason,
                        "Microphone permission unavailable during recovery: $firstReason")
                }
            }
            return false
        }
        try {
            if (currentRecord == null && !recover("initial_open", null, elapsedRealtimeNanos(),
                    CaptureErrorReason.AUDIO_RECORD_INIT_FAILED)) return
            while (!stopRequested) {
                ringBuffer?.let { buffer = it }
                if (paused && pendingGap != null) waitingForResume = true
                if (!paused && waitingForResume) {
                    pendingGap = pendingGap?.copy(startedNanos = elapsedRealtimeNanos())
                    waitingForResume = false
                }
                if (currentRecord == null) {
                    if (paused) {
                        waitingForResume = true
                        synchronized(recoveryWait) { if (paused && !stopRequested) recoveryWait.wait(1_000L) }
                        continue
                    }
                    if (!recover("resumed_without_input", null, elapsedRealtimeNanos(),
                            CaptureErrorReason.AUDIO_RECORD_INIT_FAILED)) return
                    continue
                }
                (if (!paused) pendingRouteLoss.getAndSet(null) else null)?.let { lostType ->
                    if (!paused && inputRecoveryAvailable() &&
                        !recover("route_disconnected", lostType, elapsedRealtimeNanos(),
                            CaptureErrorReason.READ_DEAD_OBJECT)) return
                }
                pendingMemoryMic.getAndSet(null)?.let { prepared ->
                    try {
                        try { currentRecord?.stop() } catch (_: Exception) {}
                        currentRecord?.release()
                        currentRecord = prepared.record
                        synchronized(lock) { audioRecord = prepared.record }
                        _recorderRevision.value += 1
                        scratch = prepared.scratch
                        currentConfig = prepared.config
                    } finally {
                        prepared.handoffFinished.countDown()
                        if (lastMemoryMic === prepared) lastMemoryMic = null
                    }
                }
                val targetConfig = pendingConfigSwitch.getAndSet(null)
                if (targetConfig != null && targetConfig != currentConfig) {
                    val formatChanged = targetConfig.sampleRateHz != currentConfig.sampleRateHz ||
                        targetConfig.channelCount != currentConfig.channelCount
                    if (formatChanged) {
                        // Deliberately inside the same guard as the swap itself: if this lookup
                        // fails, or the swap below fails, `buffer.setFormat` must NOT run --
                        // the buffer's label may only advance once AudioRecord is genuinely
                        // delivering the new format (issue #322). Keeping the old label with the
                        // old data is correct; advancing the label alone is the corruption.
                        val newMinBufferSize = try {
                            minBufferSizeProvider(targetConfig)
                        } catch (_: Exception) {
                            0
                        }
                        if (newMinBufferSize > 0) {
                            try {
                                val newRecord = audioRecordFactory(targetConfig, newMinBufferSize)
                                if (newRecord.state == AudioRecord.STATE_INITIALIZED) {
                                    applyPreferredInputBeforeStart(newRecord, "quality_switch")
                                    newRecord.startRecording()
                                    if (newRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                                        try {
                                            currentRecord?.stop()
                                        } catch (_: Exception) {}
                                        currentRecord?.release()
                                        currentRecord = newRecord
                                        synchronized(lock) {
                                            audioRecord = newRecord
                                        }
                                        _recorderRevision.value += 1
                                        scratch = ByteArray(newMinBufferSize)
                                        buffer.setFormat(targetConfig)
                                        (memoryCoordinator?.activeSession as? PcmMemorySession)
                                            ?.onCaptureConfigChanged()
                                        currentConfig = targetConfig
                                    } else {
                                        newRecord.release()
                                    }
                                } else {
                                    newRecord.release()
                                }
                            } catch (_: Exception) {
                                // Fallback: keep currentRecord
                            }
                        }
                    } else {
                        (memoryCoordinator?.activeSession as? PcmMemorySession)
                            ?.onCaptureConfigChanged()
                        currentConfig = targetConfig
                    }
                }

                val coordinator = if (cc.machado.audioblackbox.BuildConfig.IS_TEST_VERSION)
                    memoryCoordinator else null
                val readIdentity = coordinator?.beginRead()
                val inputRegistry = if (cc.machado.audioblackbox.BuildConfig.IS_TEST_VERSION)
                    audioInputRegistry else null
                val inputReadToken = inputRegistry?.readToken()
                val captureStartNanos = if (coordinator != null)
                    captureNanoTime() else 0L
                val readingRecord = currentRecord ?: return
                watchdog?.beforeRead(readingRecord)
                val bytesRead = try {
                    readingRecord.read(scratch, 0, scratch.size)
                } catch (denied: SecurityException) {
                    if (watchdog == null) throw denied
                    synchronized(lock) {
                        _state.value = CaptureState.Error(CaptureErrorReason.READ_INVALID_OPERATION,
                            "Microphone permission denied: ${denied.message}")
                    }
                    return
                } catch (failure: RuntimeException) {
                    if (watchdog == null) throw failure
                    AudioRecord.ERROR_INVALID_OPERATION
                } finally {
                    watchdog?.afterRead()
                }
                val captureEndNanos = if (coordinator != null)
                    captureNanoTime() else 0L
                if (stopRequested) continue
                val lostType = if (!paused) pendingRouteLoss.getAndSet(null) else null
                if (lostType != null && !paused && inputRecoveryAvailable()) {
                    if (!recover("route_disconnected", lostType, elapsedRealtimeNanos(),
                            CaptureErrorReason.READ_DEAD_OBJECT)) return
                    continue
                }
                if (watchdog?.timedOut == true && !paused && inputRecoveryAvailable()) {
                    if (!recover("read_stalled", null, watchdog.startedNanos,
                            CaptureErrorReason.READ_INVALID_OPERATION)) return
                    continue
                }
                if (bytesRead > 0) {
                    zeroReadStartNanos = 0L
                    if (!paused) {
                        // Issue #344: anything other than AudioRecord.read() itself returning a
                        // negative error code (handled below) used to have no catch clause at all --
                        // it propagated straight through this method's `finally`, which clears
                        // ringBuffer/audioRecord/captureThread but never sets CaptureState.Error, so
                        // the engine fell back to Idle indistinguishable from "never started" and the
                        // daemon thread died with nothing logged. `buffer.write()` is documented
                        // allocation-free (see RingBuffer.write's doc) so it is not expected to throw
                        // OutOfMemoryError in practice, and this catch does not compete with or
                        // replace the dedicated OOM handling RingBuffer's own resize()/constructor
                        // paths already have (issues #272/#277) -- those live in start()/switchConfig(),
                        // never in this write step. There is also no coroutine here to cancel:
                        // captureLoop runs on a plain, non-coroutine `Thread` (see `start()`), so
                        // catching `Throwable` broadly cannot swallow a `CancellationException` the
                        // way it could inside a coroutine.
                        try {
                            pendingGap?.let { gap ->
                                val nowElapsed = elapsedRealtimeNanos()
                                val duration = ((nowElapsed - gap.startedNanos) /
                                    1_000_000L).coerceAtLeast(0L)
                                val nowWall = clock()
                                if (duration > 0L) {
                                    synchronized(lock) {
                                        _gaps.value = pruneExpiredGaps(_gaps.value +
                                            PauseGap(nowWall - duration, nowWall), nowWall)
                                    }
                                    coordinator?.recordInterruption(duration * 48L)
                                }
                                val actualType = runCatching { readingRecord.routedDevice?.type }
                                    .getOrNull() ?: inputRegistry?.state?.value?.actual?.type
                                runCatching { recoveryLogger(AudioInputRecoveryReport(gap.reason,
                                    gap.beforeType, actualType, gap.attempts, duration,
                                    resumed = true)) }
                                _inputReturnedToDevice.value =
                                    gap.beforeType != null &&
                                    gap.beforeType != AudioDeviceInfo.TYPE_BUILTIN_MIC &&
                                    actualType == AudioDeviceInfo.TYPE_BUILTIN_MIC
                                pendingGap = null
                                stableAudioStartedNanos = nowElapsed
                            }
                            if (coordinator == null) buffer.write(scratch, 0, bytesRead)
                            if (coordinator != null && readIdentity != null)
                                coordinator.routeFrameFast(readIdentity, scratch, 0, bytesRead,
                                    captureStartNanos, captureEndNanos)
                            inputRegistry?.recordPcm(inputReadToken, scratch, 0, bytesRead)
                            _inputLevel.value = AudioLevel.peakLevel(scratch, 0, bytesRead)
                            if (inputAwaitingPcm) {
                                inputAwaitingPcm = false
                                synchronized(lock) {
                                    if (!paused && !stopRequested) _state.value = CaptureState.Recording
                                }
                            }
                            if (attemptsWithoutAudio > 0 && stableAudioStartedNanos > 0L &&
                                elapsedRealtimeNanos() - stableAudioStartedNanos >=
                                    STABLE_INPUT_RESET_MILLIS * 1_000_000L) {
                                attemptsWithoutAudio = 0
                                stableAudioStartedNanos = 0L
                            }
                        } catch (unexpected: Throwable) {
                            val message = "captureLoop(): unexpected ${unexpected.javaClass.simpleName} " +
                                "during buffer.write()/AudioLevel.peakLevel(): ${unexpected.message}"
                            captureFailureLogger(message, unexpected)
                            synchronized(lock) {
                                _state.value = CaptureState.Error(
                                    CaptureErrorReason.UNEXPECTED_CAPTURE_FAILURE,
                                    message,
                                )
                            }
                            return
                        }
                    }
                } else if (bytesRead < 0) {
                    val reason = mapReadError(bytesRead)
                    if (paused && watchdog != null) {
                        if (!recover("paused_read_${reason.name.lowercase()}", null,
                                elapsedRealtimeNanos(), reason)) return
                        continue
                    }
                    if (!paused && inputRecoveryAvailable()) {
                        if (!recover("read_${reason.name.lowercase()}", null,
                                watchdog?.startedNanos ?: elapsedRealtimeNanos(), reason)) return
                        continue
                    }
                    synchronized(lock) {
                        _state.value = CaptureState.Error(
                            reason,
                            "AudioRecord.read() returned $bytesRead",
                        )
                    }
                    return
                } else if (watchdog != null) {
                    if (!paused) {
                        if (zeroReadStartNanos == 0L) zeroReadStartNanos = elapsedRealtimeNanos()
                        if (elapsedRealtimeNanos() - zeroReadStartNanos >=
                            zeroReadTimeoutMillis * 1_000_000L && inputRecoveryAvailable()) {
                            if (!recover("zero_reads", null, zeroReadStartNanos,
                                    CaptureErrorReason.READ_INVALID_OPERATION)) return
                            continue
                        }
                    }
                    LockSupport.parkNanos(40_000_000L)
                }
                // bytesRead == 0: nothing available yet, loop again.
            }
        } finally {
            watchdog?.close()
            memoryMicAdmissionOpen.set(false)
            releasePendingMemoryMic()
            // "Stop means stop": zero the raw PCM this session buffered, regardless of whether a
            // newer session has already superseded this thread -- it's this thread's own buffer,
            // never shared, so clearing it is always safe (see PR #20 review, finding 3).
            buffer.clear()
            _inputLevel.value = 0f
            synchronized(lock) {
                if (!recorderReleased) {
                    currentRecord?.let { open ->
                        try { open.stop() } catch (_: IllegalStateException) {}
                        open.release()
                    }
                }
                // Only touch the shared fields if this thread's session is still the current
                // one. If a newer start() already ran (generation moved on) while this thread was
                // between its read-error and this cleanup, those fields now belong to the newer
                // session -- nulling them here would orphan it (see PR #20 review, finding 2).
                if (generation == myGeneration) {
                    audioRecord = null
                    captureThread = null
                    ringBuffer = null
                    memoryCoordinator = null
                    pcmCoordinatorFactory = null
                    automaticMemorySession = false
                    opusMemorySession = false
                    if (_state.value !is CaptureState.Error) {
                        _state.value = CaptureState.Idle
                    }
                }
                if (teardownThread === Thread.currentThread()) {
                    teardownThread = null
                }
            }
        }
    }

    private companion object {
        const val STABLE_INPUT_RESET_MILLIS = 5_000L
        // Total requested backoff is 750 ms; Android's own open latency is outside our control.
        val RETRY_DELAYS_MS = longArrayOf(0L, 50L, 100L, 200L, 400L)
        const val MILLIS_PER_SECOND = 1000L
        const val MILLIS_PER_MINUTE = 60_000L
        const val TAG = "AudioCaptureEngine"

        /** Production [captureFailureLogger]: the same `Log.e`/`Log.w` mechanism the rest of the
         * app already uses (issue #344) -- not a new logging channel. */
        fun defaultCaptureFailureLogger(message: String, throwable: Throwable) {
            Log.e(TAG, message, throwable)
        }

        fun mapReadError(code: Int): CaptureErrorReason = when (code) {
            AudioRecord.ERROR_INVALID_OPERATION -> CaptureErrorReason.READ_INVALID_OPERATION
            AudioRecord.ERROR_BAD_VALUE -> CaptureErrorReason.READ_BAD_VALUE
            AudioRecord.ERROR_DEAD_OBJECT -> CaptureErrorReason.READ_DEAD_OBJECT
            else -> CaptureErrorReason.READ_UNKNOWN_ERROR
        }

        /** Production [minBufferSizeProvider]: the real framework lookup for [config]'s format. */
        fun defaultMinBufferSize(config: AudioConfig): Int = AudioRecord.getMinBufferSize(
            config.sampleRateHz,
            channelConfigFor(config.channelCount),
            AudioFormat.ENCODING_PCM_16BIT,
        )

        fun channelConfigFor(channelCount: Int): Int = when (channelCount) {
            1 -> AudioFormat.CHANNEL_IN_MONO
            2 -> AudioFormat.CHANNEL_IN_STEREO
            else -> throw IllegalArgumentException(
                "Unsupported channelCount: $channelCount (only mono=1 or stereo=2 supported)",
            )
        }

        @SuppressLint("MissingPermission")
        fun createAudioRecord(config: AudioConfig, minBufferSize: Int): AudioRecord {
            val channelConfig = channelConfigFor(config.channelCount)
            // A couple of `minBufferSize` multiples of internal headroom so the driver has room
            // to land audio between our read() calls without dropping frames.
            val internalBufferSize = minBufferSize * 3
            return AudioRecord(
                MediaRecorder.AudioSource.MIC,
                config.sampleRateHz,
                channelConfig,
                AudioFormat.ENCODING_PCM_16BIT,
                internalBufferSize,
            )
        }
    }
}
