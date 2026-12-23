package cc.machado.audioblackbox.ui.dashboard

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.machado.audioblackbox.R
import cc.machado.audioblackbox.ui.dashboardTagLabelRes
import cc.machado.audioblackbox.ui.theme.AvionicsGreen
import cc.machado.audioblackbox.ui.theme.CautionAmber
import cc.machado.audioblackbox.ui.theme.CockpitPanel
import cc.machado.audioblackbox.ui.theme.CockpitRivet
import cc.machado.audioblackbox.ui.theme.CockpitRivetBorder
import cc.machado.audioblackbox.ui.theme.CockpitWell
import cc.machado.audioblackbox.ui.theme.PulsingDot
import cc.machado.audioblackbox.ui.theme.RADIUS_RIVET
import cc.machado.audioblackbox.ui.theme.RADIUS_SM
import cc.machado.audioblackbox.ui.theme.TextMuted
import cc.machado.audioblackbox.ui.theme.TextSoft
import cc.machado.audioblackbox.ui.theme.TextStencil
import cc.machado.audioblackbox.ui.theme.WarningRed

/** Test tag of the big buffered-time readout, so tests can read its real layout. */
const val MEMORY_TIME_TEST_TAG = "dashboard_memory_time"
/** Bounds of the entire memory well, including its label and tape. */
const val MEMORY_WELL_TEST_TAG = "dashboard_memory_well"
/** Bounds of the mic VU well (also the REMOVE BEFORE FLIGHT tag's anchor). */
const val VU_WELL_TEST_TAG = "dashboard_vu_well"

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

/**
 * The metal chassis: panel fill, firm 1dp frame, top highlight / bottom shade, four rivets.
 * Matches the spec's `.chassis` (docs/design/index.html), 8dp corners.
 */
@Composable
private fun ChassisPlate(
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(RADIUS_SM)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CockpitPanel)
            .border(1.dp, CockpitRivetBorder, shape)
            .drawBehind {
                drawRect(Color.White.copy(alpha = 0.10f), size = Size(size.width, 2.dp.toPx()))
                val shade = 3.dp.toPx()
                drawRect(
                    Color.Black.copy(alpha = 0.5f),
                    topLeft = Offset(0f, size.height - shade),
                    size = Size(size.width, shade),
                )
                val r = 3.5.dp.toPx()
                val inset = 7.dp.toPx() + r
                for (x in listOf(inset, size.width - inset)) {
                    for (y in listOf(inset, size.height - inset)) {
                        drawCircle(CockpitRivet, radius = r, center = Offset(x, y))
                    }
                }
            },
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = if (compact) 14.dp else 20.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp),
            content = { content() },
        )
    }
}

/** A recessed instrument window: darkest fill, firm 2dp frame, square-ish corners. */
@Composable
private fun InstrumentWell(
    modifier: Modifier = Modifier,
    verticalPadding: Dp = 12.dp,
    spacing: Dp = 10.dp,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(RADIUS_RIVET)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(CockpitWell, shape)
            .border(2.dp, CockpitRivetBorder, shape)
            .padding(horizontal = 12.dp, vertical = verticalPadding),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) { content() }
}

/** Equal-width flat segments; lit ones take [litColor], the rest [unlit]. */
@Composable
private fun SegmentRow(
    count: Int,
    lit: Int,
    litColor: (Int) -> Color,
    unlit: Color,
    segmentHeight: Dp,
    gap: Dp,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
        for (i in 0 until count) {
            Box(
                Modifier
                    .weight(1f)
                    .height(segmentHeight)
                    .background(if (i < lit) litColor(i) else unlit),
            )
        }
    }
}

/**
 * The engine chassis: status plate, annunciator well with the state-coloured switch and the
 * adjacent warning, plus the buffered-time readout and the mic VU rack (also the REMOVE BEFORE
 * FLIGHT tag's anchor). In Idle the tag's well sits directly below status and above MemoryWell so
 * the standby ribbon is whole without scrolling; in all other states MemoryWell precedes the mic
 * rack. Save and Live live outside the chassis, below.
 */
