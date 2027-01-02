package cc.machado.audioblackbox.audio

import java.util.concurrent.Executor

internal sealed interface AudioInputApplyResult {
    data object NoActiveRecorder : AudioInputApplyResult
    data class Applied(val accepted: Boolean) : AudioInputApplyResult
    data class Failed(val errorName: String) : AudioInputApplyResult
}

internal fun interface AudioInputCancellable {
    fun cancel()
}

/**
 * Pure coordination for test-version microphone selection, live setPreferredDevice handoff,
 * pre-start preference application, 5 s confirmation timeout, and unambiguous reconnection.
 *
 * When [isTestVersion] is false, no preference is read or written and no device preference is
 * applied. Off-capture calls run serialized on [workerExecutor]; no lock here is ever waited on
 * by the capture hot loop.
 */
internal class AudioInputRouteController<D>(
    private val isTestVersion: Boolean,
    private val builtInMicType: Int,
    private val registry: AudioInputRegistry,
    private val loadPreference: () -> Int?,
    private val savePreference: (Int?) -> Unit,
    private val resolveDevice: (AudioInputDescriptor) -> D?,
    private val applyToActiveRecorder: (D?) -> AudioInputApplyResult,
    private val applyToNewRecorder: (Any, D) -> AudioInputApplyResult,
    private val isRecording: () -> Boolean,
    private val workerExecutor: Executor,
    private val scheduleTimeout: (Long, () -> Unit) -> AudioInputCancellable,
    private val elapsedRealtimeNanos: () -> Long,
    private val log: (String) -> Unit,
    private val onClearEngineReturnNotice: () -> Unit = {},
    private val confirmationTimeoutMillis: Long = DEFAULT_CONFIRMATION_TIMEOUT_MILLIS,
) {
    private data class PendingConfirmation(
        val requestId: Long,
        val descriptor: AudioInputDescriptor,
        val requestedAtNanos: Long,
    )

    private val stateLock = Any()
    private var preferenceLoaded = false
    private var userSelectionVersion = 0L
    private var selectedType: Int? = null
    private var requestCounter = 0L
    private var pending: PendingConfirmation? = null
    private var pendingTimer: AudioInputCancellable? = null
    private var pendingApplyOnResume = false
    /** External input last requested on a recorder; a recovery means that recorder failed. */
    private var lastAppliedExternal: AudioInputDescriptor? = null
    /** Still listed but failed while recording: skipped until it reconnects or the user acts. */
    private var failedInput: AudioInputDescriptor? = null

    fun ensurePreferenceLoaded(): Int? {
        if (!isTestVersion) return null
        val shouldLoad = synchronized(stateLock) { !preferenceLoaded && userSelectionVersion == 0L }
        if (!shouldLoad) return synchronized(stateLock) { selectedType }
        val loaded = loadPreference()?.takeIf { AudioInputRegistry.isUsableType(it, builtInMicType) }
        return synchronized(stateLock) {
            if (!preferenceLoaded && userSelectionVersion == 0L) {
                preferenceLoaded = true
                selectedType = loaded
                registry.selectType(loaded)
            }
            selectedType
        }
    }

    fun loadPreferenceAsync() {
        if (!isTestVersion) return
        workerExecutor.execute { ensurePreferenceLoaded() }
    }

    fun selectUserChoice(type: Int?) {
        if (!isTestVersion) return
        val validType = type?.takeIf { AudioInputRegistry.isUsableType(it, builtInMicType) }
        val requestId = synchronized(stateLock) {
            preferenceLoaded = true
            userSelectionVersion++
            selectedType = validType
            pendingApplyOnResume = false
            lastAppliedExternal = null
            failedInput = null
            cancelPendingLocked()
            registry.selectType(validType)
            registry.setPendingConfirmation(false)
            registry.setRouteFallbackNotice(false)
            ++requestCounter
        }
        onClearEngineReturnNotice()
        workerExecutor.execute {
            savePreference(validType)
            if (!isCurrentRequest(requestId)) return@execute
            if (validType == null) {
                log("action=request requested=system-default trigger=user")
                val result = applyToActiveRecorder(null)
                if (result !is AudioInputApplyResult.NoActiveRecorder) {
                    log("action=set_preferred requested=system-default trigger=user result=${result.label()}")
                }
                return@execute
            }
            val descriptor = registry.resolvePreferredDescriptor()
            val device = descriptor?.let(resolveDevice)
            if (descriptor == null || device == null) {
                val count = registry.state.value.devices.count { it.key.type == validType }
                val reason = if (count > 1) "ambiguous" else "disconnected"
                log("action=request requested=type=$validType trigger=user resolved=$reason")
                val cleared = applyToActiveRecorder(null)
                if (cleared !is AudioInputApplyResult.NoActiveRecorder) {
                    log("action=clear_preferred requested=system-default reason=$reason result=${cleared.label()}")
                }
                return@execute
            }
            applyPreferenceToActiveRecorder(validType, descriptor, device, "user", requestId)
        }
    }

    /**
     * Called right before AudioRecord.startRecording() on every new recorder (start, recovery,
     * quality switch, memory transition). Failures never prevent startRecording().
     */
    fun applyPreferenceBeforeStart(recorder: Any, trigger: String) {
        if (!isTestVersion) return
        val chosen = synchronized(stateLock) { selectedType } ?: return
        val descriptor = registry.resolvePreferredDescriptor()
        val device = descriptor?.let(resolveDevice)
        if (descriptor == null || device == null) {
            val count = registry.state.value.devices.count { it.key.type == chosen }
            if (count > 1) {
                log("action=request requested=type=$chosen trigger=$trigger resolved=ambiguous")
            }
            return
        }
        // A listed input can still deliver no audio. Asking recovery for it again would keep the
        // recording from ever returning to the device microphone.
        val skip = synchronized(stateLock) {
            if (trigger == TRIGGER_START) {
                lastAppliedExternal = null
                failedInput = null
            } else if (trigger == TRIGGER_RECOVERY && lastAppliedExternal == descriptor) {
                failedInput = descriptor
            }
            (failedInput == descriptor).also { skipped ->
                if (skipped) {
                    cancelPendingLocked()
                    registry.setPendingConfirmation(false)
                    registry.setRouteFallbackNotice(true)
                }
            }
        }
        if (skip) {
            log("action=apply_skipped requested=type=$chosen trigger=$trigger reason=input-failed")
            return
        }
        log("action=request requested=type=$chosen trigger=$trigger")
        rememberApplied(descriptor)
        val result = applyToNewRecorder(recorder, device)
        log("action=set_preferred requested=type=$chosen trigger=$trigger result=${result.label()}")
        if (result is AudioInputApplyResult.Applied && result.accepted) {
            armPendingConfirmation(descriptor)
        } else {
            synchronized(stateLock) {
                cancelPendingLocked()
                registry.setPendingConfirmation(false)
            }
        }
    }

    fun onRouteObserved(actual: AudioInputKey?) {
        if (!isTestVersion) return
        val confirmedDetail = synchronized(stateLock) {
            val current = pending ?: return@synchronized null
            if (actual == null || !isConfirmedMatch(actual, current.descriptor)) return@synchronized null
            val confirmMs = ((elapsedRealtimeNanos() - current.requestedAtNanos) / 1_000_000L)
                .coerceAtLeast(0L)
            cancelPendingLocked()
            registry.setPendingConfirmation(false)
            registry.setRouteFallbackNotice(false)
            "action=confirmed requested=type=${current.descriptor.type} actual=type=${actual.type} confirm_ms=$confirmMs"
        }
        if (confirmedDetail != null) {
            onClearEngineReturnNotice()
            log(confirmedDetail)
        }
    }

    fun onDevicesRemoved(removed: List<AudioInputDescriptor>) {
        if (!isTestVersion || removed.isEmpty()) return
        synchronized(stateLock) {
            val current = pending ?: return@synchronized
            if (current.descriptor in removed ||
                (current.descriptor.type == builtInMicType &&
                    removed.any { it.type == builtInMicType } &&
                    registry.resolvePreferredDescriptor() == null)) {
                cancelPendingLocked()
                registry.setPendingConfirmation(false)
            }
        }
    }

    fun onDevicesAdded(addedSourceTypes: Set<Int>) {
        if (!isTestVersion || addedSourceTypes.isEmpty()) return
        val chosen = synchronized(stateLock) { selectedType } ?: return
        if (chosen !in addedSourceTypes) return
        synchronized(stateLock) {
            lastAppliedExternal = null
            failedInput = null
        }
        val descriptor = registry.resolvePreferredDescriptor()
        if (descriptor == null) {
            val count = registry.state.value.devices.count { it.key.type == chosen }
            if (count > 1) {
                log("action=reapply_skipped requested=type=$chosen reason=ambiguous")
            }
            return
        }
        val device = resolveDevice(descriptor) ?: return
        if (!isRecording()) {
            // Paused or recovering: the open recorder gets the input once recording is back.
            synchronized(stateLock) { pendingApplyOnResume = true }
            return
        }
        val requestId = synchronized(stateLock) {
            val actual = registry.state.value.actual
            if (actual != null && isConfirmedMatch(actual, descriptor)) return
            if (pending?.descriptor == descriptor) return
            cancelPendingLocked()
            ++requestCounter
        }
        workerExecutor.execute {
            if (!isCurrentRequest(requestId)) return@execute
            val currentDescriptor = registry.resolvePreferredDescriptor()
            if (currentDescriptor != descriptor) return@execute
            val currentDevice = resolveDevice(currentDescriptor) ?: return@execute
            applyPreferenceToActiveRecorder(chosen, currentDescriptor, currentDevice, "reconnected", requestId)
        }
    }

    fun onCaptureInactive() {
        if (!isTestVersion) return
        synchronized(stateLock) {
            cancelPendingLocked()
            registry.setPendingConfirmation(false)
        }
    }

    fun onCaptureResumed() {
        if (!isTestVersion) return
        val chosen = synchronized(stateLock) {
            if (!pendingApplyOnResume) return
            pendingApplyOnResume = false
            selectedType
        } ?: return
        val descriptor = registry.resolvePreferredDescriptor() ?: return
        val device = resolveDevice(descriptor) ?: return
        val requestId = synchronized(stateLock) {
            if (pending?.descriptor == descriptor) return
            cancelPendingLocked()
            ++requestCounter
        }
        workerExecutor.execute {
            if (!isCurrentRequest(requestId)) return@execute
            applyPreferenceToActiveRecorder(chosen, descriptor, device, "resume", requestId)
        }
    }

    private fun applyPreferenceToActiveRecorder(
        type: Int,
        descriptor: AudioInputDescriptor,
        device: D,
        trigger: String,
        requestId: Long,
    ) {
        rememberApplied(descriptor)
        if (!isRecording()) {
            val result = applyToActiveRecorder(device)
            if (result !is AudioInputApplyResult.NoActiveRecorder) {
                log("action=request requested=type=$type trigger=$trigger")
                log("action=set_preferred requested=type=$type trigger=$trigger result=${result.label()}")
                synchronized(stateLock) {
                    if (isCurrentRequestLocked(requestId)) pendingApplyOnResume = true
                }
            }
            return
        }
        log("action=request requested=type=$type trigger=$trigger")
        val result = applyToActiveRecorder(device)
        log("action=set_preferred requested=type=$type trigger=$trigger result=${result.label()}")
        if (result !is AudioInputApplyResult.Applied || !result.accepted) {
            synchronized(stateLock) {
                if (isCurrentRequestLocked(requestId)) {
                    cancelPendingLocked()
                    registry.setPendingConfirmation(false)
                    registry.setRouteFallbackNotice(true)
                }
            }
            return
        }
        val alreadyConfirmed = synchronized(stateLock) {
            if (!isCurrentRequestLocked(requestId)) return
            val actual = registry.state.value.actual
            if (actual != null && isConfirmedMatch(actual, descriptor)) {
                cancelPendingLocked()
                registry.setPendingConfirmation(false)
                registry.setRouteFallbackNotice(false)
                true
            } else {
                armPendingConfirmationLocked(requestId, descriptor)
                false
            }
        }
        if (alreadyConfirmed) {
            onClearEngineReturnNotice()
            log("action=confirmed requested=type=$type actual=type=${descriptor.type} confirm_ms=0")
        }
    }

    private fun rememberApplied(descriptor: AudioInputDescriptor) = synchronized(stateLock) {
        lastAppliedExternal = descriptor.takeIf { it.type != builtInMicType }
    }

    private fun armPendingConfirmation(descriptor: AudioInputDescriptor) {
        synchronized(stateLock) {
            cancelPendingLocked()
            val requestId = ++requestCounter
            armPendingConfirmationLocked(requestId, descriptor)
        }
    }

    private fun armPendingConfirmationLocked(requestId: Long, descriptor: AudioInputDescriptor) {
        val startedAt = elapsedRealtimeNanos()
        pending = PendingConfirmation(requestId, descriptor, startedAt)
        registry.setPendingConfirmation(true)
        pendingTimer = scheduleTimeout(confirmationTimeoutMillis) {
            workerExecutor.execute { onConfirmationTimeout(requestId) }
        }
    }

    private fun onConfirmationTimeout(requestId: Long) {
        val expired: PendingConfirmation
        val elapsedMs: Long
        val actualType: Int?
        val confirmedAtDeadline: String?
        synchronized(stateLock) {
            val current = pending
            if (current == null || current.requestId != requestId) return
            if (!isRecording()) {
                cancelPendingLocked()
                registry.setPendingConfirmation(false)
                return
            }
            val actual = registry.state.value.actual
            if (actual != null && isConfirmedMatch(actual, current.descriptor)) {
                val confirmMs = ((elapsedRealtimeNanos() - current.requestedAtNanos) / 1_000_000L)
                    .coerceAtLeast(0L)
                cancelPendingLocked()
                registry.setPendingConfirmation(false)
                registry.setRouteFallbackNotice(false)
                confirmedAtDeadline = "action=confirmed requested=type=${current.descriptor.type} " +
                    "actual=type=${actual.type} confirm_ms=$confirmMs"
                expired = current
                elapsedMs = 0L
                actualType = actual.type
            } else {
                confirmedAtDeadline = null
                expired = current
                elapsedMs = ((elapsedRealtimeNanos() - current.requestedAtNanos) / 1_000_000L)
                    .coerceAtLeast(0L)
                actualType = actual?.type
                cancelPendingLocked()
                registry.setPendingConfirmation(false)
                registry.setRouteFallbackNotice(true)
            }
        }
        if (confirmedAtDeadline != null) {
            onClearEngineReturnNotice()
            log(confirmedAtDeadline)
            return
        }
        log("action=confirm_timeout requested=type=${expired.descriptor.type} " +
            "actual=${actualType?.let { "type=$it" } ?: "none"} elapsed_ms=$elapsedMs")
        val cleared = applyToActiveRecorder(null)
        log("action=clear_preferred requested=system-default reason=confirm_timeout result=${cleared.label()}")
    }

    private fun isCurrentRequest(requestId: Long): Boolean = synchronized(stateLock) {
        isCurrentRequestLocked(requestId)
    }

    private fun isCurrentRequestLocked(requestId: Long): Boolean = requestId == requestCounter

    private fun cancelPendingLocked() {
        pending = null
        pendingTimer?.cancel()
        pendingTimer = null
    }

    private fun isConfirmedMatch(actual: AudioInputKey, target: AudioInputDescriptor): Boolean =
        if (target.type == builtInMicType) actual.type == builtInMicType
        else actual.type == target.type && actual.id == target.id

    private fun AudioInputApplyResult.label(): String = when (this) {
        is AudioInputApplyResult.Applied -> accepted.toString()
        is AudioInputApplyResult.Failed -> "error:$errorName"
        AudioInputApplyResult.NoActiveRecorder -> "no-recorder"
    }

    companion object {
        const val DEFAULT_CONFIRMATION_TIMEOUT_MILLIS = 5_000L
        const val TRIGGER_START = "start"
        const val TRIGGER_RECOVERY = "recovery"
    }
}
