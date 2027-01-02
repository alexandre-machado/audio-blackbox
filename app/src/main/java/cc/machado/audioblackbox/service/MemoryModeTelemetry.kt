package cc.machado.audioblackbox.service

import cc.machado.audioblackbox.audio.CaptureState
import cc.machado.audioblackbox.audio.MemoryFormatSwitchCoordinator
import cc.machado.audioblackbox.export.ExportState
import cc.machado.audioblackbox.export.OpusMemorySave
import java.util.Locale

internal fun diagnosticSaveResult(result: OpusMemorySave.Result): String = when (result) {
    is OpusMemorySave.Result.Saved -> "SAVED"
    is OpusMemorySave.Result.Failed -> "FAILED(${result.reason.name})"
}

internal fun diagnosticExportResult(state: ExportState): String = when (state) {
    is ExportState.Success -> "SAVED"
    is ExportState.Error -> "FAILED(${state.reason.name})"
    ExportState.Idle -> "IDLE"
    ExportState.Exporting -> "EXPORTING"
}

internal fun diagnosticSwitchResult(result: MemoryFormatSwitchCoordinator.SwitchResult): String =
    when (result) {
        MemoryFormatSwitchCoordinator.SwitchResult.AlreadySelected -> "ALREADY_SELECTED"
        is MemoryFormatSwitchCoordinator.SwitchResult.Switched -> "SWITCHED"
        is MemoryFormatSwitchCoordinator.SwitchResult.FailedBeforeTurn ->
            "FAILED(${result.reason.name})"
        is MemoryFormatSwitchCoordinator.SwitchResult.OldMemoryRetained ->
            "OLD_MEMORY_RETAINED(${result.reason.name})"
    }

internal fun diagnosticCaptureState(state: CaptureState): String = when (state) {
    CaptureState.Idle -> "IDLE"
    CaptureState.Recording -> "RECORDING"
    CaptureState.Paused -> "PAUSED"
    CaptureState.Recovering -> "RECOVERING"
    is CaptureState.Error -> "ERROR(${state.reason.name})"
}

/** Formats 60-second memory-mode telemetry samples and marks windows affected by measurements. */
internal class MemoryModeTelemetry {
    private var initialized = false
    private var startedAtMs = 0L
    private var lastAtMs = 0L
    private var lastAppCpuMs = 0L
    private var startBattery: Int? = null
    private var lastSeenGeneration = 0L
    private var windowIncludedMeasurement = false
    private var sessionIncludedMeasurement = false

    fun reset() {
        initialized = false
        startedAtMs = 0L
        lastAtMs = 0L
        lastAppCpuMs = 0L
        startBattery = null
        lastSeenGeneration = 0L
        windowIncludedMeasurement = false
        sessionIncludedMeasurement = false
    }

    /** Returns a formatted log line every 60 s, or null between samples. */
    fun poll(
        nowMs: Long,
        appCpuMs: Long,
        batteryPercent: Int?,
        measurementRunning: Boolean,
        measurementGeneration: Long,
        mode: String,
        maxQueueLagMs: Long?,
        cutMs: Long,
        lastCutReason: String,
        ceilingBytes: Long,
        capacityMinutes: Int,
        gaps: Int,
        gapMs: Long,
        discardedMicFrames: Long,
        retainedMs: Long,
    ): String? {
        if (!initialized) {
            initialized = true
            startedAtMs = nowMs
            lastAtMs = nowMs
            lastAppCpuMs = appCpuMs
            startBattery = batteryPercent
            lastSeenGeneration = measurementGeneration
            windowIncludedMeasurement = measurementRunning
            sessionIncludedMeasurement = measurementRunning
            return null
        }
        if (measurementRunning || measurementGeneration != lastSeenGeneration) {
            windowIncludedMeasurement = true
            sessionIncludedMeasurement = true
            lastSeenGeneration = measurementGeneration
        }
        if (nowMs - lastAtMs < 60_000L) return null
        val delta = (nowMs - lastAtMs).coerceAtLeast(1L)
        val appPct = String.format(Locale.US, "%.1f",
            (appCpuMs - lastAppCpuMs).coerceAtLeast(0L) * 100.0 / delta)
        val batteryLossPerHour = if (startBattery != null && batteryPercent != null) {
            String.format(Locale.US, "%.1f",
                (checkNotNull(startBattery) - batteryPercent) * 3_600_000.0 /
                    (nowMs - startedAtMs).coerceAtLeast(1L))
        } else "unavailable"
        val affected = windowIncludedMeasurement || sessionIncludedMeasurement
        val line = "mode=$mode app_cpu_pct=$appPct " +
            "battery_loss_pct_per_hour=$batteryLossPerHour max_queue_lag_ms=${maxQueueLagMs ?: "n/a"} " +
            "cut_ms=$cutMs last_cut_reason=$lastCutReason ceiling_bytes=$ceilingBytes " +
            "capacity_min=$capacityMinutes measurement_running=$measurementRunning " +
            "measurement_affected=$affected gaps=$gaps gap_ms=$gapMs " +
            "discarded_mic_frames=$discardedMicFrames retained_ms=$retainedMs"
        lastAtMs = nowMs
        lastAppCpuMs = appCpuMs
        windowIncludedMeasurement = measurementRunning
        return line
    }
}
