package cc.machado.audioblackbox.ui.dashboard

import androidx.annotation.StringRes
import cc.machado.audioblackbox.R
import cc.machado.audioblackbox.audio.QualityPreset
import cc.machado.audioblackbox.export.OpusEncoding
import cc.machado.audioblackbox.export.StreamingAacWriter
import cc.machado.audioblackbox.settings.SaveAudioFormat
import java.util.Locale

/**
 * Pure, JVM-testable decisions behind the v3 dashboard (issue #543). Everything here is a function
 * of real production state; nothing is a placeholder, so the screen cannot show a state the engine
 * is not in (AGENTS.md §5, "Never fake a signal in the UI").
 */

/**
 * The codec and bit rate Save writes at [preset], such as "AAC 64k". A Live recording already running
 * keeps the format it started with; Avionics names that one.
 */
internal fun codecSpec(format: SaveAudioFormat, preset: QualityPreset): String {
    val config = preset.config(bufferDurationMinutes = 1)
    val bitsPerSecond = when (format) {
        SaveAudioFormat.AAC -> StreamingAacWriter.BIT_RATE_PER_CHANNEL_BPS * config.channelCount
        SaveAudioFormat.OPUS -> OpusEncoding.bitrate(config)
    }
    val name = when (format) {
        SaveAudioFormat.AAC -> "AAC"
        SaveAudioFormat.OPUS -> "Opus"
    }
    return "$name ${bitsPerSecond / 1000}k"
}

/** Sample rate alone, for the one preset whose full "44.1 kHz stereo" does not fit beside a codec. */
internal fun sampleRateSpec(preset: QualityPreset): String =
    String.format(Locale.ROOT, "%.1f kHz", preset.sampleRateHz / 1000f)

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
    is CaptureStatus.Recovering ->
        ChassisStatus(R.string.audio_input_no_microphone_title, R.string.audio_input_retrying_sub, StatusTone.PAUSED)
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
    is CaptureStatus.Recovering -> R.string.audio_input_no_microphone_retrying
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
    status is CaptureStatus.Recovering -> R.string.audio_input_no_microphone_retrying
    status is CaptureStatus.Error -> R.string.dashboard_engine_switch_state_error
    switch.checked -> R.string.dashboard_engine_switch_state_on
    else -> R.string.dashboard_engine_switch_state_off
}

/** How the Save caption describes the buffer: whole minutes, floored, or seconds under a minute. */
internal sealed interface BufferedSpan {
    val value: Int
    data class Minutes(override val value: Int) : BufferedSpan
    data class Seconds(override val value: Int) : BufferedSpan
}

/**
 * Floors minutes and seconds above 1 s so the caption never claims more audio than exists, while
 * clamping any non-empty sub-second buffer (`1..999 ms`) to `Seconds(1)` so an armed Save button
 * never reads "0 s". Callers handle an empty buffer (`0 ms`) separately ("No audio yet"); this
 * returns `Seconds(0)` for `<= 0L` so it can never silently read as minutes.
 */
internal fun bufferedSpan(bufferedMillis: Long): BufferedSpan {
    if (bufferedMillis <= 0L) return BufferedSpan.Seconds(0)
    val totalSeconds = (bufferedMillis / 1000L).coerceAtLeast(1L)
    return if (totalSeconds >= 60L) BufferedSpan.Minutes((totalSeconds / 60L).toInt())
    else BufferedSpan.Seconds(totalSeconds.toInt())
}

/**
 * String resource for [span]: dedicated singular resource when `value == 1`, `%1$d` plural
 * resource otherwise. Callers pass `span.value` only when `span.value != 1`.
 */
@StringRes
internal fun bufferedSpanCaptionRes(span: BufferedSpan): Int = when (span) {
    is BufferedSpan.Minutes ->
        if (span.value == 1) R.string.dashboard_save_caption_last_min_one
        else R.string.dashboard_save_caption_last_min
    is BufferedSpan.Seconds ->
        if (span.value == 1) R.string.dashboard_save_caption_last_sec_one
        else R.string.dashboard_save_caption_last_sec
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
