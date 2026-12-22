package cc.machado.audioblackbox.ui.dashboard

import androidx.annotation.StringRes
import cc.machado.audioblackbox.R

/**
 * Pure, JVM-testable decisions behind the v3 dashboard (issue #543). Everything here is a function
 * of real production state; nothing is a placeholder, so the screen cannot show a state the engine
 * is not in (AGENTS.md §5, "Never fake a signal in the UI").
 */

/** Which annunciator colour the status lamp, title and engine switch share. */
internal enum class StatusTone { RECORDING, PAUSED, OFF, ERROR }

internal data class ChassisStatus(
    @StringRes val title: Int,
    /** Overridden by the starting/stopping text while a toggle is in flight. */
    @StringRes val sub: Int,
    val tone: StatusTone,
)

internal fun chassisStatus(status: CaptureStatus): ChassisStatus = when (status) {
    is CaptureStatus.Recording ->
        ChassisStatus(R.string.dashboard_state_recording_title, R.string.dashboard_state_recording_sub, StatusTone.RECORDING)
    is CaptureStatus.Paused ->
        ChassisStatus(R.string.dashboard_state_paused_title, R.string.dashboard_state_paused_sub, StatusTone.PAUSED)
    is CaptureStatus.Idle ->
        ChassisStatus(R.string.dashboard_state_idle_title, R.string.dashboard_state_idle_sub, StatusTone.OFF)
    is CaptureStatus.Error ->
        ChassisStatus(R.string.dashboard_state_error_title, R.string.dashboard_state_error_sub, StatusTone.ERROR)
}

/**
 * The line shown under the status title, beside the switch.
 *
 * - Recording: the warning that turning off discards memory (always true while the engine holds a
 *   buffer, and there is no confirm dialog, issue #68).
 * - Paused: the microphone-in-use cause with automatic resume. This claim is proven, not assumed:
 *   [cc.machado.audioblackbox.audio.CaptureState.Paused] is entered from exactly one place,
 *   `AudioCaptureEngine.pause()`, whose only caller is `RecorderService.applySilencingDecision`
 *   on `SilencingDecision.PAUSE` (the framework reports our capture as silenced by another
 *   client), and the same service resumes it from the recording-config callback and from the
 *   `reconcileSilencing` poll. If a second pause cause is ever added, this branch must stop
 *   claiming it.
 * - Idle: "no audio in memory" only when the buffer really is empty.
 * - Error: the engine's own reason text.
 */
@StringRes
internal fun statusExplanationRes(status: CaptureStatus, bufferedMillis: Long): Int = when (status) {
    is CaptureStatus.Recording -> R.string.dashboard_switch_warning
    is CaptureStatus.Paused -> R.string.dashboard_paused_explanation
    is CaptureStatus.Idle ->
        if (bufferedMillis == 0L) R.string.dashboard_idle_empty_explanation else R.string.dashboard_idle_explanation
    is CaptureStatus.Error -> status.reason.toUserMessageRes()
}

/** Accessible state of the engine switch: starting/stopping while a toggle is pending. */
@StringRes
internal fun engineSwitchStateRes(status: CaptureStatus, switch: EngineSwitchUiState): Int = when {
    switch.pending && !switch.checked -> R.string.dashboard_engine_switch_state_starting
    switch.pending -> R.string.dashboard_engine_switch_state_stopping
    status is CaptureStatus.Paused -> R.string.dashboard_engine_switch_state_paused
    status is CaptureStatus.Error -> R.string.dashboard_engine_switch_state_error
    switch.checked -> R.string.dashboard_engine_switch_state_on
    else -> R.string.dashboard_engine_switch_state_off
}

/** How the Save caption describes the buffer: whole minutes, floored, or seconds under a minute. */
internal sealed interface BufferedSpan {
    data class Minutes(val value: Int) : BufferedSpan
    data class Seconds(val value: Int) : BufferedSpan
}

/**
 * Never rounds up: a buffer holding 18:59 reads "the last 18 min", and 30 s reads "the last 30
 * sec" rather than "the last 0 min". The caption must not claim more audio than exists.
 * Callers handle an empty buffer (0 ms) separately ("No audio yet"); this returns Seconds(0)
 * for it so it can never silently read as minutes.
 */
internal fun bufferedSpan(bufferedMillis: Long): BufferedSpan {
    val totalSeconds = (bufferedMillis.coerceAtLeast(0L) / 1000L)
    return if (totalSeconds >= 60L) BufferedSpan.Minutes((totalSeconds / 60L).toInt())
    else BufferedSpan.Seconds(totalSeconds.toInt())
}

/**
 * How many of [segmentCount] tape segments are lit for [bufferedMillis] of [capacityMillis].
 * Integer math and floor, so a full buffer lights every segment and a partial one never lights a
 * segment it has not filled.
 */
internal fun tapeSegmentsLit(bufferedMillis: Long, capacityMillis: Long, segmentCount: Int): Int {
    if (capacityMillis <= 0L || bufferedMillis <= 0L) return 0
    val lit = bufferedMillis.coerceAtMost(capacityMillis) * segmentCount / capacityMillis
    return lit.toInt().coerceIn(0, segmentCount)
}
