package cc.machado.audioblackbox.service

import android.Manifest
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import cc.machado.audioblackbox.audio.AudioCaptureEngine
import cc.machado.audioblackbox.audio.AudioInputMonitor
import cc.machado.audioblackbox.audio.AudioInputMonitorOwner
import cc.machado.audioblackbox.audio.AudioInputRegistry
import cc.machado.audioblackbox.audio.AudioInputState
import cc.machado.audioblackbox.audio.AutomaticMemoryPolicy
import cc.machado.audioblackbox.audio.MemoryBudget
import cc.machado.audioblackbox.BuildConfig
import cc.machado.audioblackbox.audio.AudioConfig
import cc.machado.audioblackbox.audio.CaptureErrorReason
import cc.machado.audioblackbox.audio.CaptureState
import cc.machado.audioblackbox.audio.DeviceMemoryBudget
import cc.machado.audioblackbox.audio.QualityPreset
import cc.machado.audioblackbox.audio.SwitchConfigResult
import cc.machado.audioblackbox.audio.MemoryFormatSwitchCoordinator
import cc.machado.audioblackbox.audio.OpusForwardRecordingEngine
import cc.machado.audioblackbox.audio.OpusMemorySession
import cc.machado.audioblackbox.audio.PcmMemorySession
import cc.machado.audioblackbox.audio.RingBuffer
import cc.machado.audioblackbox.export.OpusMemorySave
import cc.machado.audioblackbox.settings.SaveAudioFormat
import cc.machado.audioblackbox.settings.SaveAudioFormatPreferences
import cc.machado.audioblackbox.telemetry.PowerTelemetry
import cc.machado.audioblackbox.export.AacPayloadEncoder
import cc.machado.audioblackbox.export.ExportEngine
import cc.machado.audioblackbox.export.ExportSink
import cc.machado.audioblackbox.export.ExportState
import cc.machado.audioblackbox.export.ForwardRecordingEngine
import cc.machado.audioblackbox.export.ForwardRecordingState
import cc.machado.audioblackbox.export.PayloadEncoder
import cc.machado.audioblackbox.export.StreamingAdtsWriter
import cc.machado.audioblackbox.export.MediaStoreSink
import cc.machado.audioblackbox.PreloadedRetentionWindow
import cc.machado.audioblackbox.settings.DataStoreRecordingPreferences
import cc.machado.audioblackbox.settings.RecordingPreferences
import cc.machado.audioblackbox.audio.ResizeOutcome
import cc.machado.audioblackbox.settings.isOnStepAndAtLeastMinimum
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive

/**
 * Foreground microphone service (issue #3). Owns the single [AudioCaptureEngine] instance for
 * the process, so the ring buffer survives Activity destruction (rotation, app swiped from
 * recents) as long as this service -- and therefore the process -- is alive: the engine lives in
 * [Companion], not inside any Activity.
 *
 * ## Starting
 * Must be started via [startIntent] from a visible, user-initiated context (a button tap while
 * the app is in the foreground) -- Android forbids starting a foreground service from the
 * background on API 26+, and [MainActivity][cc.machado.audioblackbox.ui.MainActivity] re-checks
 * `RECORD_AUDIO` at the moment of the tap before doing so (never trusting a cached "granted"
 * value -- see issue #3 PR description).
 *
 * ## onStartCommand contract
 * [startForeground] is called *first*, before this method looks at the Intent's action at all --
 * see the comment on [onStartCommand] for why. That call is wrapped in a `try`/`catch`: the OS
 * can refuse the promotion (a `SecurityException`, e.g. a while-in-use eligibility gate this
 * start attempt did not satisfy -- see issue #267/#275), and an uncaught throw there kills the
 * whole process before anything can react. A caught refusal is reported through
 * [AudioCaptureEngine.reportForegroundPromotionRefused] (so [CaptureState.Error] becomes visible
 * to every observer -- the widget, the dashboard) and this service instance then stops itself,
 * since it was never actually promoted to foreground and has nothing else useful to do.
 */
enum class MemorySwitchNotice { NONE, SAVING, SWITCH_FAILED, ENCODER_FAILED, PARTIAL_FILE,
    LIVE_QUALITY_BLOCKED }

internal fun recordSaveNotice(center: cc.machado.audioblackbox.notice.NoticeCenter,
    state: ExportState, explainedByMemory: Set<String> = emptySet()) {
    when (state) {
        is ExportState.Success -> center.acknowledge(
            cc.machado.audioblackbox.notice.NoticeType.SAVE_FAILED)
        is ExportState.Error -> if (state.message !in explainedByMemory) center.post(
            cc.machado.audioblackbox.notice.NoticeType.SAVE_FAILED, state.message)
        else -> Unit
    }
}

internal fun recordLiveNotice(center: cc.machado.audioblackbox.notice.NoticeCenter,
    state: ForwardRecordingState) {
    when (state) {
        is ForwardRecordingState.Success -> center.acknowledge(
            cc.machado.audioblackbox.notice.NoticeType.LIVE_FAILED)
        is ForwardRecordingState.Error -> center.post(
            cc.machado.audioblackbox.notice.NoticeType.LIVE_FAILED, state.message)
        else -> Unit
    }
}

/** A paused recovery has released AudioRecord, so it has no session id to give the framework.
 * That is still an active recording session. The service owns the only pause path today: a
 * microphone interruption. Idle/Error with no recorder must remain NOT_CAPTURING. */
internal fun decideServiceSilencing(state: CaptureState, sessionId: Int?,
    active: List<ActiveCapture>): SilencingDecision =
    if (state is CaptureState.Paused && sessionId == null) SilencingDecision.RESUME
    else MicrophoneSilencing.decide(sessionId, active)

internal fun applyServiceSilencingDecision(engine: AudioCaptureEngine, active: List<ActiveCapture>) {
    when (decideServiceSilencing(engine.state.value, engine.audioSessionId, active)) {
        SilencingDecision.PAUSE -> engine.pause()
        SilencingDecision.RESUME -> engine.resume()
        SilencingDecision.NOT_CAPTURING -> Unit
    }
}

class RecorderService : Service() {
    @Volatile private var inputMonitor: AudioInputMonitor? = null
    private val memoryModeTelemetry = MemoryModeTelemetry()
    @Volatile private var lastPcmCutReason = "NONE"
    private var lastDiscardWarningAtMs = 0L
    private var lastLoggedDiscardedFrames = 0L

    private fun batteryPercentForTelemetry(): Int? = runCatching {
        val battery = getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
        battery.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
            .takeIf { it in 0..100 }
    }.getOrNull()

    private fun logMemoryModeSample() {
        if (!BuildConfig.IS_TEST_VERSION || !engine.isRunning()) return
        val now = android.os.SystemClock.elapsedRealtime()
        val discarded = _memoryCoordinator?.totalDiscardedMicrophoneFrames ?: 0L
        if (discarded > lastLoggedDiscardedFrames &&
            (lastDiscardWarningAtMs == 0L || now - lastDiscardWarningAtMs >= 60_000L)) {
            Log.w(TAG, "Microphone frames discarded during memory handoff: total=$discarded")
            lastLoggedDiscardedFrames = discarded
            lastDiscardWarningAtMs = now
        }
        val opus = _opusMemorySession
        val mode = if (opus == null) "PCM" else "Opus"
        val lagMs = opus?.worker?.status?.maximumCaptureToPacketNanos?.div(1_000_000L)
        val cutMs = opus?.store?.totalCutDurationSamples48k?.div(48L) ?: 0L
        val lastCutReason = opus?.store?.lastCut?.reason?.name ?: lastPcmCutReason
        val ceilingBytes = opus?.currentTotalCeilingBytes ?: engine.capacityBytes()?.toLong() ?: 0L
        val gaps = engine.gaps.value.size
        val gapMillis = _memoryCoordinator?.let {
            (it.totalMicrophoneGapSamples48k + it.totalInterruptionGapSamples48k) / 48L
        } ?: engine.gaps.value.sumOf { it.durationMillis }
        val line = memoryModeTelemetry.poll(
            nowMs = now,
            appCpuMs = android.os.Process.getElapsedCpuTime(),
            batteryPercent = batteryPercentForTelemetry(),
            measurementRunning = cc.machado.audioblackbox.measurement.MemoryMeasurementController.state.value.running,
            measurementGeneration = cc.machado.audioblackbox.measurement.MemoryMeasurementController.activityGeneration,
            mode = mode,
            maxQueueLagMs = lagMs,
            cutMs = cutMs,
            lastCutReason = lastCutReason,
            ceilingBytes = ceilingBytes,
            capacityMinutes = effectiveCapacityMinutesFlow.value,
            gaps = gaps,
            gapMs = gapMillis,
            discardedMicFrames = discarded,
            retainedMs = engine.bufferedDurationMillis() ?: 0L,
        )
        if (line != null) {
            cc.machado.audioblackbox.measurement.MemoryMeasurementLog.append(this, line)
        }
    }
    private val opusExportState = MutableStateFlow<ExportState>(ExportState.Idle)
    private val opusSink by lazy { MediaStoreSink(applicationContext) }

    private fun finishMemoryCleanup(coordinator: MemoryFormatSwitchCoordinator) {
        if (_memoryCoordinator === coordinator) _memoryCoordinator = null
        if (_opusMemorySession === coordinator.activeSession) _opusMemorySession = null
    }

    private fun scheduleMemoryCleanup(coordinator: MemoryFormatSwitchCoordinator) {
        synchronized(memoryCleanupLock) {
            if (cleanupScheduled === coordinator) return
            cleanupScheduled = coordinator
        }
        Thread({
            try {
                while (!coordinator.discardAll())
                    java.util.concurrent.locks.LockSupport.parkNanos(1_000_000_000L)
                finishMemoryCleanup(coordinator)
            } finally {
                synchronized(memoryCleanupLock) {
                    if (cleanupScheduled === coordinator) cleanupScheduled = null
                }
            }
        }, "Opus-memory-cleanup").apply { isDaemon = true; start() }
    }

    /** A read error has already ended capture, but its codec may still own the old memory. */
    private fun clearPreviousMemoryBeforeStart(): Boolean {
        val previous = _memoryCoordinator ?: return true
        previous.requestStop()
        if (!previous.discardAll()) {
            scheduleMemoryCleanup(previous)
            return false
        }
        finishMemoryCleanup(previous)
        return true
    }

    private fun memoryCoordinator(initial: MemoryFormatSwitchCoordinator.MemorySession,
        automatic: Boolean): MemoryFormatSwitchCoordinator {
        val preferences = SaveAudioFormatPreferences(applicationContext)
        val coordinator = MemoryFormatSwitchCoordinator(initial,
            sessions = { next ->
                when (next.format) {
                    SaveAudioFormat.OPUS -> {
                        check(cc.machado.audioblackbox.export.OpusEncoding.available(next.config))
                        val ceiling = if (automatic) {
                            val floor = OpusMemorySession.minimumAutomaticTotalBudget(next.config)
                            val admitted = opusAdmissionCeilingBytes(next.config)
                            check(admitted >= floor) {
                                "Automatic retention cannot safely hold five minutes"
                            }
                            admitted
                        } else OpusMemorySession.manualTotalBudget(next.config)
                        OpusMemorySession(next, opusSink, totalCeilingBytes = ceiling,
                            automaticMemory = automatic)
                            .also { it.bridgeRing; it.start() }
                    }
                    SaveAudioFormat.AAC -> {
                        val bytes = if (automatic) AutomaticMemoryPolicy.minimumBlocks(
                            next.config.bytesPerSecond) * AutomaticMemoryPolicy.BLOCK_BYTES
                        else next.config.totalBufferBytes.coerceIn(1L,
                            Int.MAX_VALUE.toLong()).toInt()
                        PcmMemorySession(next, RingBuffer(bytes, initialConfig = next.config,
                            blockQueueMode = automatic,
                            queueMaximumBytes = if (automatic) Int.MAX_VALUE else bytes),
                            opusSink, automaticMemory = automatic)
                    }
                }
            },
            inputs = { old, next -> engine.prepareMemoryInputTransition(old.config, next.config) },
            commitPreference = { profile ->
                _opusMemorySession = coordinatorSessionAsOpus(profile)
                kotlinx.coroutines.runBlocking { preferences.set(profile.format) }
            })
        _memoryCoordinator = coordinator
        return coordinator
    }

    private fun coordinatorSessionAsOpus(profile: MemoryFormatSwitchCoordinator.MemoryProfile):
        OpusMemorySession? = if (profile.format == SaveAudioFormat.OPUS)
            _memoryCoordinator?.activeSession as? OpusMemorySession else null

