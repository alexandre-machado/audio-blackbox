package cc.machado.audioblackbox.ui.dashboard

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import cc.machado.audioblackbox.ui.theme.ChassisPlate
import cc.machado.audioblackbox.ui.theme.RIVET_ZONE
import cc.machado.audioblackbox.ui.theme.InstrumentWell
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontFamily
import cc.machado.audioblackbox.audio.QualityPreset
import cc.machado.audioblackbox.settings.SaveAudioFormat
import cc.machado.audioblackbox.telemetry.DeviceGauges
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import cc.machado.audioblackbox.R
import cc.machado.audioblackbox.ui.dashboardTagLabelRes
import cc.machado.audioblackbox.ui.theme.AvionicsGreen
import cc.machado.audioblackbox.ui.theme.CautionAmber
import cc.machado.audioblackbox.ui.theme.CockpitRivetBorder
import cc.machado.audioblackbox.ui.theme.PulsingDot
import cc.machado.audioblackbox.ui.theme.TextMuted
import cc.machado.audioblackbox.ui.theme.TextSoft
import cc.machado.audioblackbox.ui.theme.TextStencil
import cc.machado.audioblackbox.ui.theme.WarningRed
import androidx.compose.ui.unit.em

/** Test tag of the big buffered-time readout, so tests can read its real layout. */
const val MEMORY_TIME_TEST_TAG = "dashboard_memory_time"
/** Bounds of the entire memory well, including its label and tape. */
const val MEMORY_WELL_TEST_TAG = "dashboard_memory_well"
/** Bounds of the mic VU well (also the REMOVE BEFORE FLIGHT tag's anchor). */
const val VU_WELL_TEST_TAG = "dashboard_vu_well"
const val STATUS_WELL_TEST_TAG = "dashboard_status_well"
const val CHASSIS_PLATE_TEST_TAG = "dashboard_chassis_plate"
/** Save format, bit rate and capture rate beside "Audio in memory". */
const val AUDIO_SPEC_TEST_TAG = "dashboard_audio_spec"
const val MEMORY_TAPE_TEST_TAG = "dashboard_memory_tape"

private const val VU_SEGMENTS = 20

/**
 * At large text a title, a switch or a label/value pair no longer fits side by side in the
 * narrowest window (360dp): measured, a 20sp monospace "PAUSADO" is ~170dp at 200% against ~150dp
 * of column. Past this scale rows stack instead of letting a word break.
 */
private const val STACK_FONT_SCALE = 1.15f

@Composable
private fun rememberLargeText(): Boolean = LocalDensity.current.fontScale > STACK_FONT_SCALE
private const val TAPE_SEGMENTS = 30

private fun StatusTone.color(): Color = when (this) {
    StatusTone.RECORDING -> AvionicsGreen
    StatusTone.PAUSED -> CautionAmber
    StatusTone.OFF -> TextMuted
    StatusTone.ERROR -> WarningRed
}

/** Equal-width flat segments; lit ones take [litColor], the rest [unlit]. A null height fills the row. */
@Composable
internal fun SegmentRow(
    count: Int,
    lit: Int,
    litColor: (Int) -> Color,
    unlit: Color,
    segmentHeight: Dp?,
    gap: Dp,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
        for (i in 0 until count) {
            Box(
                Modifier
                    .weight(1f)
                    .then(if (segmentHeight == null) Modifier.fillMaxHeight() else Modifier.height(segmentHeight))
                    .background(if (i < lit) litColor(i) else unlit),
            )
        }
    }
}

/**
 * The engine chassis: gauge strip, annunciator well with the state-coloured switch and the
 * adjacent warning, plus the buffered-time readout and the mic VU rack (also the REMOVE BEFORE
 * FLIGHT tag's anchor). The order is always status, mic, memory. Removing the ribbon reveals the
 * meter in the same well; engine transitions never reorder the instruments. Save and Live sit below.
 */
