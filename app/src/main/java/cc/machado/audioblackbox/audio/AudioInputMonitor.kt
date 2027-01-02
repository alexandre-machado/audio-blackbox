package cc.machado.audioblackbox.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.AudioRouting
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import cc.machado.audioblackbox.BuildConfig
import cc.machado.audioblackbox.measurement.AudioInputDiagnostics
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Framework bridge. Device queries and route callbacks stay off the capture thread. */
class AudioInputMonitor private constructor(
    private val context: Context,
    private val manager: AudioManager,
) {
    private val history = AudioInputHistoryStore.forContext(context)
    private val preferences = AudioInputPreferenceStore.forContext(context)
    val registry = AudioInputRegistry(AudioDeviceInfo.TYPE_BUILTIN_MIC,
        onCompleted = history::save)
    private val handler = Handler(Looper.getMainLooper())
    private val routingListenerLock = Any()
    private var observedRecord: AudioRecord? = null
    @Volatile private var devicesByDescriptor: Map<AudioInputDescriptor, AudioDeviceInfo> = emptyMap()
    @Volatile private var closed = false
    @Volatile private var currentSessionId: Int? = null
    @Volatile var onRouteLost: ((Int) -> Unit)? = null
    @Volatile var onInputAdded: (() -> Unit)? = null
    @Volatile internal var applyPreferredDevice: ((AudioDeviceInfo?) -> AudioInputApplyResult)? = null
    @Volatile internal var isCaptureRecording: (() -> Boolean)? = null
    @Volatile internal var clearReturnNotice: (() -> Unit)? = null
    private var historyCheckpoint: ScheduledFuture<*>? = null
    private val routingListener = AudioRouting.OnRoutingChangedListener { routing ->
        onRoutedDevice(runCatching { routing?.routedDevice }.getOrNull())
    }
    internal val routeController = AudioInputRouteController<AudioDeviceInfo>(
        isTestVersion = BuildConfig.IS_TEST_VERSION,
        builtInMicType = AudioDeviceInfo.TYPE_BUILTIN_MIC,
        registry = registry,
        loadPreference = preferences::loadSync,
        savePreference = preferences::save,
        resolveDevice = { descriptor -> devicesByDescriptor[descriptor] },
        applyToActiveRecorder = { device ->
            applyPreferredDevice?.invoke(device) ?: AudioInputApplyResult.NoActiveRecorder
        },
        applyToNewRecorder = { recorder, device ->
            try {
                AudioInputApplyResult.Applied((recorder as AudioRecord).setPreferredDevice(device))
            } catch (failure: Throwable) {
                AudioInputApplyResult.Failed(failure.javaClass.simpleName)
            }
        },
        isRecording = { isCaptureRecording?.invoke() == true },
        workerExecutor = routingExecutor,
        scheduleTimeout = { delayMillis, action ->
            val future = checkpoints.schedule(action, delayMillis, TimeUnit.MILLISECONDS)
            AudioInputCancellable { future.cancel(false) }
        },
        elapsedRealtimeNanos = SystemClock::elapsedRealtimeNanos,
        log = ::diagnostic,
        onClearEngineReturnNotice = { clearReturnNotice?.invoke() },
    )
    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            refreshDevices("added")
            val addedSourceTypes = addedDevices.filter { it.isSource }.map { it.type }.toSet()
            if (addedSourceTypes.isNotEmpty()) {
                routeController.onDevicesAdded(addedSourceTypes)
                onInputAdded?.invoke()
            }
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            val removed = removedDevices.map(AudioDeviceInfo::descriptor)
            val lostType = registry.removedActualType(removed)
            devicesByDescriptor = devicesByDescriptor - removed.toSet()
            registry.forgetDevices(removed)
            routeController.onDevicesRemoved(removed)
            if (lostType != null) onRouteLost?.invoke(lostType)
            refreshDevices("removed")
        }
    }

    fun start() {
        check(!closed)
        history.load(registry::restoreHistory)
        routeController.loadPreferenceAsync()
        historyCheckpoint = checkpoints.scheduleAtFixedRate({
            if (!closed) registry.persistActiveSnapshot()
        }, 2, 2, TimeUnit.MINUTES)
        manager.registerAudioDeviceCallback(callback, handler)
        refreshDevices("initial")
    }

    fun close() {
        if (closed) return
        closed = true
        historyCheckpoint?.cancel(false)
        historyCheckpoint = null
        detachService()
        manager.unregisterAudioDeviceCallback(callback)
        currentSessionId = null
        registry.actualRoute(null)
    }

    internal fun detachService() {
        onRouteLost = null
        onInputAdded = null
        applyPreferredDevice = null
        isCaptureRecording = null
        clearReturnNotice = null
        attachActiveRecorder(null)
        routeController.onCaptureInactive()
    }

    fun selectInputType(type: Int?) {
        if (closed) return
        routeController.selectUserChoice(type)
    }

    internal fun ensurePreferenceLoadedSync() {
        if (closed) return
        routeController.ensurePreferenceLoaded()
    }

    internal fun applyPreferenceBeforeStart(record: AudioRecord, trigger: String) {
        if (closed) return
        routeController.applyPreferenceBeforeStart(record, trigger)
    }

    internal fun attachActiveRecorder(record: AudioRecord?) {
        val routed = synchronized(routingListenerLock) {
            if (observedRecord === record) return
            observedRecord?.let { previous ->
                runCatching { previous.removeOnRoutingChangedListener(routingListener) }
            }
            observedRecord = record
            if (record != null && !closed) {
                runCatching { record.addOnRoutingChangedListener(routingListener, handler) }
                runCatching { record.routedDevice }.getOrNull()
            } else null
        }
        if (record != null && !closed) routeController.onRecorderAttached()
        if (routed != null) onRoutedDevice(routed)
    }

    private fun onRoutedDevice(device: AudioDeviceInfo?) {
        if (closed || currentSessionId == null) return
        val actual = device?.descriptor()
        val previous = registry.state.value.actual
        registry.actualRoute(actual)
        val state = registry.state.value
        routeController.onRouteObserved(state.actual)
        if (state.actual != previous || state.routeUnresolved) {
            val requested = state.requested?.let { "type=${it.type}" } ?: "system-default"
            diagnostic("requested=$requested actual=${actual?.safeLabel() ?: "none"} " +
                "reason=${when {
                    device == null -> "routed-device-unavailable"
                    state.routeUnresolved -> "route-not-in-input-list"
                    state.requested != null && state.requested != state.actual -> "framework-fallback"
                    else -> "routed-confirmed"
                }}")
        }
    }

    fun onRecordingConfigurations(configs: List<AudioRecordingConfiguration>, sessionId: Int?) {
        if (closed) return
        val previousSessionId = currentSessionId
        currentSessionId = sessionId
        val fromConfigs = runCatching {
            sessionId?.let { id ->
                configs.firstOrNull { it.clientAudioSessionId == id }?.audioDevice
            }
        }.getOrElse { failure ->
            diagnostic("requested=system-default actual=none " +
                "reason=recording-query-${failure.javaClass.simpleName}")
            null
        }
        val device = fromConfigs ?: sessionId?.let { id ->
            synchronized(routingListenerLock) { observedRecord }?.takeIf {
                runCatching { it.audioSessionId == id }.getOrDefault(false)
            }?.let { runCatching { it.routedDevice }.getOrNull() }
        }
        val actual = device?.descriptor()
        val previous = registry.state.value.actual
        registry.actualRoute(actual)
        val state = registry.state.value
        routeController.onRouteObserved(state.actual)
        if (state.actual != previous || state.routeUnresolved || sessionId != previousSessionId) {
            val requested = state.requested?.let { "type=${it.type}" } ?: "system-default"
            diagnostic("requested=$requested actual=${actual?.safeLabel() ?: "none"} " +
                "reason=${when {
                    sessionId == null -> "no-active-session"
                    device == null -> "recording-device-unavailable"
                    state.routeUnresolved -> "route-not-in-input-list"
                    state.requested != null && state.requested != state.actual -> "framework-fallback"
                    else -> "framework-confirmed"
                }}")
        }
    }

    fun refreshRoute(sessionId: Int?) {
        if (closed) return
        try {
            onRecordingConfigurations(manager.activeRecordingConfigurations, sessionId)
        } catch (failure: RuntimeException) {
            registry.actualRoute(null)
            diagnostic("requested=system-default actual=none " +
                "reason=route-query-${failure.javaClass.simpleName}")
        }
    }

    private fun refreshDevices(reason: String) {
        if (closed) return
        val rawDevices = try {
            manager.getDevices(AudioManager.GET_DEVICES_INPUTS)
        } catch (failure: RuntimeException) {
            devicesByDescriptor = emptyMap()
            registry.updateDevices(emptyList())
            diagnostic("inputs=none reason=discovery-${failure.javaClass.simpleName}")
            return
        }
        val mapped = LinkedHashMap<AudioInputDescriptor, AudioDeviceInfo>(rawDevices.size)
        val discovered = ArrayList<AudioInputDescriptor>(rawDevices.size)
        for (info in rawDevices) {
            val descriptor = info.descriptor()
            discovered.add(descriptor)
            mapped[descriptor] = info
        }
        devicesByDescriptor = mapped
        registry.updateDevices(discovered)
        diagnostic("inputs=${discovered.joinToString(",") { it.safeLabel() }} reason=$reason")
        currentSessionId?.let(::refreshRoute)
    }

    private fun diagnostic(detail: String) {
        AudioInputDiagnostics.append(context, detail)
    }

    companion object {
        private const val TAG = "AudioInputMonitor"
        private val checkpoints = Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, "audio-input-checkpoint").apply { isDaemon = true }
        }
        private val routingExecutor = Executors.newSingleThreadExecutor { task ->
            Thread(task, "audio-input-routing").apply { isDaemon = true }
        }

        /** The factory is not invoked in release: no service lookup, query, callback or preference. */
        internal fun <T> forBuild(isTestVersion: Boolean, create: () -> T): T? =
            if (isTestVersion) create() else null

        fun createIfEnabled(context: Context, manager: AudioManager): AudioInputMonitor? =
            forBuild(BuildConfig.IS_TEST_VERSION) { AudioInputMonitor(context, manager) }
    }
}

private fun AudioDeviceInfo.descriptor() = AudioInputDescriptor(id, type)
private fun AudioInputDescriptor.safeLabel() = "type=$type"

/** Shared while Settings or the service needs discovery; release builds never acquire it. */
object AudioInputMonitorOwner {
    private val lock = Any()
    private var monitor: AudioInputMonitor? = null
    private var holders = 0

    fun acquire(context: Context): AudioInputMonitor? = synchronized(lock) {
        if (!BuildConfig.IS_TEST_VERSION) return null
        val current = monitor ?: run {
            val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val candidate = AudioInputMonitor.createIfEnabled(context.applicationContext, manager)
                ?: return null
            try {
                candidate.start()
            } catch (failure: RuntimeException) {
                runCatching { candidate.close() }
                Log.w("AudioInputMonitor", "Discovery unavailable: ${failure.javaClass.simpleName}")
                return null
            }
            monitor = candidate
            candidate
        }
        holders++
        current
    }

    fun release(acquired: AudioInputMonitor) {
        synchronized(lock) {
            if (monitor !== acquired || holders == 0) return
            holders--
            if (holders == 0) {
                monitor = null
                acquired.close()
            }
        }
    }
}