    /** Capture admission runs on the process queue, before the AudioRecord thread starts. */
    private fun startCaptureForSelectedFormat(automatic: Boolean, alreadyAutomatic: Boolean) {
        if (engine.isRunning()) return
        if (BuildConfig.IS_TEST_VERSION) inputMonitor?.ensurePreferenceLoadedSync()
        if (BuildConfig.IS_TEST_VERSION && !clearPreviousMemoryBeforeStart()) return
        memoryModeTelemetry.reset()
        lastPcmCutReason = "NONE"
        lastLoggedDiscardedFrames = 0L
        lastDiscardWarningAtMs = 0L
        val selected = if (BuildConfig.IS_TEST_VERSION)
            kotlinx.coroutines.runBlocking { SaveAudioFormatPreferences(applicationContext).current() }
        else SaveAudioFormat.AAC
        val opusReady = selected == SaveAudioFormat.OPUS && !_opusFallbackNextSession &&
            cc.machado.audioblackbox.export.OpusEncoding.available(captureConfig)
        if (selected == SaveAudioFormat.OPUS && !opusReady) {
            _opusFallbackNextSession = false
            publishMemoryNotice(MemorySwitchNotice.ENCODER_FAILED)
            Log.w(TAG, "Opus encoder unavailable; this recording uses PCM memory")
        }
        if (opusReady) {
            val profile = MemoryFormatSwitchCoordinator.MemoryProfile(selected, captureConfig)
            val floorBytes = OpusMemorySession.minimumAutomaticTotalBudget(captureConfig)
            val totalCeiling = if (automatic) opusAdmissionCeilingBytes(captureConfig)
            else OpusMemorySession.manualTotalBudget(captureConfig)
            if (automatic && totalCeiling < floorBytes) {
                engine.reportBufferAllocationRefused(
                    "Automatic retention cannot safely hold five minutes")
                return
            }
            val session = try {
                OpusMemorySession(profile, opusSink, totalCeilingBytes = totalCeiling,
                    automaticMemory = automatic).also { it.start() }
            } catch (failure: Throwable) {
                _opusFallbackNextSession = true
                Log.e(TAG, "Opus memory could not start; retaining the PCM path", failure)
                null
            }
            if (session != null) {
                val coordinator = memoryCoordinator(session, automatic)
                engine.installMemoryCoordinator(coordinator)
                _opusMemorySession = session
                engine.start(opusMemory = true)
                if (engine.isRunning()) {
                    if (automatic) {
                        _effectiveCapacityMinutesFlow.value = session.capacityMinutes
                    }
                    return
                }
                session.close()
                if (!session.discard()) {
                    Log.w(TAG, "Opus worker still owns the failed session")
                    scheduleMemoryCleanup(coordinator)
                    return
                }
                finishMemoryCleanup(coordinator)
                _opusFallbackNextSession = true
                publishMemoryNotice(MemorySwitchNotice.ENCODER_FAILED)
            }
        }
        if (BuildConfig.IS_TEST_VERSION) engine.installMemoryCoordinator(null)
        if (BuildConfig.IS_TEST_VERSION) engine.installPcmCoordinatorFactory { ring ->
            memoryCoordinator(PcmMemorySession(
                MemoryFormatSwitchCoordinator.MemoryProfile(SaveAudioFormat.AAC, captureConfig),
                ring, opusSink, automaticMemory = automatic), automatic)
        }
        engine.start(automaticMemory = automatic,
            automaticCeilingBlocks = if (automatic) automaticAdmissionCeiling() else Int.MAX_VALUE)
        if (automatic && !alreadyAutomatic && engine.automaticMemorySnapshot() != null)
            _effectiveCapacityMinutesFlow.value = AutomaticMemoryPolicy.MIN_MINUTES
    }
    private val automaticMemoryLifetime = AutomaticMemoryLifetime()
    private val automaticManager = AutomaticMemoryManager(object : AutomaticMemoryManager.Port {
        override fun snapshot() = if (automaticMemoryLifetime.closed) null else engine.automaticMemorySnapshot()
        override fun bytesPerSecond() = captureConfig.bytesPerSecond
        override fun ceilings(existingBytes: Long) = automaticCeilings(existingBytes)
        override fun reclaim() = MemoryBudget.REAL.reclaim()
        override fun measurementRunning() =
            cc.machado.audioblackbox.measurement.MemoryMeasurementController.state.value.running
        override fun cancelMeasurementAndAwaitRelease() =
            cc.machado.audioblackbox.measurement.MemoryMeasurementController.cancelAndAwaitRelease()
        override fun grow(blocks: Int) = if (automaticMemoryLifetime.closed) null else engine.growAutomaticMemory(blocks)
        override fun cut() = if (automaticMemoryLifetime.closed) null else engine.cutAutomaticMemoryBlock().also {
            if (it != null && it.lostAudioBytes > 0 && BuildConfig.IS_TEST_VERSION) {
                lastPcmCutReason = "MEMORY_PRESSURE"
                serviceScope.launch(Dispatchers.IO) {
                    cc.machado.audioblackbox.notice.AppNotices.post(
                        cc.machado.audioblackbox.notice.NoticeType.MEMORY_CUT)
                }
            }
        }
        override fun publishWarning(visible: Boolean) {
            if (!automaticMemoryLifetime.closed) _automaticCutWarning.value = visible
        }
        override fun publishCapacity(minutes: Int) {
            if (!automaticMemoryLifetime.closed) _effectiveCapacityMinutesFlow.value = minutes
        }
    })
    private val opusAutomaticManager = OpusAutomaticMemoryManager(object : OpusAutomaticMemoryManager.Port {
        override fun session() = if (automaticMemoryLifetime.closed ||
            !BuildConfig.IS_TEST_VERSION || !automaticMemoryEnabled.value) null else _opusMemorySession
        override fun ceilings(existingBytes: Long) = automaticCeilings(existingBytes)
        override fun reclaim() = MemoryBudget.REAL.reclaim()
        override fun measurementRunning() =
            cc.machado.audioblackbox.measurement.MemoryMeasurementController.state.value.running
        override fun cancelMeasurementAndAwaitRelease() =
            cc.machado.audioblackbox.measurement.MemoryMeasurementController.cancelAndAwaitRelease()
        override fun publishWarning(visible: Boolean) {
            if (!automaticMemoryLifetime.closed) _automaticCutWarning.value = visible
        }
        override fun publishCapacity(minutes: Int) {
            if (!automaticMemoryLifetime.closed) _effectiveCapacityMinutesFlow.value = minutes
        }
        override fun notifyMemoryCut() {
            if (!automaticMemoryLifetime.closed && BuildConfig.IS_TEST_VERSION) {
                serviceScope.launch(Dispatchers.IO) {
                    cc.machado.audioblackbox.notice.AppNotices.post(
                        cc.machado.audioblackbox.notice.NoticeType.MEMORY_CUT)
                }
            }
        }
    })

    private lateinit var audioManager: AudioManager

    // Service-scoped observers are cancelled in onDestroy. Capture commands use a separate
    // process queue so cleanup remains ordered with admission from a new service instance.
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    // Main-thread-owned queue preserves start/forward/stop order across worker dispatch.
    private val captureCommands get() = processCaptureCommands
    private val lifecycle by lazy {
        RecorderLifecycle(captureCommands, captureOwnership,
            stopCapture = {
                val coordinator = _memoryCoordinator
                coordinator?.requestStop()
                engine.stop()
                if (coordinator != null) {
                    if (coordinator.discardAll()) finishMemoryCleanup(coordinator)
                    else scheduleMemoryCleanup(coordinator)
                }
                _opusMemorySession = null
                opusLive = null
                if (_memoryNotice.value == MemorySwitchNotice.SAVING)
                    _memoryNotice.value = MemorySwitchNotice.NONE
            },
            stopForward = { if (_opusMemorySession != null) opusLive?.stop()
                else forwardRecordingEngine.stop() },
            reportRefusal = { engine.reportForegroundPromotionRefused(
                CaptureErrorReason.FOREGROUND_SERVICE_PROMOTION_REFUSED, it) },
            finishService = { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() })
    }

    private fun enqueueCaptureCommand(command: suspend () -> Unit) {
        captureCommands.enqueue(command)
    }

    // See PeriodicNotificationRefresher's doc: supplies the "keep refreshing while Recording
    // doesn't transition" tick the collector below cannot, since captureState only emits on a
    // transition and buffered duration keeps changing without one (issue #30). Reads the
    // companion's forwarded `captureState` -- not `engine.state` directly -- so this keeps working
    // across a retention-window rebuild (issue #45), which replaces the underlying `engine`
    // instance wholesale (see `attachEngineForwarding`'s doc).
    private val recordingPreferences: RecordingPreferences by lazy {
        DataStoreRecordingPreferences(applicationContext)
    }
    private val formatSelector by lazy {
        val preferences = cc.machado.audioblackbox.settings.SaveAudioFormatPreferences(applicationContext)
        cc.machado.audioblackbox.export.RecordingFormatSelector(
            format = { if (BuildConfig.IS_TEST_VERSION && _memoryCoordinator != null)
                checkNotNull(_memoryCoordinator).profile.format
            else kotlinx.coroutines.runBlocking { preferences.current() } },
            tempDir = applicationContext.cacheDir,
        )
    }

    private val notificationRefresher = PeriodicNotificationRefresher(captureState)

    // Built lazily (not in the companion, unlike `engine`) because it needs a Context
    // (MediaStoreSink -> ContentResolver; AacPayloadEncoder -> cacheDir for its temp file, see its
    // class doc), which is only available once this Service instance is attached.
    //
    // readSinceProvider/writeCursorProvider/oldestCursorProvider/estimateTimestampProvider/
    // gapsProvider are lambdas that read the companion's `engine` property fresh on every call,
    // deliberately not bound method references (`engine::readSince`) captured once at this lazy
    // block's first evaluation (issue #45): a retention-window change can replace `engine`
    // wholesale for the lifetime of this same Service instance (see `rebuildEngineIfIdle`), and a
    // bound reference would keep exporting from the old, abandoned engine forever after that.
    // `config` used to be documented here as not needing the same treatment, on the premise that
    // "sampleRateHz/encoding/channelCount never change across a rebuild, only
    // bufferDurationMinutes". **That premise was true before #194 and is false now** (issue #322):
    // a quality-preset change moves sampleRateHz and channelCount, both across a rebuild
    // (`rebuildEngineIfIdle` builds `newPreset.config(...)`) and, for a live engine, within one
    // session (`switchSettings` -> `AudioCaptureEngine.switchConfig` -> `RingBuffer.setFormat`).
    //
    // It was never load-bearing: `ExportEngine` drives the encoder from `plan.targetConfig`, which
    // resolves from the ring buffer's own format segments, and the ring buffer always seeds a
    // segment -- so the constructor `config` is only a fallback that nothing reaches. Rather than
    // leave a correct-by-accident stale field with a comment asserting something untrue, the
    // fallback now reads through `configProvider` below, on the same "read `captureConfig` fresh
    // on every call" basis as every other provider here. The stale-read hazard is gone, not
    // merely re-documented.
    //
    // AacPayloadEncoder (`.m4a`, issue #32) is the production default, not WavPayloadEncoder --
    // see issue #32's device evidence for why (176 audio files on the target device, zero WAV).
    // WavPayloadEncoder stays available for a future user-facing lossless setting.
    private val exportEngine by lazy {
        buildExportEngine(
            // `{ engine }` re-reads the companion's `engine` getter on every call, not a bound
            // reference to whatever `engine` resolves to right now -- see buildExportEngine's own
            // doc for why capturing the AudioCaptureEngine instance itself (rather than a provider
            // that re-fetches it) is exactly the regression `@sec`'s BLOCK review caught here.
            engineProvider = { engine },
            config = captureConfig,
            sink = MediaStoreSink(applicationContext),
            payloadEncoder = AacPayloadEncoder(tempDir = applicationContext.cacheDir),
            payloadEncoderProvider = { formatSelector.saveEncoder() },
            minExportDurationMillis = MIN_EXPORT_ANIMATION_MILLIS,
            errorLogFile = java.io.File(applicationContext.filesDir, "export_errors.log"),
            configProvider = { captureConfig },
        )
    }

    private val forwardRecordingEngine by lazy {
        ForwardRecordingEngine(
            // Issue #443: elapsedRealtime is monotonic and keeps counting in deep sleep, so the cap
            // measures real session length regardless of wall-clock changes. Entitlement is read
            // live on the drain thread each iteration (a StateFlow value, no billing work), so a
            // purchase mid-session lifts the cap; a repository not yet built reads as Unknown,
            // which is never capped.
            monotonicClock = android.os.SystemClock::elapsedRealtime,
            entitlement = {
                (application as? cc.machado.audioblackbox.AudioBlackboxApplication)
                    ?.proEntitlementRepository?.entitlement?.value
                    ?: cc.machado.audioblackbox.billing.Entitlement.Unknown
            },
            freeCapMillis = cc.machado.audioblackbox.export.liveRecordingCapMillis(),
            configProvider = { captureConfig },
            readSinceProvider = { cursor, maxBytes -> engine.readSince(cursor, maxBytes) },
            writeCursorProvider = { engine.writeCursor() },
            oldestCursorProvider = { engine.oldestCursor() },
            // Issue #410: a successfully finished forward recording advances the export floor to
            // the last byte it persisted, same rule as a "save the past".
            exportFloorAdvancerProvider = { engine.exportFloorAdvancer() },
            saveWindowPinProvider = { engine.pinSaveWindow() },
            gapsProvider = { engine.gaps.value },
            sink = MediaStoreSink(applicationContext),
            writerFactory = { target, cfg -> StreamingAdtsWriter(target, cfg) },
            liveEncodingProvider = { formatSelector.liveEncoding() },
            errorLogFile = java.io.File(applicationContext.filesDir, "export_errors.log"),
            // Issue #322: read fresh on every drain iteration, same reason as the providers above
            // (a rebuild replaces `engine` wholesale) and additionally so a preset change landing
            // mid-session is seen. A forward recording always starts from `oldestCursor`, so it
            // drains the retained past too -- which means it reads across whatever format
            // boundaries the ring buffer already holds, not only ones created during the session.
            segmentsProvider = { engine.activeSegments() },
        )
    }

