package cc.machado.audioblackbox.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.Handler
import android.os.Looper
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
    val registry = AudioInputRegistry(AudioDeviceInfo.TYPE_BUILTIN_MIC,
        onCompleted = history::save)
    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var closed = false
    @Volatile private var currentSessionId: Int? = null
    @Volatile var onRouteLost: ((Int) -> Unit)? = null
    @Volatile var onInputAdded: (() -> Unit)? = null
    private var historyCheckpoint: ScheduledFuture<*>? = null
    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            refreshDevices("added")
            if (addedDevices.any { it.isSource }) onInputAdded?.invoke()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            val removed = removedDevices.map(AudioDeviceInfo::descriptor)
            val lostType = registry.removedActualType(removed)
            registry.forgetDevices(removed)
            if (lostType != null) onRouteLost?.invoke(lostType)
            refreshDevices("removed")
        }
    }

    fun start() {
        check(!closed)
        history.load(registry::restoreHistory)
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
        onRouteLost = null
        onInputAdded = null
        manager.unregisterAudioDeviceCallback(callback)
        currentSessionId = null
        registry.actualRoute(null)
    }

    fun onRecordingConfigurations(configs: List<AudioRecordingConfiguration>, sessionId: Int?) {
        if (closed) return
        val previousSessionId = currentSessionId
        currentSessionId = sessionId
        val device = runCatching {
            sessionId?.let { id ->
                configs.firstOrNull { it.clientAudioSessionId == id }?.audioDevice
            }
        }.getOrElse { failure ->
            diagnostic("requested=system-default actual=none " +
                "reason=recording-query-${failure.javaClass.simpleName}")
            null
        }
        val actual = device?.descriptor()
        val previous = registry.state.value.actual
        registry.actualRoute(actual)
        val state = registry.state.value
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
        val discovered = try {
            manager.getDevices(AudioManager.GET_DEVICES_INPUTS).map(AudioDeviceInfo::descriptor)
        } catch (failure: RuntimeException) {
            registry.updateDevices(emptyList())
            diagnostic("inputs=none reason=discovery-${failure.javaClass.simpleName}")
            return
        }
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