@Composable
internal fun EngineChassisCard(
    uiState: DashboardUiState,
    onToggleEngine: () -> Unit,
    rbfSlot: RbfOverlaySlot,
    compact: Boolean = false,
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
        modifier = Modifier.semantics {
            liveRegion = LiveRegionMode.Polite
            contentDescription = announcement
        },
        compact = compact,
    ) {
        // Status plate: label left, sample-rate tag right (issue #337: weighted so neither side
        // pushes the other off at the narrowest width; stacked at large text).
        HeaderPair(
            label = stringResource(R.string.dashboard_chassis_label).uppercase(),
            value = stringResource(uiState.qualityPreset.dashboardTagLabelRes()),
            color = TextMuted,
        )

        InstrumentWell(
            verticalPadding = if (compact) 8.dp else 12.dp,
            spacing = if (compact) 6.dp else 10.dp,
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
                            lineHeight = 24.sp,
                            color = tone.color(),
                            maxLines = 1,
                            softWrap = false,
                            autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = 20.sp, stepSize = 1.sp),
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
            Text(
                text = explanation,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = TextSoft,
            )
            if (status is CaptureStatus.Error && status.message.isNotBlank()) {
                Text(
                    text = status.message,
                    fontSize = 12.sp,
                    color = WarningRed,
                )
            }
        }

        // VU rack: the REMOVE BEFORE FLIGHT tag is laid over this well, so it costs the card no
        // height and appearing/disappearing never reflows anything (issue #284).
        val vuWell: @Composable () -> Unit = {
            InstrumentWell(
                modifier = Modifier
                    .testTag(VU_WELL_TEST_TAG)
                    .onGloballyPositioned(rbfSlot::onAnchor),
                verticalPadding = if (compact) 8.dp else 10.dp,
            ) {
                // Standby: the RBF tag replaces the meter. The meter stays laid out (so the well
                // keeps its height and nothing reflows) but is invisible and out of the
                // accessibility tree, so the draggable tag is the only thing a user or TalkBack
                // meets there.
                val tagOnPanel = RemoveBeforeFlightTagPolicy.isOnPanel(uiState.captureStatus, uiState.engineSwitch)
                Column(
                    modifier = if (tagOnPanel) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    VuRack(level = uiState.inputLevel)
                }
            }
        }

        if (status is CaptureStatus.Idle) {
            vuWell()
            MemoryWell(uiState, compact = compact)
        } else {
            // Active/paused/error: buffered time is the dashboard's key reading, so keep it before
            // the mic rack above the pinned Save control on the approved phone viewports.
            MemoryWell(uiState, compact = compact)
            vuWell()
        }
    }
}

@Composable
private fun Text12(text: String, color: Color, modifier: Modifier = Modifier, end: Boolean = false) {
    Text(
        text = text,
        modifier = modifier,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        fontSize = 12.sp,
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
            // Unweighted: measured first, so the right-aligned value (dBFS, audio format) is never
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
private fun VuRack(level: Float) {
    val smoothed by animateFloatAsState(
        targetValue = level.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 120, easing = LinearEasing),
        label = "mic-level",
    )
    val lit = (smoothed * VU_SEGMENTS).toInt().coerceIn(0, VU_SEGMENTS)
    HeaderPair(
        label = stringResource(R.string.dashboard_card_vu_label).uppercase(),
        value = if (level <= 0f) {
            stringResource(R.string.dashboard_mic_level_no_signal)
        } else {
            stringResource(R.string.dashboard_mic_level_dbfs, dbfsFor(level))
        },
        color = TextSoft,
    )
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

/** Large buffered time, `/ capacity`, and the 30-segment tape. All values are the real buffer's. */
@Composable
private fun MemoryWell(uiState: DashboardUiState, compact: Boolean = false) {
    val bufferedLabel = formatMillisAsClock(uiState.bufferedMillis)
    val capacityLabel = formatMillisAsClock(uiState.capacityMillis)
    val lit = tapeSegmentsLit(uiState.bufferedMillis, uiState.capacityMillis, TAPE_SEGMENTS)
    val progressCd = stringResource(R.string.dashboard_buffer_status_cd, bufferedLabel, capacityLabel)
    InstrumentWell(
        modifier = Modifier.testTag(MEMORY_WELL_TEST_TAG),
        verticalPadding = if (compact) 8.dp else 12.dp,
        spacing = if (compact) 4.dp else 10.dp,
    ) {
        Text12(stringResource(R.string.dashboard_memory_label).uppercase(), TextSoft)
        val time: @Composable (Modifier) -> Unit = { m ->
            // Stepped down to fit one line at any width/font scale (a 3-digit capacity at 200%).
            Text(
                text = bufferedLabel,
                modifier = m.testTag(MEMORY_TIME_TEST_TAG),
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.ExtraBold,
                lineHeight = 68.sp,
                color = if (uiState.bufferedMillis > 0L) TextStencil else TextMuted,
                maxLines = 1,
                softWrap = false,
                autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = 64.sp, stepSize = 1.sp),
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
        if (rememberLargeText()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                time(Modifier.fillMaxWidth())
                capacity(Modifier)
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                time(Modifier.weight(1f, fill = false))
                capacity(Modifier.padding(bottom = 6.dp))
            }
        }
        Box(Modifier.semantics { contentDescription = progressCd }) {
            SegmentRow(
                count = TAPE_SEGMENTS,
                lit = lit,
                litColor = { TextSoft },
                unlit = CockpitRivetBorder,
                segmentHeight = 30.dp,
                gap = 2.dp,
            )
        }
    }
}