    // Matches AudioRecordingConfiguration.clientAudioSessionId against engine.audioSessionId so
    // this only reacts to *our* session being silenced, not some unrelated app's. isClientSilenced
    // exists since API 29 (our minSdk), so interruption pause/resume works on every supported
    // version and needs no version check. An earlier check for API 30 kept it off on Android 10.
    //
    // The decision itself lives in MicrophoneSilencing.decide, not here (issue #155): an anonymous
    // callback taking a framework Parcelable is unreachable from a JVM test, which is how the
    // strand bug this replaces survived unnoticed.
    private val recordingCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
            applySilencingDecision(configs.toActiveCaptures())
            if (BuildConfig.IS_TEST_VERSION)
                inputMonitor?.onRecordingConfigurations(configs, engine.audioSessionId)
        }
    }

    /** Runs only after foreground promotion, so enumeration and diagnostic I/O cannot delay it. */
    private fun ensureInputMonitor() {
        if (!BuildConfig.IS_TEST_VERSION || inputMonitor != null) return
        val monitor = AudioInputMonitorOwner.acquire(applicationContext) ?: return
        inputMonitor = monitor
        monitor.onRouteLost = { type -> engine.notifyInputRouteLost(type) }
        monitor.onInputAdded = { engine.notifyInputAvailable() }
        monitor.applyPreferredDevice = { device -> engine.setPreferredInputDevice(device) }
        monitor.isCaptureRecording = { engine.state.value is CaptureState.Recording }
        monitor.clearReturnNotice = { engine.clearInputReturnedToDevice() }
        activeInputRegistry = monitor.registry
        activePreferredInputBeforeStart = { record, trigger ->
            monitor.applyPreferenceBeforeStart(record, trigger)
        }
        engine.installAudioInputRegistry(monitor.registry)
        engine.installPreferredInputBeforeStart(activePreferredInputBeforeStart)
        serviceScope.launch { monitor.registry.state.collect { _audioInputState.value = it } }
        serviceScope.launch {
            recorderRevision.collect {
                val active = captureState.value is CaptureState.Recording ||
                    captureState.value is CaptureState.Paused ||
                    captureState.value is CaptureState.Recovering
                monitor.attachActiveRecorder(if (active) engine.currentAudioRecord() else null)
                monitor.refreshRoute(if (active) engine.audioSessionId else null)
            }
        }
        val active = captureState.value is CaptureState.Recording ||
            captureState.value is CaptureState.Paused ||
            captureState.value is CaptureState.Recovering
        monitor.attachActiveRecorder(if (active) engine.currentAudioRecord() else null)
        monitor.refreshRoute(if (active) engine.audioSessionId else null)
    }

    override fun onCreate() {
        super.onCreate()
        val noticeCenter = cc.machado.audioblackbox.notice.AppNotices.initialize(applicationContext)
        if (BuildConfig.IS_TEST_VERSION) recoveryApplicationContext = applicationContext
        if (BuildConfig.IS_TEST_VERSION) measurementContext = applicationContext
        _isServiceRunning.value = true
        serviceScope.launch(Dispatchers.IO) {
            runCatching { cc.machado.audioblackbox.export.InterruptedLiveRecovery.recover(applicationContext) }
        }
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        RecorderNotification.ensureChannel(this)
        audioManager.registerAudioRecordingCallback(recordingCallback, null)
        // Issue #298: this Service instance is the first point in the process with a real
        // Context, so it is what wires the second, independent memory-budget term
        // (ActivityManager.MemoryInfo.availMem) that PreloadedRetentionWindow's earlier,
        // Context-free preload in AudioBlackboxApplication.onCreate could not read. Recalculating
        // right after, against this now-real availableSystemBytesProvider, is "recalculation at
        // service start": a release whose own resident footprint has grown re-derives the ceiling
        // here even if the user never reopens Settings.
        availableSystemBytesProvider = { PowerTelemetry.getAvailableSystemBytes(applicationContext) }
        loadAutomaticMemoryPreference(applicationContext)
        if (BuildConfig.IS_TEST_VERSION) {
            serviceScope.launch(Dispatchers.Default) {
                var warnedSession: OpusMemorySession? = null
                while (isActive) {
                    delay(AutomaticMemoryPolicy.POLL_MS)
                    val session = _opusMemorySession
                    if (session != null && session !== warnedSession &&
                        session.worker.status.failure != null) {
                        warnedSession = session
                        _opusFallbackNextSession = true
                        publishMemoryNotice(MemorySwitchNotice.ENCODER_FAILED)
                        opusExportState.value = ExportState.Error(
                            cc.machado.audioblackbox.export.ExportFailureReason.WRITE_FAILED,
                            getString(cc.machado.audioblackbox.R.string.memory_encoder_failed))
                    }
                    manageAutomaticMemory(forcePressure = false)
                    logMemoryModeSample()
                }
            }
        }
        reconcileRetentionCeiling()
        // Reactive notification refresh (PR #23 review, `@sec` finding 1 / `@rev` finding 2):
        // nothing about a single explicit refresh call site can catch every way engine.state
        // changes asynchronously -- a read error on the capture thread, the mic being silenced by
        // recordingCallback above, or a permission revoked mid-session. Collecting the StateFlow
        // itself, instead of only refreshing from onStartCommand/handleStart(), covers the general
        // case: any state transition, from anywhere, posts an up-to-date notification. A
        // StateFlow replays its latest value to a new collector, so this also immediately
        // reconciles the notification with whatever engine.state already is at the moment this
        // collector attaches.
        serviceScope.launch {
            var previousCaptureState: CaptureState = captureState.value
            captureState.collect { current ->
                if (BuildConfig.IS_TEST_VERSION) {
                    val active = current is CaptureState.Recording || current is CaptureState.Paused ||
                        current is CaptureState.Recovering
                    if (!active || current is CaptureState.Paused) {
                        inputMonitor?.routeController?.onCaptureInactive(
                            paused = current is CaptureState.Paused)
                    }
                    if (!active) {
                        inputMonitor?.attachActiveRecorder(null)
                    } else {
                        inputMonitor?.attachActiveRecorder(engine.currentAudioRecord())
                    }
                    inputMonitor?.refreshRoute(if (active) engine.audioSessionId else null)
                    if ((previousCaptureState is CaptureState.Paused ||
                            previousCaptureState is CaptureState.Recovering) && current is CaptureState.Recording) {
                        inputMonitor?.routeController?.onCaptureResumed()
                    }
                }
                previousCaptureState = current
                refreshNotification()
            }
        }
        // Periodic tick, alongside (not instead of) the transition-driven collector above --
        // see PeriodicNotificationRefresher's class doc for cadence/cost/lifecycle reasoning
        // (issue #30).
        serviceScope.launch {
            notificationRefresher.run { refreshNotification() }
        }
        // Watchdog for the silencing strand (issue #155). Deliberately not folded into
        // PeriodicNotificationRefresher: that one only ticks while Recording (see its
        // collectLatest), which is exactly the state we are *not* in when stranded -- it would
        // never run in the only situation this exists for. Ticks solely while Paused, so a
        // healthy recording session pays nothing for it, and stops on its own the moment the
        // reconcile below succeeds in resuming.
        serviceScope.launch {
            captureState.collectLatest { current ->
                if (current is CaptureState.Paused) {
                    while (true) {
                        delay(SILENCING_RECHECK_INTERVAL_MILLIS)
                        reconcileSilencing()
                    }
                }
            }
        }
        // Same reactive pattern, applied to ExportEngine's own StateFlow (PR #28 review,
        // `@sec`/`@techlead` finding 4): Exporting/Success/Error each need to reach the
        // notification the instant they happen, not just Logcat -- see handleSave() and
        // RecorderNotification.build's exportState parameter.
        //
        // Success/Error are terminal but not permanent: after this refresh has actually shown the
        // outcome, exportEngine.acknowledgeTerminalState() resets it back to Idle so a later,
        // unrelated notification refresh (e.g. a phone-call pause hours after a save) can't keep
        // reasserting a stale export outcome forever (PR #28 review round 2, `@sec`/`@rev`
        // finding; `@techlead` round-3 adjudication item 2). The delay is deliberate, not
        // incidental: resetting immediately after refreshNotification() would race the very next
        // refresh -- exportEngine.state is a StateFlow, which conflates rapid updates for a slow
        // collector, so an immediate Idle write here could mean the user never actually sees
        // "Exported: ..."/"Falha ao salvar" at all. EXPORT_OUTCOME_VISIBLE_MILLIS is long enough
        // for a glance at the notification shade; acknowledgeTerminalState() is itself a no-op if
        // a newer export has since started (state would be Exporting, not the acknowledged
        // Success/Error), so this can't stomp on a later call.
        // Also forwarded into the companion's `_exportState` (issue #40 item 2 -- `@design`/`@rev`
        // finding on issue #6): unlike `engine.state`, `exportEngine` used to be a private,
        // per-Service-instance property, so nothing outside this Service could ever observe a real
        // Exporting/Success/Error transition -- the dashboard's "saving" state meant only "intent
        // sent". Forwarding here (rather than exposing this instance's `exportEngine` directly)
        // keeps `ExportEngine`'s own Context-dependent construction exactly as it was (still lazy,
        // still per-instance) while still giving external observers a StateFlow that survives this
        // Service instance being recreated, matching `engine.state`'s companion-object visibility.
        serviceScope.launch {
            exportEngine.progress.collect { _exportProgress.value = it }
        }
        serviceScope.launch {
            publishOutcomes(
                exportEngine.state,
                EXPORT_OUTCOME_VISIBLE_MILLIS,
                expires = { it is ExportState.Success || it is ExportState.Error },
                publish = { state ->
                    _exportState.value = state
                    recordSaveNotice(noticeCenter, state)
                    refreshNotification()
                },
                acknowledge = { exportEngine.acknowledgeTerminalState() },
            )
        }
        if (BuildConfig.IS_TEST_VERSION) serviceScope.launch {
            publishOutcomes(opusExportState, EXPORT_OUTCOME_VISIBLE_MILLIS,
                expires = { it is ExportState.Success || it is ExportState.Error },
                publish = { state ->
                    if (_opusMemorySession != null || state !is ExportState.Idle) {
                        _exportState.value = state
                        recordSaveNotice(noticeCenter, state, setOf(
                            getString(cc.machado.audioblackbox.R.string.memory_encoder_failed),
                            getString(cc.machado.audioblackbox.R.string.memory_partial_file)))
                        refreshNotification()
                    }
                },
                acknowledge = { opusExportState.value = ExportState.Idle })
        }
        serviceScope.launch {
            publishOutcomes(
                forwardRecordingEngine.state,
                EXPORT_OUTCOME_VISIBLE_MILLIS,
                expires = { state ->
                    // Issue #443: a session stopped by the free limit keeps its terminal state (and
                    // so its notification text and dashboard notice) until the next session starts,
                    // or the entitlement becomes Pro (clearFreeLimitNoticeOnPro below). Two hours
                    // in, the user is rarely looking during an 8 s window.
                    val stoppedAtFreeLimit = state is ForwardRecordingState.Success && state.freeLimitReached
                    !stoppedAtFreeLimit &&
                        (state is ForwardRecordingState.Success || state is ForwardRecordingState.Error)
                },
                publish = { state ->
                    _forwardRecordingState.value = state
                    recordLiveNotice(noticeCenter, state)
                    refreshNotification()
                },
                acknowledge = { forwardRecordingEngine.acknowledgeTerminalState(it) },
            )
        }
        // PR #447 `@rev` finding 5: "Pro removes this limit" stops being true once the user is Pro,
        // so the cap notice is cleared from both the notification and the dashboard then. The
        // repository is built asynchronously; until it exists the entitlement reads as Unknown,
        // which never clears anything.
        serviceScope.launch {
            val app = application as? cc.machado.audioblackbox.AudioBlackboxApplication
            @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
            val entitlement = app?.billingRepository
                ?.flatMapLatest { it?.entitlement ?: flowOf(cc.machado.audioblackbox.billing.Entitlement.Unknown) }
                ?: flowOf(cc.machado.audioblackbox.billing.Entitlement.Unknown)
            clearFreeLimitNoticeOnPro(
                forwardRecordingEngine.state,
                entitlement,
                forwardRecordingEngine::acknowledgeTerminalState,
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android enforces a hard deadline (a handful of seconds) between the process that calls
        // Context.startForegroundService()/startService() and this service calling
        // startForeground() -- miss it and the OS kills the process and raises an ANR. That
        // deadline runs from process start, not from whenever we get around to it, so this is
        // called first, before looking at the Intent's action or touching the engine at all. It
        // also covers the two cases with no useful action to inspect: intent == null (an
        // OS-initiated restart, see below) and an unrecognized action -- both still need an
        // up-to-date notification posted promptly.
        //
        // Wrapped in try/catch (issue #267/#275; PR #278 review, `@rev` finding 1): the OS can
        // refuse this promotion with an uncaught SecurityException -- a while-in-use eligibility
        // gate this specific start attempt did not satisfy (revoked permission, a Doze/App
        // Standby edge case, an OEM restriction, or any other state the eligibility check
        // enforces). Before this fix that exception was never caught, so it killed the whole
        // process before engine.start() ever ran and before CaptureState could become Error --
        // the exact crash that hit the removed Quick Settings tile 14/14 times. Catching it here
        // and reporting through the engine, instead, makes the refusal a real, visible
        // CaptureState.Error for every observer (the widget, the dashboard) rather than a dead
        // process the user has to notice on their own.
        try {
            startForeground(RecorderNotification.NOTIFICATION_ID, currentNotification())
        } catch (refusal: SecurityException) {
            val refusalMessage = "startForeground() refused: ${refusal.message}"
            Log.w(TAG, "onStartCommand(): $refusalMessage")
            return handleForegroundPromotionRefused(intent?.action, refusalMessage)
        }
        ensureInputMonitor()

        when (intent?.action) {
            ACTION_START -> {
                serviceScope.launch(Dispatchers.IO) {
                    recordingPreferences.setRecordingDesired(true)
                }
                handleStart()
            }
            ACTION_STOP -> {
                serviceScope.launch(Dispatchers.IO) {
                    recordingPreferences.setRecordingDesired(false)
                }
                stopServiceCompletely()
            }
            // Issue #121: one Save action, always "everything currently buffered" -- both the
            // dashboard's and the notification's own ACTION_SAVE dispatch the exact same bare
            // Intent now, so there is no extra left to read here.
            ACTION_SAVE -> handleSave()
            ACTION_START_FORWARD -> handleStartForward()
            ACTION_STOP_FORWARD -> handleStopForward()
            null -> stopServiceCompletely() // OS-initiated restart: see START_NOT_STICKY note below.
            else -> Unit // unrecognized action: notification above already covers it, nothing to do.
        }

        // START_NOT_STICKY (PR #23 review, `@techlead` adjudication -- overrules this service's
        // original START_STICKY choice). An OS-initiated restart after this process was killed to
        // reclaim memory would deliver a null Intent here, and START_STICKY's contract would have
        // this service settle into a permanent idle foreground state (or, in an earlier draft,
        // silently resume capture) -- both wrong for this product:
        //   1. There is nothing to restore: the ring buffer is RAM-only, so an auto-restart cannot
        //      recover a single second of the audio that died with the process. It would only ever
        //      start a *new* capture, not resume the old one.
        //   2. An OS-initiated restart is a background start. Silently reopening the microphone
        //      from the background is restricted on API 34+ (a `microphone`-typed FGS cannot be
        //      started from the background there) and is the wrong default regardless -- an
        //      ambient-audio recorder must never reopen the mic without a user action that
        //      triggered it.
        //   3. A zombie idle foreground service with a notification the user never asked to see
        //      again, and that nothing ever tears down, is worse than not restarting at all.
        // So instead: null-Intent delivery tears the service down immediately (see
        // stopServiceCompletely()) rather than idling forever. Consequence, stated plainly: after
        // a process death, capture stays stopped until the user starts it again -- that is honest,
        // not a regression, since there was never anything to actually resume.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (BuildConfig.IS_TEST_VERSION) measurementContext = null
        val closingMonitor = inputMonitor
        closingMonitor?.detachService()
        closingMonitor?.let(AudioInputMonitorOwner::release)
        inputMonitor = null
        if (closingMonitor != null && activeInputRegistry === closingMonitor.registry) {
            activeInputRegistry = null
            activePreferredInputBeforeStart = null
            engine.installAudioInputRegistry(null)
            engine.installPreferredInputBeforeStart(null)
            _audioInputState.value = AudioInputState()
        }
        audioManager.unregisterAudioRecordingCallback(recordingCallback)
        automaticMemoryLifetime.close()
        // Cleanup joins admission through the process queue and checks session ownership there.
        // It cannot stop a newer instance's session or erase a graceful stop's terminal error.
        lifecycle.destroy()
        serviceScope.cancel()
        // The manager belongs to this service instance and is discarded with it. Waiting for
        // its lock here would freeze the main thread while a measurement releases its load.
        _automaticCutWarning.value = false
        _effectiveCapacityMinutesFlow.value = if (_automaticMemoryEnabled.value) {
            AutomaticMemoryPolicy.MIN_MINUTES
        } else _captureConfig.bufferDurationMinutes
        _exportProgress.value = null
        _isServiceRunning.value = false
        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (BuildConfig.IS_TEST_VERSION && level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW &&
            level != android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            serviceScope.launch(Dispatchers.Default) { manageAutomaticMemory(forcePressure = true) }
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        if (BuildConfig.IS_TEST_VERSION) {
            serviceScope.launch(Dispatchers.Default) { manageAutomaticMemory(forcePressure = true) }
        }
    }

    private fun automaticCeilings(existingBytes: Long): AutomaticMemoryPolicy.Ceilings {
        val available = PowerTelemetry.getAvailableSystemBytes(this) ?: return AutomaticMemoryPolicy.Ceilings(0, 0, 0)
        val total = PowerTelemetry.getTotalSystemBytes(this) ?: return AutomaticMemoryPolicy.Ceilings(0, 0, 0)
        val heap = MemoryBudget.REAL.sample()
        return AutomaticMemoryPolicy.ceilingBreakdown(
            maxHeapBytes = heap.maxHeapBytes,
            usedHeapBytes = heap.usedHeapBytes,
            existingBufferBytes = existingBytes,
            availableSystemBytes = available,
            totalRamBytes = total,
        )
    }

    private fun automaticAdmissionCeiling(): Int {
        return AutomaticMemoryPolicy.admissionCeilingBlocks(captureConfig.bytesPerSecond,
            sample = { automaticCeilings(0L).binding }, reclaim = { MemoryBudget.REAL.reclaim() })
    }

    private fun opusAdmissionCeilingBytes(config: AudioConfig): Long {
        val floor = OpusMemorySession.minimumAutomaticTotalBudget(config)
        return AutomaticMemoryPolicy.admissionCeilingBytes(
            minimumBytes = floor,
            maxBytes = OpusMemorySession.AUTOMATIC_MAX_TOTAL_BYTES,
            sample = { automaticCeilings(0L).binding.toLong() * AutomaticMemoryPolicy.BLOCK_BYTES },
            reclaim = { MemoryBudget.REAL.reclaim() },
        )
    }

    private fun prepareAutomaticSessionStart() = automaticMemoryLifetime.withManagerLock {
        prepareAutomaticSessionStart(engine) {
            _automaticCutWarning.value = false
            lastPcmCutReason = "NONE"
            automaticManager.reset()
            opusAutomaticManager.reset()
        }
    }

    private fun manageAutomaticMemory(forcePressure: Boolean) {
        val observation = automaticMemoryLifetime.withManagerLock {
            val nowMs = android.os.SystemClock.elapsedRealtime()
            val opus = if (BuildConfig.IS_TEST_VERSION && automaticMemoryEnabled.value)
                _opusMemorySession else null
            if (opus != null) {
                opusAutomaticManager.manageAutomaticMemory(forcePressure, nowMs)
            } else {
                opusAutomaticManager.reset()
                automaticManager.manageAutomaticMemory(forcePressure, nowMs)
            }
        }
        if (BuildConfig.IS_TEST_VERSION && observation != null && !automaticMemoryLifetime.closed) {
            // SharedPreferences work is on this management dispatcher, after the manager lock.
            synchronized(automaticCapacityHistoryLock) {
                if (automaticMemoryLifetime.closed) return@synchronized
                val today = java.time.LocalDate.now()
                val history = capacityHistoryStore(applicationContext)
                if (history.record(today, observation.minutes)) {
                    _automaticCapacityHistory.value = history.range(today)
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun handleStart() {
        // Re-checked here too, in addition to MainActivity's own re-check right before it builds
        // this Intent: defense in depth against any other caller of startIntent() in the future,
        // and against the (tiny but real) window between the tap and this method running.
        // AudioCaptureEngine.start() is documented to assume the caller already holds
        // RECORD_AUDIO and does not check it itself, so skipping this check here would let a
        // revoked-permission session crash instead of failing safely.
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "handleStart(): RECORD_AUDIO not granted, refusing to start capture")
            return
        }
        lifecycle.start {
            val automatic = AutomaticMemoryPolicy.enabledForBuild(automaticMemoryEnabled.value, BuildConfig.IS_TEST_VERSION)
            val alreadyAutomatic = if (automatic) prepareAutomaticSessionStart() else false
            startCaptureForSelectedFormat(automatic, alreadyAutomatic)
        }
        // No explicit refreshNotification() call here: the serviceScope collector registered in
        // onCreate() reacts to the engine.state emission engine.start() just produced. Relying on
        // that single reactive path (rather than this call site plus the collector) is the point
        // of the fix -- see onCreate()'s comment.
    }

    /** Shared teardown for both an explicit [ACTION_STOP] and a null-Intent OS restart (see
     * [onStartCommand]'s `START_NOT_STICKY` note) -- both want the same thing: stop capture, then
     * remove the notification and the service.
     *
     * `engine.stop()` blocks until the capture thread's cleanup -- including [RingBuffer.clear],
     * an `Arrays.fill` over the whole ring buffer -- has fully run, which is small at the default
     * retention window but can be seconds at a long one. Dispatched on the process queue with
     * [Dispatchers.Default] so that join never happens on this Service's main thread (PR #23
     * review, `@rev` finding 3), then hops back to Main to remove the notification and stop the
     * service only once capture has actually finished -- never before, so the persistent
     * notification (and the service itself) never disappear while the mic might still be open.
     */
    /**
     * Decides what a caught `startForeground()` refusal actually means for *this* delivery, and
     * always returns the value [onStartCommand] should return.
     *
     * The refusal is caught before the Intent's action has been dispatched, so the naive response
     * -- report an error and `stopSelf()` -- is wrong in two cases that both leave the microphone
     * open with nothing on screen showing it and no reachable path left to close it (PR #278
     * review: `@sec` and `@rev` independently blocked on this):
     *
     *  - **The delivery was a teardown request.** [ACTION_STOP], or the null Intent of an
     *    OS-initiated restart, means "tear this down". Neither needs a foreground promotion to
     *    succeed, and short-circuiting past the `when` in [onStartCommand] would silently drop
     *    the user's own Stop tap. Honour it, and report nothing: capture really did stop, exactly
     *    as asked, so there is no error to surface.
     *  - **Capture was genuinely live.** This instance holds no foreground notification, so the
     *    capture thread and `AudioRecord` cannot be left running behind it. Tear down for real and
     *    report the reason, so the stop the user did not ask for is not also unexplained.
     *
     * Never infer safety from an Idle snapshot: a worker may be opening capture concurrently.
     * Cancel unstarted admission and always queue teardown before reporting/removing the service.
     */
    private fun handleForegroundPromotionRefused(action: String?, refusalMessage: String): Int {
        lifecycle.refuse(if (action == ACTION_STOP || action == null) null else refusalMessage)
        return START_NOT_STICKY
    }

    /**
     * @param reportRefusalAfterStop when non-null, a `startForeground()` refusal message to record
     *   as [CaptureErrorReason.FOREGROUND_SERVICE_PROMOTION_REFUSED] *after* [AudioCaptureEngine.stop]
     *   has run. The ordering is load-bearing, not incidental: the engine deliberately refuses to
     *   overwrite a live `Recording`/`Paused` session with an Error, so reporting before the stop
     *   completes would be silently swallowed. Sequencing both inside this one coroutine is what
     *   makes the ordering guaranteed -- two separate `serviceScope.launch` calls on
     *   [Dispatchers.Default] would not be ordered with respect to each other.
     */
    private fun stopServiceCompletely(reportRefusalAfterStop: String? = null) {
        lifecycle.stop(reportRefusalAfterStop)
    }

    private fun handleStartForward() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "handleStartForward(): RECORD_AUDIO not granted, refusing to start")
            return
        }
        lifecycle.start {
            // Live must not attach to the old memory while a format/quality turn is saving it.
            // The active switch already exposes the SAVING notice to the UI.
            val memoryGateNeeded = BuildConfig.IS_TEST_VERSION && _memoryCoordinator != null
            if (memoryGateNeeded && !memoryTransitionLock.tryLock()) return@start
            try {
            val automatic = AutomaticMemoryPolicy.enabledForBuild(automaticMemoryEnabled.value, BuildConfig.IS_TEST_VERSION)
            val alreadyAutomatic = if (automatic) prepareAutomaticSessionStart() else false
            startCaptureForSelectedFormat(automatic, alreadyAutomatic)
            if (engine.isRunning()) {
                val session = _opusMemorySession
                if (session != null) {
                    if (!OpusForwardRecordingEngine.canStartAnother(opusLive)) return@start
                    val live = OpusForwardRecordingEngine(session, opusSink,
                        monotonicNanos = android.os.SystemClock::elapsedRealtimeNanos,
                        captureState = { engine.state.value },
                        onSaveResult = { result ->
                            runCatching {
                                cc.machado.audioblackbox.measurement.MemoryMeasurementLog.append(
                                    applicationContext, "mode=Opus live_result=${diagnosticSaveResult(result)} " +
                                        "priming_packets_dropped=${(result as? OpusMemorySave.Result.Saved)?.primingPacketsDropped ?: 0}")
                            }
                        },
                        entitlement = {
                            (application as? cc.machado.audioblackbox.AudioBlackboxApplication)
                                ?.proEntitlementRepository?.entitlement?.value
                                ?: cc.machado.audioblackbox.billing.Entitlement.Unknown
                        }, freeCapMillis = cc.machado.audioblackbox.export.liveRecordingCapMillis())
                    opusLive = live
                    serviceScope.launch {
                        publishOutcomes(live.state, EXPORT_OUTCOME_VISIBLE_MILLIS,
                            expires = { state ->
                                (state is ForwardRecordingState.Success && !state.freeLimitReached) ||
                                    state is ForwardRecordingState.Error
                            },
                            publish = { state ->
                                _forwardRecordingState.value = state
                                cc.machado.audioblackbox.notice.AppNotices.current()?.let {
                                    recordLiveNotice(it, state)
                                }
                                if (state is ForwardRecordingState.Error && state.reason ==
                                    cc.machado.audioblackbox.export.ForwardRecordingFailureReason.PARTIAL_FILE)
                                    publishMemoryNotice(MemorySwitchNotice.PARTIAL_FILE)
                                refreshNotification()
                            },
                            acknowledge = { live.acknowledgeTerminalState(it) })
                    }
                    serviceScope.launch {
                        val app = application as? cc.machado.audioblackbox.AudioBlackboxApplication
                        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
                        val entitlement = app?.billingRepository
                            ?.flatMapLatest { it?.entitlement ?:
                                flowOf(cc.machado.audioblackbox.billing.Entitlement.Unknown) }
                            ?: flowOf(cc.machado.audioblackbox.billing.Entitlement.Unknown)
                        clearFreeLimitNoticeOnPro(live.state, entitlement,
                            live::acknowledgeTerminalState)
                    }
                    live.start()
                } else forwardRecordingEngine.start()
            }
            } finally { if (memoryGateNeeded) memoryTransitionLock.unlock() }
        }
    }

    private fun handleStopForward() {
        enqueueCaptureCommand {
            if (_opusMemorySession != null) opusLive?.stop() else forwardRecordingEngine.stop()
        }
    }

    /** Issue #121: the single Save action always requests the full configured capacity from
     * [ExportEngine.export] -- [ExportEngine]/[cc.machado.audioblackbox.audio.RingBuffer.snapshot]
     * clamp that down to whatever is genuinely buffered if the buffer has not filled yet, so this
     * never has to duplicate that clamp. What it must not do is *label* the resulting file with
     * the requested capacity when less was actually buffered -- see [resolveSavedMinutes]'s doc
     * for why the label is computed from what's actually buffered at dispatch time instead. */
    private fun handleSave() {
        val opus = if (BuildConfig.IS_TEST_VERSION) _opusMemorySession else null
        if (opus != null) {
            serviceScope.launch(Dispatchers.Default) {
                if (opusExportState.value == ExportState.Exporting) return@launch
                val saveStarted = android.os.SystemClock.elapsedRealtime()
                opusExportState.value = ExportState.Exporting
                val buffered = opus.bufferedDurationMillis
                val minutes = buffered / 60_000L
                val suffix = if (minutes > 0) "${minutes}min" else "${buffered / 1_000L}s"
                val timestamp = java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm-ss",
                    java.util.Locale.US).format(java.util.Date(System.currentTimeMillis() - buffered))
                val name = "blackbox_${timestamp}_${suffix}.ogg"
                var written = 0L
                val result = opus.saveCurrent(name) { written = it }
                opusExportState.value = when (result) {
                    is OpusMemorySave.Result.Saved ->
                        ExportState.Success(name, written.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                    is OpusMemorySave.Result.Failed -> {
                        if (result.reason == OpusMemorySave.FailureReason.CLEANUP_FAILED)
                            publishMemoryNotice(MemorySwitchNotice.PARTIAL_FILE)
                        ExportState.Error(cc.machado.audioblackbox.export.ExportFailureReason.WRITE_FAILED,
                            if (result.reason == OpusMemorySave.FailureReason.CLEANUP_FAILED)
                                getString(cc.machado.audioblackbox.R.string.memory_partial_file)
                            else "Opus save failed: ${result.reason}")
                    }
                }
                cc.machado.audioblackbox.measurement.MemoryMeasurementLog.append(this@RecorderService,
                    "mode=Opus save_latency_ms=${android.os.SystemClock.elapsedRealtime() - saveStarted} " +
                        "save_result=${diagnosticSaveResult(result)} " +
                        "priming_packets_dropped=${(result as? OpusMemorySave.Result.Saved)?.primingPacketsDropped ?: 0}")
            }
            return
        }
        val requestedMinutes = effectiveCapacityMinutesFlow.value
        val bufferedMillis = engine.bufferedDurationMillis() ?: 0L
        // Automatic capacity is block aligned, not minute aligned. Include pause gaps in the
        // requested timeline so ExportEngine can retain every readable PCM byte at the edge.
        val requestedDurationMillis = requestedSaveDurationMillis(
            automatic = engine.automaticMemorySnapshot() != null,
            capacityMinutes = requestedMinutes,
            bufferedMillis = bufferedMillis,
            gapMillis = engine.gaps.value.sumOf { it.durationMillis },
        )
        val savedMinutes = resolveSavedMinutes(bufferedMillis, requestedMinutes)
        // Sub-minute save (issue #129 follow-up): a floored `0min` filename never overstates, but
        // for an evidentiary product it is useless for telling a 45s clip apart from an empty one
        // later. Only computed/used when savedMinutes is genuinely 0 -- see resolveSavedSeconds's
        // doc and ExportEngine.filenameFor's secondsLabel parameter.
        val savedSeconds = if (savedMinutes == 0) resolveSavedSeconds(bufferedMillis) else null
        // Dispatched off this Service's main thread for the same ANR reason as
        // stopServiceCompletely(): ExportEngine.export() is blocking I/O (ring buffer copy-out is
        // already bounded/off-thread by the time it gets here, but the WAV encode + MediaStore
        // write are real disk/IPC work). engine.readSince()/engine.gaps.value are read from this
        // background thread; both are documented safe to call from any thread (see
        // AudioCaptureEngine's field docs).
        //
        // No explicit refreshNotification() call here, same reasoning as handleStart(): the
        // serviceScope collector on exportEngine.state registered in onCreate() reacts to every
        // Exporting/Success/Error transition export() below produces, including the
        // EXPORT_ALREADY_IN_PROGRESS rejection ExportEngine itself now returns for a concurrent
        // call (double-tap on the notification's Save action, or an OS-redelivered Intent) --
        // that rejection still surfaces to the user as an Error state, it just isn't logged twice.
        serviceScope.launch(Dispatchers.Default) {
            val saveStarted = android.os.SystemClock.elapsedRealtime()
            val result = exportEngine.export(
                durationMillis = requestedDurationMillis,
                minutesLabel = savedMinutes,
                secondsLabel = savedSeconds,
            )
            if (BuildConfig.IS_TEST_VERSION) cc.machado.audioblackbox.measurement.MemoryMeasurementLog
                .append(this@RecorderService,
                    "mode=PCM save_latency_ms=${android.os.SystemClock.elapsedRealtime() - saveStarted} " +
                        "save_result=${diagnosticExportResult(result)}")
            when (result) {
                is ExportState.Success -> {
                    Log.i(TAG, "handleSave(): wrote ${result.displayName} (${result.bytesWritten} bytes)")
                }
                is ExportState.Error -> {
                    Log.w(TAG, "handleSave(): export failed (${result.reason}): ${result.message}")
                }
                else -> Unit
            }
        }
    }

    private fun currentNotification() = RecorderNotification.build(
        this,
        engine.state.value,
        engine.bufferedDurationMillis(),
        if (_opusMemorySession != null) opusExportState.value else exportEngine.state.value,
        capacityMinutes = effectiveCapacityMinutesFlow.value,
        forwardRecordingState = if (_opusMemorySession != null)
            opusLive?.state?.value ?: ForwardRecordingState.Idle else forwardRecordingEngine.state.value,
        bytesPerSecond = captureConfig.bytesPerSecond,
        // Read fresh (via the companion's qualityPreset getter) on every call, same reasoning as
        // captureConfig/engine above (issue #322/#341): a preset switch mid-session must show up
        // the next time this is rebuilt, not just at the next transition.
        qualityPreset = qualityPreset,
    )

    private fun refreshNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        manager.notify(RecorderNotification.NOTIFICATION_ID, currentNotification())
    }

    /** Maps the framework's configuration list onto the one field the decision needs, so
     * [MicrophoneSilencing.decide] never has to see a `Parcelable` it cannot be tested against. */
    private fun List<AudioRecordingConfiguration>.toActiveCaptures(): List<ActiveCapture> =
        map { ActiveCapture(sessionId = it.clientAudioSessionId, isSilenced = it.isClientSilenced) }

    private fun applySilencingDecision(active: List<ActiveCapture>) {
        applyServiceSilencingDecision(engine, active)
    }

    /**
     * Re-derives the pause/resume decision from the framework's *current* state rather than
     * waiting for another `onRecordingConfigChanged` (issue #155).
     *
     * The callback above is edge-triggered: it only runs when some recording configuration
     * changes. Every recovery from a silenced state therefore depends on an event that may simply
     * never arrive -- and because being wrongly stuck in Paused means the ring buffer silently
     * holds nothing while the notification still reads as running, "we believe the event always
     * arrives" is not a strong enough basis for the one failure mode that destroys the product.
     * This is the level-triggered counterpart: it asks the framework what is true right now.
     */
    private fun reconcileSilencing() {
        applySilencingDecision(audioManager.activeRecordingConfigurations.toActiveCaptures())
    }

    companion object {
        @Volatile private var measurementContext: Context? = null
        private fun logSwitchTelemetry(startedAtMs: Long,
            result: MemoryFormatSwitchCoordinator.SwitchResult, oldOpus: OpusMemorySession?,
            oldPcm: PcmMemorySession?) {
            val context = measurementContext ?: return
            runCatching {
                cc.machado.audioblackbox.measurement.MemoryMeasurementLog.append(context,
                    "mode=switch duration_ms=${android.os.SystemClock.elapsedRealtime() - startedAtMs} " +
                        "result=${diagnosticSwitchResult(result)} " +
                        "priming_packets_dropped=${oldOpus?.lastSwitchPrimingPacketsDropped ?: 0} " +
                        "pcm_lost_bytes=${oldPcm?.lastSwitchLostBytes ?: 0}")
            }
        }
        @Volatile private var _opusMemorySession: OpusMemorySession? = null
        @Volatile private var opusLive: OpusForwardRecordingEngine? = null
        @Volatile private var _memoryCoordinator: MemoryFormatSwitchCoordinator? = null
        private val memoryTransitionLock = java.util.concurrent.locks.ReentrantLock()
        private val memoryCleanupLock = Any()
        @Volatile private var cleanupScheduled: MemoryFormatSwitchCoordinator? = null
        private val _memoryNotice = MutableStateFlow(MemorySwitchNotice.NONE)
        val memoryNotice: StateFlow<MemorySwitchNotice> = _memoryNotice.asStateFlow()
        /** Post at the occurrence, since StateFlow suppresses equal consecutive failures. */
        internal fun publishMemoryNotice(value: MemorySwitchNotice,
            center: cc.machado.audioblackbox.notice.NoticeCenter? =
                cc.machado.audioblackbox.notice.AppNotices.current()) {
            _memoryNotice.value = value
            if (!BuildConfig.IS_TEST_VERSION) return
            val type = when (value) {
                MemorySwitchNotice.SWITCH_FAILED -> cc.machado.audioblackbox.notice.NoticeType.SWITCH_FAILED
                MemorySwitchNotice.ENCODER_FAILED -> cc.machado.audioblackbox.notice.NoticeType.ENCODER_FAILED
                MemorySwitchNotice.PARTIAL_FILE -> cc.machado.audioblackbox.notice.NoticeType.PARTIAL_FILE
                else -> null
            }
            type?.let { center?.post(it) }
        }
        @Volatile private var _opusFallbackNextSession: Boolean = false
        // Process lifetime: old-instance cleanup and new-instance starts share one ordering.
        private val processCaptureCommands by lazy {
            CaptureCommandQueue(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))
        }
        private val captureOwnership = CaptureOwnership()
        private const val TAG = "RecorderService"
        private const val MILLIS_PER_MINUTE = 60_000L
        private const val MIN_EXPORT_ANIMATION_MILLIS = 500L

        // How long a Save outcome (Success/Error) stays reflected in the persistent notification
        // before exportEngine's state is reset to Idle -- see the onCreate() collector comment.
        private const val EXPORT_OUTCOME_VISIBLE_MILLIS = 8_000L

        // How often, while Paused, to re-ask the framework whether we are still silenced
        // (issue #155). Only ever runs in the Paused state, so this is not a background poll on a
        // healthy session. Short enough that a missed un-silencing event costs seconds of audio
        // rather than the whole session, long enough that a genuine interruption (a phone call)
        // is not re-queried dozens of times for no benefit.
        private const val SILENCING_RECHECK_INTERVAL_MILLIS = 5_000L

        const val ACTION_START = "cc.machado.audioblackbox.service.action.START"
        const val ACTION_STOP = "cc.machado.audioblackbox.service.action.STOP"
        const val ACTION_SAVE = "cc.machado.audioblackbox.service.action.SAVE"
        const val ACTION_START_FORWARD = "cc.machado.audioblackbox.service.action.START_FORWARD"
        const val ACTION_STOP_FORWARD = "cc.machado.audioblackbox.service.action.STOP_FORWARD"

        /**
         * The minute label a Save should carry -- for the exported file's name ([handleSave]) and
         * for the notification's own Save action label ([cc.machado.audioblackbox.service.RecorderNotification.build])
         * -- computed from what is *actually* buffered, never from [capacityMinutes] (issue #121).
         * Before the buffer fills, [bufferedMillis] is the smaller number; labeling either surface
         * with the full configured capacity instead would promise more than the save actually
         * delivers, exactly the dishonesty issue #121 exists to close. Floors to whole minutes
         * (matching the old chip selector's "only X min available" convention) and is clamped to
         * [capacityMinutes] as a defensive upper bound -- a reading momentarily above capacity
         * (e.g. a stale poll racing a capacity shrink) must never be reported as more than what was
         * actually requested.
         */
        fun resolveSavedMinutes(bufferedMillis: Long, capacityMinutes: Int): Int =
            (bufferedMillis / MILLIS_PER_MINUTE).toInt().coerceIn(0, capacityMinutes)

        /** Preserve a block-aligned automatic window's sub-minute tail and its pause timeline. */
        fun requestedSaveDurationMillis(automatic: Boolean, capacityMinutes: Int,
            bufferedMillis: Long, gapMillis: Long): Long = if (automatic)
            bufferedMillis.coerceAtLeast(0L).coerceAtMost(Long.MAX_VALUE - gapMillis.coerceAtLeast(0L)) +
                gapMillis.coerceAtLeast(0L)
        else capacityMinutes.toLong() * MILLIS_PER_MINUTE

        /**
         * The whole-seconds label for a sub-minute save (issue #129 follow-up): both
         * [handleSave]'s exported filename and [cc.machado.audioblackbox.service.RecorderNotification.saveActionLabel]
         * call this -- never re-derive it independently -- so the two surfaces can't drift apart
         * on this narrower case the same way [resolveSavedMinutes] already guarantees for the
         * whole-minutes case. Only meaningful (and only ever called) when [resolveSavedMinutes]
         * itself resolved to `0`; floors to whole seconds and clamps to `0..59` so it can never
         * read `60s` (which would just be the `1min` case misrepresented) nor overstate a
         * momentarily stale reading.
         */
        fun resolveSavedSeconds(bufferedMillis: Long): Int =
            (bufferedMillis / 1000L).coerceIn(0L, 59L).toInt()

        // Built from PreloadedRetentionWindow.minutes (issue #45), not the bare
        // AudioConfig.DEFAULT_BUFFER_DURATION_MINUTES constant: AudioBlackboxApplication.onCreate
        // always runs before anything can touch this companion object, so by the time either
        // `captureConfig` or `engine` below is first referenced, PreloadedRetentionWindow already
        // holds whatever was actually persisted (or the constant, on first run / a fresh install --
        // see PreloadedRetentionWindow's own doc for why that fallback is safe).
        //
        // `var`, not `val`, and mutated only by `rebuildEngineIfIdle` below -- shared with the
        // exportEngine instance property (see above) so the payload encoder always matches the
        // config the ring buffer was actually captured at, never a hardcoded/independent copy.
        //
        // `@Volatile` (`@techlead` adjudication on PR #57, item 2): the single writer today is
        // `rebuildEngineIfIdle`, but readers are not single -- `RecorderService.captureConfig`/
        // `.engine` are read from `DashboardViewModel` on the main thread and from this service's
        // own coroutines on `Dispatchers.Default`. Without `@Volatile` a non-synchronized `var`
        // gives no cross-thread visibility guarantee under the JVM memory model, so a reader on
        // another thread could keep observing the pre-rebuild reference indefinitely -- the same
        // family of bug as issue #30 (a frozen notification invisible across four review rounds).
        // This is defensive, not a fix for an observed bug: it costs nothing at runtime and closes
        // that class of doubt for the price of one keyword. Not unit-testable (JMM visibility is
        // not something a single-JVM test can observe either way), so no test is attached to this.
        @Volatile
        private var _captureConfig = PreloadedRetentionWindow.preset.config(
            bufferDurationMinutes = PreloadedRetentionWindow.minutes,
        )
        val captureConfig: AudioConfig get() = _captureConfig

        // Single engine instance for the process lifetime, deliberately not scoped to a Service
        // instance: this is what makes the ring buffer survive Activity destruction (rotation,
        // recents-swipe) -- only losing the whole process kills it, which is unavoidable for a
        // RAM-only buffer regardless of where the reference lives.
        //
        // `var`, not `val` (issue #45): while the engine is Idle there is no live ring buffer to
        // resize in place, so a retention-window change reaching an Idle engine means constructing
        // a brand new AudioCaptureEngine and replacing this reference wholesale -- see
        // `rebuildEngineIfIdle`. (The Recording/Paused case is different and does not go through
        // this path at all: `switchSettings` resizes the *live* buffer in place via
        // `RingBuffer.resize`, issue #223, subject to the memory-budget refusal added by issue
        // #272 -- see that method's own doc.) `attachEngineForwarding`/`captureState` handle every
        // other reader of this engine's state staying correct across an `rebuildEngineIfIdle`
        // replacement instead of latching onto a reference that is about to go stale.
        //
        // `@Volatile` -- same reasoning as `_captureConfig` above (`@techlead` adjudication on
        // PR #57, item 2): `engine` is read from multiple threads, and only the writer
        // (`rebuildEngineIfIdle`) being single does not give readers on other threads a visibility
        // guarantee over a plain `var`.
        @Volatile private var recoveryApplicationContext: Context? = null
        private fun captureEngine(config: AudioConfig) = AudioCaptureEngine(
            config = config,
            recoveryEnabled = BuildConfig.IS_TEST_VERSION,
            recoveryAllowed = {
                recoveryApplicationContext?.let { context ->
                    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED
                } ?: false
            },
            recoveryLogger = { report ->
                recoveryApplicationContext?.let { context ->
                    cc.machado.audioblackbox.measurement.AudioInputDiagnostics.append(
                        context, report.diagnostic())
                }
            },
        )
        @Volatile private var _engine = captureEngine(_captureConfig)
        val engine: AudioCaptureEngine get() = _engine
        @Volatile private var activeInputRegistry: AudioInputRegistry? = null
        @Volatile private var activePreferredInputBeforeStart: ((android.media.AudioRecord, String) -> Unit)? = null
        private val _audioInputState = MutableStateFlow(AudioInputState())
        val audioInputState: StateFlow<AudioInputState> = _audioInputState.asStateFlow()
        private val _recorderRevision = MutableStateFlow(0L)
        private val recorderRevision: StateFlow<Long> = _recorderRevision.asStateFlow()
        private val _inputReturnedToDevice = MutableStateFlow(false)
        val inputReturnedToDevice: StateFlow<Boolean> = _inputReturnedToDevice.asStateFlow()

        // Forwarded mirror of whatever `_engine.state` currently is (issue #45), re-subscribed by
        // `attachEngineForwarding` every time `_engine` is replaced. Every caller that used to read
        // `engine.state` directly (RecorderService's own onCreate() collector,
        // PeriodicNotificationRefresher, DashboardViewModel) reads this instead, specifically so a
        // retention-window rebuild mid-process cannot leave any of them permanently watching an
        // abandoned engine's StateFlow -- a bound reference captured once (the way `engine.state`
        // used to be handed out) would never see another transition once `_engine` moves on.
        private val _captureState = MutableStateFlow<CaptureState>(_engine.state.value)
        val captureState: StateFlow<CaptureState> = _captureState.asStateFlow()

        // Forwarded the same way and for the same reason as `captureState` above: a
        // retention-window rebuild replaces `_engine` wholesale, and a collector bound directly to
        // the old engine's `inputLevel` would sit at its last value forever after that -- a frozen
        // meter, which is precisely the failure this level was made real to avoid.
        private val _inputLevel = MutableStateFlow(0f)
        val inputLevel: StateFlow<Float> = _inputLevel.asStateFlow()

        private var engineForwardingJob: Job? = null
        private var levelForwardingJob: Job? = null

        // Companion-owned, process-lifetime scope for the forwarding job above -- mirrors
        // `engine`'s own "lives in Companion, not inside any Activity/Service instance" lifetime
        // (see class doc) rather than any one Service instance's `serviceScope`, which is cancelled
        // on that instance's onDestroy() while `engine`/`captureState` must keep working across
        // Service instance recreation.
        //
        // Dispatchers.Unconfined, not Dispatchers.Main.immediate: this companion object is touched
        // by plain JVM unit tests (no Android `Looper`/`Dispatchers.setMain` available) as well as
        // the real app process, and forwarding a value from one `MutableStateFlow` into another has
        // no main-thread-affinity requirement -- `MutableStateFlow.value`'s setter is thread-safe on
        // its own. Unconfined just means "run the forwarding on whatever thread the source engine's
        // state actually changed on", which is exactly what happens anyway.
        private val forwardingScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        private var recorderForwardingJob: Job? = null
        private var inputReturnForwardingJob: Job? = null

        init {
            attachEngineForwarding(_engine)
        }

        private fun attachEngineForwarding(newEngine: AudioCaptureEngine) {
            inputReturnForwardingJob?.cancel()
            _inputReturnedToDevice.value = false
            if (BuildConfig.IS_TEST_VERSION) inputReturnForwardingJob = forwardingScope.launch {
                newEngine.inputReturnedToDevice.collect { _inputReturnedToDevice.value = it }
            }
            recorderForwardingJob?.cancel()
            if (BuildConfig.IS_TEST_VERSION) recorderForwardingJob = forwardingScope.launch {
                newEngine.recorderRevision.collect { _recorderRevision.value += 1 }
            }
            engineForwardingJob?.cancel()
            engineForwardingJob = forwardingScope.launch {
                newEngine.state.collect { state ->
                    _captureState.value = state
                    // Issue #346: every CaptureState.Error transition -- not only the
                    // UNEXPECTED_CAPTURE_FAILURE reason AudioCaptureEngine's captureFailureLogger
                    // seam covers via Log.e -- gets a durable entry, from this one place, so a
                    // start()/switchConfig() failure (UNSUPPORTED_CONFIG,
                    // AUDIO_RECORD_INIT_FAILED, a read error, BUFFER_ALLOCATION_FAILED, or
                    // FOREGROUND_SERVICE_PROMOTION_REFUSED) is reviewable after the fact the same
                    // way an export/forward-recording failure already is. This does not duplicate
                    // captureFailureLogger's own Log.e -- that seam stays exactly as documented
                    // there ("not a new, parallel logging channel"); this is simply the durable
                    // sink for the CaptureState this same failure already produces, wired at the
                    // single point (this collector) every engine replacement re-subscribes to.
                    if (state is CaptureState.Error) {
                        cc.machado.audioblackbox.export.logExportError(
                            file = cc.machado.audioblackbox.ErrorLogFileHolder.file,
                            clock = System::currentTimeMillis,
                            component = "AudioCaptureEngine",
                            reason = state.reason.name,
                            message = state.message,
                            exception = null,
                        )
                    }
                }
            }
            levelForwardingJob?.cancel()
            _inputLevel.value = 0f
            levelForwardingJob = forwardingScope.launch {
                newEngine.inputLevel.collect { _inputLevel.value = it }
            }
        }

        // Reactive mirror of captureConfig.bufferDurationMinutes (issue #45, extending issue #40
        // item 3's `bufferDurationMinutes` below): DashboardViewModel's retention/capacity display
        // needs to react to a rebuild without needing its own ViewModel recreated, the same reason
        // `captureState` exists above instead of a plain `engine.state` reference.
        private val _bufferDurationMinutesFlow = MutableStateFlow(_captureConfig.bufferDurationMinutes)
        val bufferDurationMinutesFlow: StateFlow<Int> = _bufferDurationMinutesFlow.asStateFlow()

        private val _effectiveCapacityMinutesFlow = MutableStateFlow(_captureConfig.bufferDurationMinutes)
        val effectiveCapacityMinutesFlow: StateFlow<Int> = _effectiveCapacityMinutesFlow.asStateFlow()

        private val _automaticMemoryEnabled = MutableStateFlow(false)
        val automaticMemoryEnabled: StateFlow<Boolean> = _automaticMemoryEnabled.asStateFlow()
        private val _automaticCutWarning = MutableStateFlow(false)
        val automaticCutWarning: StateFlow<Boolean> = _automaticCutWarning.asStateFlow()
        private val automaticCapacityHistoryLock = Any()
        private val _automaticCapacityHistory = MutableStateFlow<Pair<Int, Int>?>(null)
        val automaticCapacityHistory: StateFlow<Pair<Int, Int>?> = _automaticCapacityHistory.asStateFlow()

        private fun capacityHistoryStore(context: Context): AutomaticCapacityHistory {
            val prefs = context.getSharedPreferences("automatic_memory", Context.MODE_PRIVATE)
            return AutomaticCapacityHistory(object : AutomaticCapacityHistory.Storage {
                override fun read(): String? = prefs.getString("daily_capacity", null)
                override fun write(value: String) { prefs.edit().putString("daily_capacity", value).apply() }
            })
        }

        fun automaticCapacityHistoryDiagnostic(context: Context): String =
            capacityHistoryStore(context).diagnosticLine(java.time.LocalDate.now())

        fun hasAutomaticCapacityHistory(context: Context): Boolean =
            capacityHistoryStore(context).hasData(java.time.LocalDate.now())

        fun refreshAutomaticCapacityHistory(context: Context) {
            if (BuildConfig.IS_TEST_VERSION) {
                _automaticCapacityHistory.value = capacityHistoryStore(context).range(java.time.LocalDate.now())
            }
        }

        fun loadAutomaticMemoryPreference(context: Context) {
            _automaticMemoryEnabled.value = AutomaticMemoryPolicy.enabledForBuild(
                context.getSharedPreferences("automatic_memory", Context.MODE_PRIVATE).getBoolean("enabled", false),
                BuildConfig.IS_TEST_VERSION,
            )
            if (_engine.automaticMemorySnapshot() == null) {
                _effectiveCapacityMinutesFlow.value = if (_automaticMemoryEnabled.value) {
                    _opusMemorySession?.capacityMinutes ?: AutomaticMemoryPolicy.MIN_MINUTES
                } else _captureConfig.bufferDurationMinutes
            }
            if (BuildConfig.IS_TEST_VERSION) refreshAutomaticCapacityHistory(context)
            else _automaticCapacityHistory.value = null
        }

        fun setAutomaticMemoryEnabled(context: Context, enabled: Boolean): Boolean {
            if (!BuildConfig.IS_TEST_VERSION || captureState.value is CaptureState.Recording ||
                captureState.value is CaptureState.Paused ||
                captureState.value is CaptureState.Recovering) return false
            context.getSharedPreferences("automatic_memory", Context.MODE_PRIVATE).edit()
                .putBoolean("enabled", enabled).apply()
            _automaticMemoryEnabled.value = enabled
            _automaticCutWarning.value = false
            _effectiveCapacityMinutesFlow.value = if (enabled) {
                AutomaticMemoryPolicy.MIN_MINUTES
            } else _captureConfig.bufferDurationMinutes
            return true
        }

        private val _qualityPresetFlow = MutableStateFlow(PreloadedRetentionWindow.preset)
        val qualityPresetFlow: StateFlow<QualityPreset> = _qualityPresetFlow.asStateFlow()

        private val _isServiceRunning = MutableStateFlow(false)
        val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

        // Public mirror of captureConfig.bufferDurationMinutes (issue #40 item 3 -- `@rev` finding
        // on issue #6): DashboardViewModel used to default its own capacityMinutes to the bare
        // AudioConfig.DEFAULT_BUFFER_DURATION_MINUTES constant, which happens to match this today
        // but nothing kept the two in sync structurally. Exposing the real value here, the same
        // way `engine` itself is exposed, means the dashboard's denominator can never drift from
        // whatever capacity this service is actually running with. Kept as a plain `Int` getter
        // (alongside `bufferDurationMinutesFlow` above) for callers that only need "the current
        // value right now" and do not want to collect a Flow for it (e.g. `saveIntent`'s default
        // parameter below).
        val bufferDurationMinutes: Int get() = _captureConfig.bufferDurationMinutes

        val qualityPreset: QualityPreset get() = _qualityPresetFlow.value

        // Published mirror of the current Service instance's exportEngine.state (issue #40 item 2
        // -- see the onCreate() collector that forwards into this). Starts at Idle, same as a
        // freshly constructed ExportEngine would, so a dashboard observing this before the service
        // has ever been created sees exactly what it would see after -- no export has happened.
        private val _exportState = MutableStateFlow<ExportState>(ExportState.Idle)
        val exportState: StateFlow<ExportState> = _exportState.asStateFlow()

        /** True while the test build owns a compressed memory session. */
        val isOpusMemoryActive: Boolean get() = BuildConfig.IS_TEST_VERSION && _opusMemorySession != null

        /** Called off the UI thread. Preference persistence belongs to the atomic turn. */
        fun switchMemoryFormat(format: SaveAudioFormat): Boolean {
            if (!BuildConfig.IS_TEST_VERSION) return false
            if (!memoryTransitionLock.tryLock()) return false
            try {
                val coordinator = _memoryCoordinator ?: return false
                if (!_engine.isRunning() || opusLive?.isActive == true ||
                    _forwardRecordingState.value is ForwardRecordingState.Recording)
                    return false
                if (_engine.activeConfig.sampleRateHz != _captureConfig.sampleRateHz ||
                    _engine.activeConfig.channelCount != _captureConfig.channelCount) return false
                if (coordinator.hasRetainedOldMemory || coordinator.pendingPreferenceProfile != null) {
                    val retryName = ForwardRecordingEngine.generateDisplayName(java.util.Date(),
                        if (coordinator.profile.format == SaveAudioFormat.OPUS) "aac" else "ogg")
                        .replace("_forward.", "_switch_retry.")
                    when (coordinator.retryRetainedOld(retryName)) {
                        is MemoryFormatSwitchCoordinator.RetryResult.Failed,
                        MemoryFormatSwitchCoordinator.RetryResult.PreferenceStillPending -> {
                            publishMemoryNotice(MemorySwitchNotice.PARTIAL_FILE)
                            return false
                        }
                        else -> Unit
                    }
                }
                val next = MemoryFormatSwitchCoordinator.MemoryProfile(format, _captureConfig)
                val oldExtension = if (coordinator.profile.format == SaveAudioFormat.OPUS) "ogg" else "aac"
                val name = ForwardRecordingEngine.generateDisplayName(java.util.Date(), oldExtension)
                    .replace("_forward.", "_switch.")
                _memoryNotice.value = MemorySwitchNotice.SAVING
                val switchStarted = android.os.SystemClock.elapsedRealtime()
                val oldOpus = coordinator.activeSession as? OpusMemorySession
                val oldPcm = coordinator.activeSession as? PcmMemorySession
                val result = coordinator.switchTo(next, name)
                logSwitchTelemetry(switchStarted, result, oldOpus, oldPcm)
                if (_memoryCoordinator !== coordinator || !_engine.isRunning()) return false
                return when (result) {
                    is MemoryFormatSwitchCoordinator.SwitchResult.AlreadySelected -> {
                        _memoryNotice.value = MemorySwitchNotice.NONE
                        true
                    }
                    is MemoryFormatSwitchCoordinator.SwitchResult.Switched -> {
                        _engine.adoptMemorySessionRing()
                        if (_automaticMemoryEnabled.value) {
                            _effectiveCapacityMinutesFlow.value =
                                _opusMemorySession?.capacityMinutes
                                    ?: AutomaticMemoryPolicy.MIN_MINUTES
                        }
                        _memoryNotice.value = MemorySwitchNotice.NONE
                        true
                    }
                    is MemoryFormatSwitchCoordinator.SwitchResult.OldMemoryRetained -> {
                        _engine.adoptMemorySessionRing()
                        if (_automaticMemoryEnabled.value) {
                            _effectiveCapacityMinutesFlow.value =
                                _opusMemorySession?.capacityMinutes
                                    ?: AutomaticMemoryPolicy.MIN_MINUTES
                        }
                        publishMemoryNotice(MemorySwitchNotice.PARTIAL_FILE)
                        false
                    }
                    is MemoryFormatSwitchCoordinator.SwitchResult.FailedBeforeTurn -> {
                        publishMemoryNotice(if (result.reason ==
                            MemoryFormatSwitchCoordinator.Reason.CLEANUP)
                            MemorySwitchNotice.PARTIAL_FILE else MemorySwitchNotice.SWITCH_FAILED)
                        false
                    }
                }
            } finally {
                if (_memoryNotice.value == MemorySwitchNotice.SAVING)
                    publishMemoryNotice(MemorySwitchNotice.SWITCH_FAILED)
                memoryTransitionLock.unlock()
            }
        }

        private val _exportProgress = MutableStateFlow<Int?>(null)
        val exportProgress: StateFlow<Int?> = _exportProgress.asStateFlow()

        private val _forwardRecordingState = MutableStateFlow<ForwardRecordingState>(ForwardRecordingState.Idle)
        val forwardRecordingState: StateFlow<ForwardRecordingState> = _forwardRecordingState.asStateFlow()

        fun startIntent(context: Context): Intent =
            Intent(context, RecorderService::class.java).setAction(ACTION_START)

        fun stopIntent(context: Context): Intent =
            Intent(context, RecorderService::class.java).setAction(ACTION_STOP)

        fun startForwardIntent(context: Context): Intent =
            Intent(context, RecorderService::class.java)
                .setAction(ACTION_START_FORWARD)

        fun stopForwardIntent(context: Context): Intent =
            Intent(context, RecorderService::class.java).setAction(ACTION_STOP_FORWARD)

        /** Issue #121 retired the dashboard's 5/15/30-minute window selector: `ACTION_SAVE` no
         * longer carries a requested window at all -- every Save, from the dashboard or the
         * notification, means exactly the same thing:
         * "export everything currently buffered". [handleSave] still requests the full configured
         * capacity from [cc.machado.audioblackbox.export.ExportEngine]; that engine clamps it down
         * to what is genuinely buffered if the buffer has not filled yet (see
         * [cc.machado.audioblackbox.audio.RingBuffer.snapshot]), and [resolveSavedMinutes] labels
         * the resulting file honestly rather than with the requested capacity. */
        fun saveIntent(context: Context): Intent =
            Intent(context, RecorderService::class.java).setAction(ACTION_SAVE)

        // Non-null exactly while there is an unacknowledged, real "your settings change could not
        // be applied" refusal (issue #272) -- the visible-error counterpart to `clampNoticeFlow`
        // for the case a resize is refused *at commit time*, which can differ from what the
        // settings screen's own advisory ceiling predicted (that ceiling is calculated when the
        // screen loads; the live heap footprint can grow in between -- reopening the app and
        // committing again 11 seconds later is exactly the sequence that reproduced this).
        private val _resizeRefusal = MutableStateFlow<SwitchConfigResult.BufferResizeRefused?>(null)
        val resizeRefusalFlow: StateFlow<SwitchConfigResult.BufferResizeRefused?> = _resizeRefusal.asStateFlow()

        fun acknowledgeResizeRefusal() {
            _resizeRefusal.value = null
        }

        // ---- Issue #298: dynamic retention ceiling ----

        // The second, independent memory-budget term (ActivityManager.MemoryInfo.availMem) --
        // `null` (heap-only) until a real Service instance's onCreate() wires the real Context-
        // backed reading (see onCreate()'s comment). A JVM test never sets this, matching every
        // other companion-level provider's "real production value, injectable seam for tests"
        // shape below.
        var availableSystemBytesProvider: () -> Long? = { DeviceMemoryBudget.availableSystemBytesProvider() }

        fun currentBufferAllocationBytes(): Long =
            _opusMemorySession?.totalBudgetedBytes
                ?: _engine.automaticMemorySnapshot()?.allocatedBytes
                ?: _engine.capacityBytes()?.toLong() ?: 0L

        init {
            DeviceMemoryBudget.currentBufferAllocationBytesProvider = ::currentBufferAllocationBytes
        }

        // The single source of truth for "what is this device's ceiling for this preset, right
        // now" -- real production behaviour reads the live JVM heap plus whatever
        // availableSystemBytesProvider currently reports; a test substitutes a fixed value instead
        // of depending on the test JVM's own, environment-dependent heap size (this companion
        // object's `var`s are also why RecorderServiceRetentionWindowTest resets this in
        // tearDown -- see that test's setUp/tearDown).
        internal fun retentionCeiling(
            preset: QualityPreset,
            memoryBudget: cc.machado.audioblackbox.audio.MemoryBudget = cc.machado.audioblackbox.audio.MemoryBudget.REAL,
            allocationBytes: Long = currentBufferAllocationBytes(),
            availableSystemBytes: Long? = availableSystemBytesProvider(),
        ): Int =
            DeviceMemoryBudget.currentMaxRetentionMinutes(
                preset = preset,
                memoryBudget = memoryBudget,
                availableSystemBytes = availableSystemBytes,
                currentBufferAllocationBytes = allocationBytes,
            )

        var maxRetentionMinutesProvider: (QualityPreset) -> Int = { retentionCeiling(it) }

        /**
         * Recalculates this device's current ceiling for the active [QualityPreset] and clamps
         * [captureConfig] down to it if the engine is [CaptureState.Idle] and the currently
         * configured `bufferDurationMinutes` no longer fits -- a release whose own resident
         * footprint grows must not leave a stale, too-large window in force just because the user
         * never reopened Settings (issue #298). A no-op whenever the current value already fits, or
         * whenever the engine is not Idle -- matching [rebuildEngineIfIdle]'s own contract: a live
         * session's buffer is resized in place elsewhere ([switchSettings]), never discarded here.
         *
         * Called from [onCreate] at every service start with the real, production
         * [maxRetentionMinutesProvider]; also the seam a JVM test drives with a fixed provider to
         * exercise this path without a real `Service`/`Context`.
         *
         * `@rev` review on PR #300, finding 2 (MEDIUM): the [ceiling] this computes is the *exact*
         * value threaded into [rebuildEngineIfIdleAt] below, not re-derived a second time from the
         * companion-level [maxRetentionMinutesProvider] the way [rebuildEngineIfIdle]'s own
         * `require` used to -- so a caller-supplied [maxRetentionMinutesProvider] parameter here can
         * never diverge from what actually gets validated, by construction, rather than by every
         * caller happening to pass matching values.
         */
        fun reconcileRetentionCeiling(
            maxRetentionMinutesProvider: (QualityPreset) -> Int = RecorderService.maxRetentionMinutesProvider,
        ): Boolean {
            val preset = _qualityPresetFlow.value
            val ceiling = maxRetentionMinutesProvider(preset)
            val current = _captureConfig.bufferDurationMinutes
            if (current <= ceiling) return false
            return rebuildEngineIfIdleAt(newBufferDurationMinutes = ceiling, newPreset = preset, ceiling = ceiling)
        }

        /**
         * Switches retention duration and/or quality preset dynamically (issues #194, #223).
         * If the engine is recording or paused, dynamically resizes the buffer and/or switches
         * the capture format seamlessly without discarding surviving buffered audio.
         *
         * Returns `false`, and leaves every committed field ([captureConfig],
         * [bufferDurationMinutesFlow], [qualityPresetFlow]) completely unchanged, if the live
         * buffer's resize is refused (issue #272) -- committing these fields unconditionally,
         * the way this used to, would desync them from what the ring buffer is actually running
         * at the moment a resize cannot fit. [resizeRefusalFlow] carries the refusal for the UI
         * to surface; capture keeps running unaffected at its previous configuration either way.
         *
         * ## Over-ceiling is a refusal, not a crash (issue #317)
         * [maxRetentionMinutesProvider] samples a live, non-stationary memory budget -- it can
         * legitimately be lower right now than it was when [newBufferDurationMinutes] was offered
         * to the user (the settings stepper's own bound, sampled up to `DEBOUNCE_MILLIS` earlier).
         * That is a runtime condition, never a caller bug, so it must never reach a `require()`:
         * doing exactly that shipped four production `FATAL EXCEPTION`s (measured ceilings 90, 95,
         * 95, 5 across the four crashes -- a different sample every time). `require()` below is
         * kept only for [newBufferDurationMinutes] failing [isOnStepAndAtLeastMinimum] -- off-step
         * or below the product floor, which the stepper never legitimately offers, so that shape
         * really is a programming error. An over-ceiling-but-otherwise-valid value is routed
         * through the exact same [SwitchConfigResult.BufferResizeRefused]/[resizeRefusalFlow]
         * channel a live buffer's own memory-fit refusal already uses (issue #272), rather than a
         * silent clamp: the previous, still-running setting stays in force and the caller ([
         * SettingsViewModel.commitPending]) keeps the requested values pending and shows the
         * refusal notice, exactly as it does for an engine-refused resize -- one signal
         * for "this could not be applied", not two.
         */
        fun switchSettings(
            newBufferDurationMinutes: Int = _captureConfig.bufferDurationMinutes,
            newPreset: QualityPreset = _qualityPresetFlow.value,
        ): Boolean {
            val lockNeeded = BuildConfig.IS_TEST_VERSION && _engine.isRunning() &&
                _memoryCoordinator != null
            if (lockNeeded && !memoryTransitionLock.tryLock()) return false
            try {
                return switchSettingsInsideTransition(newBufferDurationMinutes, newPreset)
            } finally {
                if (lockNeeded) {
                    if (_memoryNotice.value == MemorySwitchNotice.SAVING)
                        publishMemoryNotice(MemorySwitchNotice.SWITCH_FAILED)
                    memoryTransitionLock.unlock()
                }
            }
        }

        private fun switchSettingsInsideTransition(
            newBufferDurationMinutes: Int,
            newPreset: QualityPreset,
        ): Boolean {
            val automaticActive = _automaticMemoryEnabled.value &&
                (_engine.automaticMemorySnapshot() != null || _opusMemorySession != null)
            if (automaticActive && newBufferDurationMinutes != _captureConfig.bufferDurationMinutes) return false
            require(isOnStepAndAtLeastMinimum(newBufferDurationMinutes)) {
                "newBufferDurationMinutes must be at least ${AudioConfig.RETENTION_WINDOW_MIN_MINUTES} " +
                    "and a multiple of ${AudioConfig.RETENTION_WINDOW_STEP_MINUTES}, was $newBufferDurationMinutes"
            }
            val ceiling = maxRetentionMinutesProvider(newPreset)
            if (!automaticActive && newBufferDurationMinutes > ceiling) {
                val requestedCapacityBytes = newPreset.config(bufferDurationMinutes = newBufferDurationMinutes)
                    .totalBufferBytes.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
                val ceilingCapacityBytes = newPreset.config(bufferDurationMinutes = ceiling).totalBufferBytes
                _resizeRefusal.value = SwitchConfigResult.BufferResizeRefused(
                    ResizeOutcome.Refused(
                        requestedCapacityBytes = requestedCapacityBytes,
                        projectedPeakBytes = requestedCapacityBytes.toLong(),
                        maxHeapBytes = ceilingCapacityBytes,
                    ),
                )
                return false
            }
            val newConfig = newPreset.config(bufferDurationMinutes = newBufferDurationMinutes)
            // An Opus Live file follows its current worker. A codec-quality turn would seal and
            // discard that worker under the file; refuse the setting before touching either one.
            if (BuildConfig.IS_TEST_VERSION && _memoryCoordinator?.profile?.format ==
                SaveAudioFormat.OPUS && opusLive?.blocksCaptureFormatChange(
                    _captureConfig, newConfig) == true) {
                _memoryNotice.value = MemorySwitchNotice.LIVE_QUALITY_BLOCKED
                return false
            }
            if (BuildConfig.IS_TEST_VERSION && _engine.isRunning() &&
                _memoryCoordinator?.profile?.format?.let(
                    ::routeSettingsThroughCoordinator) == true) {
                run {
                    val coordinator = _memoryCoordinator ?: return false
                    val activeOpus = coordinator.activeSession as? OpusMemorySession
                    if (activeOpus != null &&
                        coordinator.profile.config.sampleRateHz == newConfig.sampleRateHz &&
                        coordinator.profile.config.channelCount == newConfig.channelCount) {
                        val previous = activeOpus.profile.config
                        if (!automaticActive && !activeOpus.updateManualRetention(newConfig)) return false
                        if (_engine.switchConfig(newConfig) !is SwitchConfigResult.Applied) {
                            if (!automaticActive) activeOpus.updateManualRetention(previous)
                            return false
                        }
                        _captureConfig = newConfig
                        _bufferDurationMinutesFlow.value = newBufferDurationMinutes
                        if (!automaticActive) _effectiveCapacityMinutesFlow.value = newBufferDurationMinutes
                        _qualityPresetFlow.value = newPreset
                        return true
                    }
                    val next = MemoryFormatSwitchCoordinator.MemoryProfile(
                        coordinator.profile.format, newConfig)
                    val oldExtension = if (coordinator.profile.format == SaveAudioFormat.OPUS)
                        "ogg" else "aac"
                    val name = ForwardRecordingEngine.generateDisplayName(java.util.Date(), oldExtension)
                        .replace("_forward.", "_switch.")
                    _memoryNotice.value = MemorySwitchNotice.SAVING
                    val switchStarted = android.os.SystemClock.elapsedRealtime()
                    val oldOpus = coordinator.activeSession as? OpusMemorySession
                    val result = coordinator.switchTo(next, name)
                    logSwitchTelemetry(switchStarted, result, oldOpus, null)
                    if (_memoryCoordinator !== coordinator || !_engine.isRunning()) return false
                    publishMemoryNotice(when (result) {
                        is MemoryFormatSwitchCoordinator.SwitchResult.OldMemoryRetained ->
                            MemorySwitchNotice.PARTIAL_FILE
                        is MemoryFormatSwitchCoordinator.SwitchResult.FailedBeforeTurn ->
                            if (result.reason == MemoryFormatSwitchCoordinator.Reason.CLEANUP)
                                MemorySwitchNotice.PARTIAL_FILE else MemorySwitchNotice.SWITCH_FAILED
                        else -> MemorySwitchNotice.NONE
                    })
                    if (result !is MemoryFormatSwitchCoordinator.SwitchResult.Switched &&
                        result !is MemoryFormatSwitchCoordinator.SwitchResult.OldMemoryRetained &&
                        result !is MemoryFormatSwitchCoordinator.SwitchResult.AlreadySelected) return false
                    _engine.adoptMemorySessionRing()
                    _captureConfig = newConfig
                    _bufferDurationMinutesFlow.value = newBufferDurationMinutes
                    _effectiveCapacityMinutesFlow.value = if (_automaticMemoryEnabled.value)
                        _opusMemorySession?.capacityMinutes ?: AutomaticMemoryPolicy.MIN_MINUTES
                    else newBufferDurationMinutes
                    _qualityPresetFlow.value = newPreset
                    return true
                }
            }
            return when (val result = _engine.switchConfig(newConfig)) {
                is SwitchConfigResult.Applied -> {
                    _captureConfig = newConfig
                    _bufferDurationMinutesFlow.value = newBufferDurationMinutes
                    if (automaticActive) {
                        _engine.capacityBytes()?.let { bytes ->
                            _effectiveCapacityMinutesFlow.value = maxOf(AutomaticMemoryPolicy.MIN_MINUTES,
                                bytes.toLong().div(newConfig.bytesPerSecond.toLong() * 60L).toInt())
                        }
                    } else _effectiveCapacityMinutesFlow.value = if (_automaticMemoryEnabled.value) {
                        AutomaticMemoryPolicy.MIN_MINUTES
                    } else newBufferDurationMinutes
                    _qualityPresetFlow.value = newPreset
                    true
                }
                is SwitchConfigResult.BufferResizeRefused -> {
                    _resizeRefusal.value = result
                    false
                }
            }
        }

        internal fun routeSettingsThroughCoordinator(format: SaveAudioFormat): Boolean =
            format == SaveAudioFormat.OPUS

        /**
         * Switches the active quality preset dynamically (issue #194).
         * If the engine is recording, switches the capture format seamlessly without discarding buffered audio.
         */
        fun switchQualityPreset(newPreset: QualityPreset): Boolean =
            switchSettings(newBufferDurationMinutes = _captureConfig.bufferDurationMinutes, newPreset = newPreset)

        /**
         * Switches the retention window duration dynamically (issue #223).
         * If the engine is recording, resizes the buffer in-place without discarding surviving buffered audio.
         */
        fun switchRetentionMinutes(newBufferDurationMinutes: Int): Boolean =
            switchSettings(newBufferDurationMinutes = newBufferDurationMinutes, newPreset = _qualityPresetFlow.value)

        /**
         * Rebuilds the process-lifetime engine at [newBufferDurationMinutes] and [newPreset] (issue #45, #193).
         * Returns `false` and changes nothing if [captureState] is not currently [CaptureState.Idle] --
         * this is the enforcement point for "never silently discard buffered audio because the
         * user opened a settings screen": [CaptureState.Recording]/[CaptureState.Paused] both mean
         * real audio is sitting in the ring buffer right now, and rebuilding would discard it with
         * no warning. Callers (see [cc.machado.audioblackbox.ui.dashboard.DashboardViewModel]'s
         * retention-window flow) are expected to stop the engine and confirm with the user first
         * when it is not already Idle, then call this once it is.
         *
         * Safe to call while genuinely Idle: [AudioCaptureEngine.stop] already tears the ring
         * buffer down to nothing before a session reaches Idle (see its class doc on
         * `RingBuffer.clear`), so there is nothing left to lose at that point -- this only ever
         * discards a buffer that is already empty.
         */
        fun rebuildEngineIfIdle(
            newBufferDurationMinutes: Int = _captureConfig.bufferDurationMinutes,
            newPreset: QualityPreset = _qualityPresetFlow.value,
        ): Boolean = rebuildEngineIfIdleAt(
            newBufferDurationMinutes = newBufferDurationMinutes,
            newPreset = newPreset,
            ceiling = maxRetentionMinutesProvider(newPreset),
        )

        /**
         * The actual body of [rebuildEngineIfIdle], parameterised over [ceiling] instead of
         * re-deriving it from the companion-level [maxRetentionMinutesProvider] (`@rev` review on
         * PR #300, finding 2): [rebuildEngineIfIdle] itself supplies that companion value, and
         * [reconcileRetentionCeiling] supplies whatever its own caller-injected provider computed --
         * whichever one calls this always validates against the exact [ceiling] it decided to
         * rebuild at, never a second, independently-recomputed one.
         *
         * Issue #317: [rebuildEngineIfIdle] resamples [maxRetentionMinutesProvider] itself to build
         * [ceiling] -- a *third* independent live sample on top of whatever
         * [SettingsViewModel.commitPending]'s prior [switchSettings] call already approved
         * [newBufferDurationMinutes] against a moment earlier. The `require()` below used to fold
         * that sample's ceiling in too, so this could throw the exact same shape of crash even
         * though the not-Idle check two lines down makes the call a no-op in the common case
         * (committed while actively recording) -- the `require()` ran unconditionally, *before*
         * that check. Now it only guards [isOnStepAndAtLeastMinimum]; an over-ceiling-but-otherwise-
         * valid value simply makes this a no-op (`false`), same as the not-Idle case immediately
         * below, rather than crashing -- no caller of [rebuildEngineIfIdle]/[reconcileRetentionCeiling]
         * treats a `false` return as anything other than "nothing changed", so this stays exactly
         * as safe as the existing not-Idle no-op.
         */
        private fun rebuildEngineIfIdleAt(newBufferDurationMinutes: Int, newPreset: QualityPreset, ceiling: Int): Boolean {
            require(isOnStepAndAtLeastMinimum(newBufferDurationMinutes)) {
                "newBufferDurationMinutes must be at least ${AudioConfig.RETENTION_WINDOW_MIN_MINUTES} " +
                    "and a multiple of ${AudioConfig.RETENTION_WINDOW_STEP_MINUTES}, was $newBufferDurationMinutes"
            }
            if (newBufferDurationMinutes > ceiling) return false
            if (_captureState.value !is CaptureState.Idle) return false
            val newConfig = newPreset.config(bufferDurationMinutes = newBufferDurationMinutes)
            _captureConfig = newConfig
            _engine = captureEngine(newConfig)
            if (BuildConfig.IS_TEST_VERSION) {
                _engine.installAudioInputRegistry(activeInputRegistry)
                _engine.installPreferredInputBeforeStart(activePreferredInputBeforeStart)
            }
            attachEngineForwarding(_engine)
            _bufferDurationMinutesFlow.value = newBufferDurationMinutes
            if (!_automaticMemoryEnabled.value) _effectiveCapacityMinutesFlow.value = newBufferDurationMinutes
            _qualityPresetFlow.value = newPreset
            return true
        }
    }
}