@Composable
internal fun EngineChassisCard(
    uiState: DashboardUiState,
    onToggleEngine: () -> Unit,
    rbfSlot: RbfOverlaySlot,
    gauges: DeviceGauges,
    gaugeLayout: GaugeLayout,
    saveFormat: SaveAudioFormat?,
    onOpenTelemetry: () -> Unit,
) {
    val status = uiState.captureStatus
    val chassis = chassisStatus(status)
    val tone = chassis.tone
    val title = stringResource(chassis.title)
    val announcement = stringResource(
        R.string.dashboard_status_announcement,
        stringResource(
            when (status) {
                is CaptureStatus.Idle -> R.string.dashboard_status_idle
                is CaptureStatus.Recording -> R.string.dashboard_status_recording
                is CaptureStatus.Paused -> R.string.dashboard_status_paused
                is CaptureStatus.Recovering -> R.string.audio_input_no_microphone_retrying
                is CaptureStatus.Error -> R.string.dashboard_status_error
            },
        ),
    )
    val sub = stringResource(
        when {
            uiState.engineSwitch.pending && !uiState.engineSwitch.checked -> R.string.dashboard_engine_switch_state_starting
            uiState.engineSwitch.pending -> R.string.dashboard_engine_switch_state_stopping
            else -> chassis.sub
        },
    )
    val explanation = stringResource(statusExplanationRes(status, uiState.bufferedMillis))

    ChassisPlate(
        modifier = Modifier.testTag(CHASSIS_PLATE_TEST_TAG).semantics {
            liveRegion = LiveRegionMode.Polite
            contentDescription = announcement
        },
        // The last well ends above the bottom rivets, as the first one starts below the top ones.
        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = RIVET_ZONE + 4.dp),
    ) {
        // Spare height goes mostly to memory, the reading that matters most from a distance.
        SpareHeightColumn(gap = 4.dp, gapWeight = 0.25f, modifier = Modifier.weight(1f, fill = true)) {
            GaugeStrip(gauges, gaugeLayout, onOpenTelemetry)

            InstrumentWell(
                modifier = Modifier.testTag(STATUS_WELL_TEST_TAG).spare(weight = 1f),
                verticalPadding = 4.dp,
                spacing = 4.dp,
            ) {
                val identity: @Composable (Modifier) -> Unit = { m ->
                    Row(
                        modifier = m,
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (status is CaptureStatus.Recording) {
                            PulsingDot(color = tone.color(), size = 14.dp)
                        } else {
                            Box(Modifier.size(14.dp).background(tone.color(), CircleShape))
                        }
                        Column(Modifier.weight(1f, fill = false)) {
                            // One line, stepped down: a state word is never broken across lines.
                            Text(
                                text = title.uppercase(),
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.ExtraBold,
                                // In em, so it shrinks with the size and never fails the fixed height below.
                                lineHeight = 1.15.em,
                                color = tone.color(),
                                maxLines = 1,
                                softWrap = false,
                                autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = 20.sp, stepSize = 1.sp),
                                // Fixed, because the minimum height of auto-sized text is not reliable.
                                modifier = Modifier.height(with(LocalDensity.current) { 24.sp.toDp() }),
                            )
                            Text(
                                text = sub,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                color = TextSoft,
                            )
                        }
                    }
                }
                val engineSwitch: @Composable (Modifier) -> Unit = { m ->
                    EngineKeySwitch(
                        checked = uiState.engineSwitch.checked,
                        enabled = uiState.engineSwitch.enabled,
                        tone = tone,
                        label = stringResource(R.string.dashboard_engine_switch_label),
                        stateText = stringResource(engineSwitchStateRes(status, uiState.engineSwitch)),
                        onToggle = onToggleEngine,
                        modifier = m.testTag(ENGINE_SWITCH_TEST_TAG),
                    )
                }
                if (rememberLargeText()) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        identity(Modifier.fillMaxWidth())
                        engineSwitch(Modifier.align(Alignment.End))
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        identity(Modifier.weight(1f))
                        engineSwitch(Modifier)
                    }
                }
                Box(contentAlignment = Alignment.CenterStart) {
                    // Every state reserves the longest of these texts, so no transition moves the
                    // instruments. They fit two lines on a 360 dp phone; larger text may need more.
                    // An error's own reason may be longer and then takes its own height.
                    for (text in RESERVED_EXPLANATIONS) {
                        Explanation(stringResource(text), Modifier.alpha(0f).clearAndSetSemantics {})
                    }
                    Explanation(explanation)
                }
                if (status is CaptureStatus.Error && status.message.isNotBlank()) {
                    Text(
                        text = status.message,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = WarningRed,
                    )
                }
            }

            val tagOnPanel = RemoveBeforeFlightTagPolicy.isOnPanel(status, uiState.engineSwitch)
            // VU rack: the REMOVE BEFORE FLIGHT tag is laid over this well, so it costs the card no
            // height and appearing/disappearing never reflows anything (issue #284).
            InstrumentWell(
                modifier = Modifier
                    .testTag(VU_WELL_TEST_TAG)
                    .spare(weight = 0.5f)
                    .onGloballyPositioned(rbfSlot::onAnchor),
                // Not tightened further: a two-line standby tag needs this height to clear Audio in memory.
                verticalPadding = 8.dp,
            ) {
                // Standby: the RBF tag replaces the meter. The meter stays laid out (so the well
                // keeps its height and nothing reflows) but is invisible and out of the
                // accessibility tree, so the draggable tag is the only thing a user or TalkBack
                // meets there.
                Column(
                    modifier = if (tagOnPanel) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    VuRack(level = uiState.inputLevel)
                }
            }

            MemoryWell(uiState, saveFormat, Modifier.spare(weight = 2.5f))
        }
    }
}