/** A read error can leave a buffer attached while teardown finishes; only a live session counts. */
internal fun prepareAutomaticSessionStart(engine: AudioCaptureEngine, onNewSession: () -> Unit): Boolean {
    val running = engine.isRunning()
    if (!running) onNewSession()
    return running && engine.automaticMemorySnapshot() != null
}

/**
 * Builds the [ExportEngine] [RecorderService.exportEngine] uses, wiring every cursor/format
 * provider to read [engineProvider] fresh on *every individual call*, never capturing the
 * `AudioCaptureEngine` it returns into a local -- see `exportEngine`'s own doc comment for why
 * that matters across a retention-window rebuild ([rebuildEngineIfIdleAt] replaces the companion's
 * `_engine` wholesale; a provider that captured the engine once, at this function's own call time,
 * would keep reading the old, abandoned engine forever after such a rebuild, silently exporting
 * from a capture session that no longer exists -- `@sec` BLOCK review on PR #386, the exact
 * regression this shape of bug reintroduces if any lambda below is ever changed to close over a
 * `val engine = engineProvider()` instead of calling `engineProvider()` at the point of use).
 *
 * Extracted out of [RecorderService.exportEngine]'s `by lazy` block into its own top-level
 * function (issue #385 / `@rev` BLOCK review on PR #386) specifically so this exact production
 * wiring is reachable from a JVM unit test without instantiating [RecorderService] itself (a
 * `Service`, which needs Android framework support this module's test tier does not have -- see
 * `docs/testing/tiers.md`). Before this, [ExportEngine] was only ever constructed here via its
 * primary constructor directly (needed for [configProvider], which the secondary
 * `constructor(engine: AudioCaptureEngine, ...)` does not expose) -- and every test in this repo
 * exercised [ExportEngine] either through that secondary constructor or by calling the primary one
 * itself, never through *this* call site. That gap is exactly how [RecorderService] shipped
 * without `capacityBytesProvider` wired for one whole review round of issue #385, and then how it
 * shipped bound to a single, capturable `AudioCaptureEngine` instance for a second round: nothing
 * else in the test suite could have caught either, because nothing else in the test suite went
 * through this function.
 */
internal fun buildExportEngine(
    engineProvider: () -> AudioCaptureEngine,
    config: AudioConfig,
    sink: ExportSink,
    payloadEncoder: PayloadEncoder,
    minExportDurationMillis: Long,
    errorLogFile: java.io.File?,
    configProvider: () -> AudioConfig,
    payloadEncoderProvider: () -> PayloadEncoder = { payloadEncoder },
): ExportEngine = ExportEngine(
    config = config,
    readSinceProvider = { cursor, maxBytes -> engineProvider().readSince(cursor, maxBytes) },
    writeCursorProvider = { engineProvider().writeCursor() },
    oldestCursorProvider = { engineProvider().oldestCursor() },
    capacityBytesProvider = { engineProvider().capacityBytes() },
    // Issue #410: a successful save advances the live buffer's export floor, so the next save
    // (and the buffered duration the UI/notification show) starts where this one ended.
    exportFloorAdvancerProvider = { engineProvider().exportFloorAdvancer() },
    saveWindowPinProvider = { engineProvider().pinSaveWindow() },
    estimateTimestampProvider = { offset -> engineProvider().estimateTimestamp(offset) },
    gapsProvider = { engineProvider().gaps.value },
    sink = sink,
    payloadEncoder = payloadEncoder,
    payloadEncoderProvider = payloadEncoderProvider,
    segmentsProvider = { engineProvider().activeSegments() },
    minExportDurationMillis = minExportDurationMillis,
    errorLogFile = errorLogFile,
    configProvider = configProvider,
    // Issue #344: lets a "capture is not running" export failure say whether capture was
    // simply never started, or died unexpectedly mid-session (CaptureState.Error) --
    // read fresh from `engineProvider()`, same "never a stale/bound reference across a
    // retention-window rebuild" reasoning as every other provider above.
    captureFailureDescriptionProvider = {
        (engineProvider().state.value as? CaptureState.Error)
            ?.let { "capture died unexpectedly (${it.reason}): ${it.message}" }
    },
)