/** The explanation of every state except an error. Off with audio still in memory shows while turning off. */
private val RESERVED_EXPLANATIONS = listOf(
    R.string.dashboard_switch_warning,
    R.string.dashboard_idle_empty_explanation,
    R.string.dashboard_idle_explanation,
    R.string.dashboard_paused_explanation,
)

@Composable
private fun Explanation(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, fontSize = 13.sp, lineHeight = 16.sp, color = TextSoft)
}

@Composable
private fun Text12(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    end: Boolean = false,
    lineHeight: TextUnit = TextUnit.Unspecified,
) {
    Text(
        text = text,
        modifier = modifier,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        fontSize = 12.sp,
        lineHeight = lineHeight,
        color = color,
        textAlign = if (end) TextAlign.End else null,
    )
}

/** A label/value header: side by side, weighted so neither pushes the other off; stacked at large text. */
@Composable
private fun HeaderPair(label: String, value: String, color: Color) {
    if (rememberLargeText()) {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text12(label, color)
            Text12(value, color)
        }
    } else {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
            Text12(label, color, Modifier.weight(1f))
            // Unweighted: measured first, so the right-aligned value (dBFS) is never
            // clipped; the label takes whatever width remains.
            Text12(value, color, Modifier, end = true)
        }
    }
}

/**
 * Segmented meter driven by the microphone's real peak level (issue #175). A short
 * `animateFloatAsState` smooths between measurements; it settles on a value the microphone really
 * produced and zero stays visibly empty (floor, never a minimum of one lit segment).
 */
@Composable
internal fun VuRack(level: Float) {
    val smoothed by animateFloatAsState(
        targetValue = level.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 120, easing = LinearEasing),
        label = "mic-level",
    )
    val lit = (smoothed * VU_SEGMENTS).toInt().coerceIn(0, VU_SEGMENTS)
    val label = stringResource(R.string.dashboard_card_vu_label).uppercase()
    val noSignal = stringResource(R.string.dashboard_mic_level_no_signal)
    Box {
        // "No signal" is wider than a level and can wrap the label. Its height stays reserved, so
        // going from silence to sound moves nothing.
        if (level > 0f) {
            Box(Modifier.alpha(0f).clearAndSetSemantics {}) { HeaderPair(label, noSignal, TextSoft) }
        }
        HeaderPair(
            label = label,
            value = if (level <= 0f) noSignal else stringResource(R.string.dashboard_mic_level_dbfs, dbfsFor(level)),
            color = TextSoft,
        )
    }
    SegmentRow(
        count = VU_SEGMENTS,
        lit = lit,
        litColor = { i ->
            when {
                i >= (VU_SEGMENTS * 0.85f).toInt() -> WarningRed
                i >= (VU_SEGMENTS * 0.65f).toInt() -> CautionAmber
                else -> AvionicsGreen
            }
        },
        unlit = CockpitRivetBorder,
        segmentHeight = 16.dp,
        gap = 3.dp,
    )
}

/** "Audio in memory" with what it is made of: the format it is saved in and the capture rate. */
@Composable
private fun MemoryHeader(preset: QualityPreset, saveFormat: SaveAudioFormat?) {
    val label = stringResource(R.string.dashboard_memory_label).uppercase()
    val rate = stringResource(preset.dashboardTagLabelRes())
    val codec = saveFormat?.let { codecSpec(it, preset) }
    val shownRate = if (codec != null && preset.channelCount > 1) sampleRateSpec(preset) else rate
    val spec = buildAnnotatedString {
        if (codec != null) {
            withStyle(SpanStyle(color = TextStencil)) { append(codec) }
            append(' ')
        }
        append(shownRate)
    }
    // Read out in full, also where the channels are left off the screen.
    val specModifier = Modifier.testTag(AUDIO_SPEC_TEST_TAG)
        .semantics { contentDescription = listOfNotNull(codec, rate).joinToString(", ") }
    if (rememberLargeText()) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text12(label, TextSoft, lineHeight = 16.sp)
            Text(spec, specModifier, color = TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, lineHeight = 16.sp)
        }
    } else {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text12(label, TextSoft, lineHeight = 16.sp)
            // One line, stepped down in the longest languages, so it never adds a line to the panel.
            Text(
                text = spec,
                modifier = specModifier.weight(1f).height(with(LocalDensity.current) { 16.sp.toDp() }),
                color = TextMuted,
                autoSize = TextAutoSize.StepBased(minFontSize = 7.5.sp, maxFontSize = 11.sp, stepSize = 0.5.sp),
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.End,
                lineHeight = 1.4.em,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/** Large buffered time, `/ capacity`, and the 30-segment tape. All values are the real buffer's. */
@Composable
private fun MemoryWell(uiState: DashboardUiState, saveFormat: SaveAudioFormat?, modifier: Modifier = Modifier) {
    val bufferedLabel = formatMillisAsClock(uiState.bufferedMillis)
    val capacityLabel = formatMillisAsClock(uiState.capacityMillis)
    val lit = tapeSegmentsLit(uiState.bufferedMillis, uiState.capacityMillis, TAPE_SEGMENTS)
    val progressCd = stringResource(R.string.dashboard_buffer_status_cd, bufferedLabel, capacityLabel)
    InstrumentWell(
        modifier = modifier.testTag(MEMORY_WELL_TEST_TAG),
        verticalPadding = 4.dp,
        spacing = 0.dp,
    ) {
        SpareHeightColumn(gap = 2.dp, gapWeight = 0.3f, edgeWeight = 0.5f, modifier = Modifier.weight(1f, fill = true)) {
            MemoryHeader(uiState.qualityPreset, saveFormat)
            val time: @Composable (Modifier) -> Unit = { m ->
                // The largest size that fits both the width and the height this row was given.
                Text(
                    text = bufferedLabel,
                    modifier = m.testTag(MEMORY_TIME_TEST_TAG),
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.ExtraBold,
                    lineHeight = 1.1.em,
                    color = if (uiState.bufferedMillis > 0L) TextStencil else TextMuted,
                    maxLines = 1,
                    softWrap = false,
                    autoSize = TextAutoSize.StepBased(
                        minFontSize = 12.sp, maxFontSize = 96.sp, stepSize = 1.sp,
                    ),
                )
            }
            val capacity: @Composable (Modifier) -> Unit = { m ->
                Text(
                    text = "/ $capacityLabel",
                    modifier = m,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 16.sp,
                    color = TextSoft,
                )
            }
            // The digits never go below their size on the shortest phone.
            val digits = with(LocalDensity.current) { 48.sp.toDp() }
            val capacityLine = with(LocalDensity.current) { 24.sp.toDp() }
            val stacked = rememberLargeText()
            BoxWithConstraints(
                Modifier.spare(weight = 2f, min = if (stacked) digits + capacityLine else digits),
                contentAlignment = Alignment.CenterStart,
            ) {
                // Auto-sized text keeps its old, smaller size when it is only given more height. A
                // new text per height makes the size depend on the space alone, not on what came before.
                key(constraints.maxHeight) {
                    if (stacked) {
                        Column {
                            time(Modifier.fillMaxWidth().weight(1f))
                            capacity(Modifier)
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            time(Modifier.weight(1f, fill = false).alignByBaseline())
                            capacity(Modifier.alignByBaseline())
                        }
                    }
                }
            }
            Box(Modifier.spare(weight = 1f, min = 16.dp).semantics { contentDescription = progressCd }) {
                SegmentRow(
                    count = TAPE_SEGMENTS,
                    lit = lit,
                    litColor = { TextSoft },
                    unlit = CockpitRivetBorder,
                    segmentHeight = null,
                    gap = 2.dp,
                    modifier = Modifier.fillMaxHeight().testTag(MEMORY_TAPE_TEST_TAG),
                )
            }
        }
    }
}
