package cc.machado.audioblackbox.ui.dashboard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import cc.machado.audioblackbox.R
import cc.machado.audioblackbox.ui.forwardActionResources
import cc.machado.audioblackbox.ui.theme.AvionicsGreen
import cc.machado.audioblackbox.ui.theme.AvionicsGreenDim
import cc.machado.audioblackbox.ui.theme.AvionicsKeySwitch
import cc.machado.audioblackbox.ui.theme.CautionAmber
import cc.machado.audioblackbox.ui.theme.CockpitFrameOff
import cc.machado.audioblackbox.ui.theme.CockpitPanelRaised
import cc.machado.audioblackbox.ui.theme.CockpitRivetBorder
import cc.machado.audioblackbox.ui.theme.CockpitSlate
import cc.machado.audioblackbox.ui.theme.FlightOrange
import cc.machado.audioblackbox.ui.theme.FlightOrangeDark
import cc.machado.audioblackbox.ui.theme.FlightOrangeLight
import cc.machado.audioblackbox.ui.theme.PulsingDot
import cc.machado.audioblackbox.ui.theme.TextMuted
import cc.machado.audioblackbox.ui.theme.TextSoft
import cc.machado.audioblackbox.ui.theme.TextStencil
import java.text.NumberFormat

/** Test tags for the Save button's two text lines, so layout tests read the real layouts. */
const val SAVE_TITLE_TEST_TAG = "dashboard_save_title"
const val SAVE_CAPTION_TEST_TAG = "dashboard_save_caption"

/** Test tag of the striped frame, whose bounds (8dp wider than the face) must stay on screen. */
const val SAVE_FRAME_TEST_TAG = "dashboard_save_frame"
const val SAVE_FACE_TEST_TAG = "dashboard_save_face"
const val SAVE_PROGRESS_TEST_TAG = "dashboard_save_progress"

/**
 * Saira Condensed ExtraBold (SIL OFL 1.1, 96,580 bytes, license shipped in
 * `assets/licenses/SairaCondensed-OFL.txt`). Used only by the SAVE title: the one place the
 * approved reference uses a condensed stencil face. Everything else stays on system fonts.
 */
private val SairaCondensed = FontFamily(Font(R.font.saira_condensed_extrabold, FontWeight.ExtraBold))

private val SAVE_MIN_TARGET = 48.dp
private val LIVE_MIN_HEIGHT = 56.dp

/** Engine switch colours: green recording, amber paused, neutral off/error (never orange). */
@Composable
internal fun EngineKeySwitch(
    checked: Boolean,
    enabled: Boolean,
    tone: StatusTone,
    label: String,
    stateText: String,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val border = when (tone) {
        StatusTone.RECORDING -> AvionicsGreen
        StatusTone.PAUSED -> CautionAmber
        StatusTone.OFF, StatusTone.ERROR -> TextMuted
    }
    val track = if (tone == StatusTone.RECORDING) AvionicsGreenDim else CockpitPanelRaised
    AvionicsKeySwitch(
        checked = checked, enabled = enabled, borderColor = border, trackColor = track,
        label = label, stateText = stateText, onToggle = onToggle, modifier = modifier,
    )
}

/**
 * The large SAVE control (owner-amended v2 button): dark-orange / black diagonal striped frame
 * when armed, a recessed orange face, the condensed SAVE title and a caption carrying the real
 * buffered duration. Disabled (no audio, exporting, live running) the frame is smooth and the
 * face neutral. Height comes from content + padding with a 48dp floor, never a fixed value, so
 * 200% text grows the button instead of clipping it.
 */
@Composable
internal fun SaveHazardButton(
    title: String,
    caption: String,
    armed: Boolean,
    inProgress: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onTitleLayout: ((TextLayoutResult) -> Unit)? = null,
    onCaptionLayout: ((TextLayoutResult) -> Unit)? = null,
    progress: Int? = null,
    captionVariants: List<String> = listOf(caption),
) {
    val frameShape = RoundedCornerShape(4.dp)
    val period = with(LocalDensity.current) { 20.dp.toPx() * 0.70710678f }
    val frame: Brush = if (armed) {
        Brush.linearGradient(
            colorStops = arrayOf(
                0f to FlightOrangeDark, 0.5f to FlightOrangeDark, 0.5f to CockpitSlate, 1f to CockpitSlate,
            ),
            start = Offset.Zero,
            end = Offset(period, period),
            tileMode = TileMode.Repeated,
        )
    } else {
        SolidColor(CockpitFrameOff)
    }
    val ink = if (armed) CockpitSlate else TextMuted
    // The action's semantics cover the whole striped frame. Scroll-to-action must bring its
    // 8dp rim above navigation too; targeting only the inset face left that rim hidden at 200%.
    Box(
        modifier = modifier.fillMaxWidth()
            .clickable(enabled = armed, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .testTag(SAVE_FRAME_TEST_TAG)
                .clip(frameShape)
                .background(frame)
                .border(1.dp, Color.Black, frameShape)
                .padding(8.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(2.dp),
                color = if (armed) FlightOrange else CockpitPanelRaised,
                border = BorderStroke(1.dp, Color.Black),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = SAVE_MIN_TARGET)
                    .testTag(SAVE_FACE_TEST_TAG),
            ) {
                Box(
                    modifier = Modifier.drawBehind {
                        if (armed) {
                            drawRect(FlightOrangeLight, size = Size(size.width, 3.dp.toPx()))
                            val base = 8.dp.toPx()
                            drawRect(FlightOrangeDark, topLeft = Offset(0f, size.height - base), size = Size(size.width, base))
                        } else {
                            drawRect(Color.White.copy(alpha = 0.08f), size = Size(size.width, 2.dp.toPx()))
                        }
                    },
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth()
                            // The lower inset holds the progress tape: the orange lip is not drawn while saving.
                            .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        // One line, stepped down to a floor so no locale breaks inside the word.
                        Text(
                            text = title,
                            modifier = Modifier.testTag(SAVE_TITLE_TEST_TAG),
                            onTextLayout = onTitleLayout,
                            fontFamily = SairaCondensed,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.1.em, // em, so tracking shrinks with the stepped-down size
                            lineHeight = 38.sp,
                            textAlign = TextAlign.Center,
                            color = ink,
                            maxLines = 1,
                            softWrap = false,
                            autoSize = TextAutoSize.StepBased(
                                minFontSize = 12.sp, maxFontSize = 38.sp, stepSize = 1.sp,
                            ),
                        )
                        // Reserve the largest caption at this width/font scale, including the
                        // committed 100% and drained-buffer state, without fixing button height.
                        val measurer = rememberTextMeasurer()
                        val captionStyle = LocalTextStyle.current.copy(
                            fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                        )
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val captionWidth = with(LocalDensity.current) { maxWidth.roundToPx() }
                            val captionLines = captionVariants.maxOf { variant ->
                                measurer.measure(
                                    variant, captionStyle, constraints = Constraints(maxWidth = captionWidth),
                                ).lineCount
                            }
                            Text(
                                text = caption,
                                modifier = Modifier.fillMaxWidth().testTag(SAVE_CAPTION_TEST_TAG),
                                onTextLayout = onCaptionLayout,
                                style = captionStyle,
                                minLines = captionLines,
                                color = ink,
                            )
                        }
                    }
                    // No live region: TalkBack can query progress without announcing every point.
                    if (inProgress && progress != null) {
                        SegmentRow(
                            count = 30,
                            lit = progress.coerceIn(0, 100) * 30 / 100,
                            litColor = { FlightOrange },
                            unlit = CockpitRivetBorder,
                            segmentHeight = 7.dp,
                            gap = 2.dp,
                            modifier = Modifier.align(Alignment.BottomCenter)
                                .padding(horizontal = 16.dp).padding(bottom = 4.dp)
                                .testTag(SAVE_PROGRESS_TEST_TAG)
                                .semantics {
                                    progressBarRangeInfo = ProgressBarRangeInfo(progress.coerceIn(0, 100) / 100f, 0f..1f)
                                },
                        )
                    }
                }
            }
        }
    }
}

/** The secondary Live key under SAVE: a dark raised key with an orange lamp, label left. */
@Composable
internal fun LiveKeyButton(
    label: String,
    caption: String,
    captionVariants: List<String>,
    pulsing: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onCaptionLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    val largeText = LocalDensity.current.fontScale >= 1.5f
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(6.dp),
        color = CockpitPanelRaised,
        border = BorderStroke(1.dp, CockpitRivetBorder),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = LIVE_MIN_HEIGHT)
            .semantics { this.contentDescription = contentDescription },
    ) {
        Box(
            modifier = Modifier
                .drawBehind {
                    drawRect(Color.White.copy(alpha = 0.10f), size = Size(size.width, 2.dp.toPx()))
                    val base = 3.dp.toPx()
                    drawRect(
                        Color.Black.copy(alpha = 0.5f),
                        topLeft = Offset(0f, size.height - base),
                        size = Size(size.width, base),
                    )
                }
                .padding(horizontal = 16.dp, vertical = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (largeText) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (pulsing) {
                            PulsingDot(color = FlightOrange, size = 10.dp)
                        } else {
                            Box(Modifier.size(10.dp).background(FlightOrange, CircleShape))
                        }
                        Text(
                            text = label.uppercase(),
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 16.sp,
                            color = TextStencil,
                        )
                    }
                    ReservedLiveCaption(
                        caption = caption,
                        variants = captionVariants,
                        largeText = true,
                        modifier = Modifier.fillMaxWidth(),
                        onCaptionLayout = onCaptionLayout,
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.weight(1.3f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (pulsing) {
                            PulsingDot(color = FlightOrange, size = 10.dp)
                        } else {
                            Box(Modifier.size(10.dp).background(FlightOrange, CircleShape))
                        }
                        Text(
                            text = label.uppercase(),
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 16.sp,
                            color = TextStencil,
                        )
                    }
                    ReservedLiveCaption(
                        caption = caption,
                        variants = captionVariants,
                        largeText = false,
                        modifier = Modifier.weight(0.7f),
                        onCaptionLayout = onCaptionLayout,
                    )
                }
            }
        }
    }
}

@Composable
private fun ReservedLiveCaption(
    caption: String,
    variants: List<String>,
    largeText: Boolean,
    modifier: Modifier,
    onCaptionLayout: ((TextLayoutResult) -> Unit)?,
) {
    val measurer = rememberTextMeasurer()
    val style = if (largeText) LocalTextStyle.current.copy(fontSize = 13.sp)
        else LocalTextStyle.current.copy(fontSize = 13.sp, lineHeight = 17.sp,
            textAlign = TextAlign.End)
    BoxWithConstraints(modifier) {
        val captionWidth = with(LocalDensity.current) { maxWidth.roundToPx() }
        val measureConstraints = Constraints(maxWidth = captionWidth)
        val reservedLines = variants.maxOf { variant ->
            measurer.measure(variant, style, constraints = measureConstraints).lineCount
        }
        val currentLines = measurer.measure(caption, style,
            constraints = measureConstraints).lineCount
        Box(Modifier.fillMaxWidth()) {
            // The invisible text reserves the same lines in every state. Keep only the visible
            // caption in the semantics tree and align a short caption within that reservation.
            Text(caption, Modifier.fillMaxWidth().clearAndSetSemantics {},
                style = style, minLines = reservedLines, color = Color.Transparent)
            Text(caption,
                modifier = Modifier.fillMaxWidth().align(when {
                    largeText && currentLines == 1 -> Alignment.CenterStart
                    largeText -> Alignment.TopStart
                    currentLines == 1 -> Alignment.CenterEnd
                    else -> Alignment.TopEnd
                }),
                onTextLayout = onCaptionLayout, style = style, color = TextSoft)
        }
    }
}

/**
 * Save (primary, outside the chassis) with Live (secondary) below it. Every state the old
 * `ActionPanelRow` carried is preserved: save disabled with no audio, while exporting (progress and
 * "Writing to disk"), and while live runs; live start/stop identity swap via test tags, the elapsed
 * clock live region, and the free-cap countdown.
 */
@Composable
internal fun SaveAndLiveControls(
    uiState: DashboardUiState,
    onSaveRecent: () -> Unit,
    onStartForwardRecording: () -> Unit,
    onStopForwardRecording: () -> Unit,
    modifier: Modifier = Modifier,
    onSaveTitleLayout: ((TextLayoutResult) -> Unit)? = null,
    onSaveCaptionLayout: ((TextLayoutResult) -> Unit)? = null,
    showSave: Boolean = true,
    showLive: Boolean = true,
) {
    var lastSaveClickTime by remember { mutableLongStateOf(0L) }
    val isExporting = uiState.saveState is SaveUiState.Exporting
    val isSavingToLive = uiState.forwardRecordingState is ForwardRecordingUiState.Recording
    val bufferedClock = formatMillisAsClock(uiState.bufferedMillis)
    val capacityMinutes = (uiState.capacityMillis / 60_000L).toInt()

    val saveTitle = stringResource(
        if (isExporting) R.string.dashboard_panel_save_saving_label else R.string.dashboard_panel_save_label,
    ).uppercase()
    val locale = LocalConfiguration.current.locales[0]
    val percentFormat = remember(locale) {
        NumberFormat.getPercentInstance(locale)
    }
    val writingCaption = stringResource(R.string.dashboard_panel_save_caption_saving)
    val saveCaption = when (val active = activeSaveCaptionResource(isExporting, isSavingToLive)) {
        null -> when {
            uiState.bufferedMillis == 0L -> stringResource(R.string.dashboard_panel_save_caption_no_audio)
            uiState.isBufferFull -> stringResource(R.string.dashboard_panel_save_caption_full, capacityMinutes)
            else -> {
                val span = bufferedSpan(uiState.bufferedMillis)
                val res = bufferedSpanCaptionRes(span)
                if (span.value == 1) stringResource(res) else stringResource(res, span.value)
            }
        }
        else -> stringResource(active)
    } + if (isExporting && uiState.saveProgress != null) " ${percentFormat.format(uiState.saveProgress / 100.0)}" else ""
    val captionVariants = listOf(
        "$writingCaption ${percentFormat.format(1.0)}",
        stringResource(R.string.dashboard_panel_save_caption_no_audio),
        stringResource(R.string.dashboard_panel_save_caption_full, capacityMinutes),
        stringResource(R.string.dashboard_panel_save_caption_live),
        stringResource(R.string.dashboard_save_caption_last_min_one),
        stringResource(R.string.dashboard_save_caption_last_min, capacityMinutes),
        stringResource(R.string.dashboard_save_caption_last_sec_one),
        stringResource(R.string.dashboard_save_caption_last_sec, 59),
    )
    val saveCd = when {
        isExporting -> stringResource(R.string.dashboard_save_exporting_title)
        isSavingToLive -> stringResource(R.string.dashboard_save_button_cd_live)
        uiState.bufferedMillis == 0L -> stringResource(R.string.dashboard_save_disabled_no_audio)
        uiState.isBufferFull -> stringResource(R.string.dashboard_save_button_cd_full, capacityMinutes)
        else -> stringResource(R.string.dashboard_save_button_cd_partial, bufferedClock)
    }

    val forwardState = uiState.forwardRecordingState
    val isForwardRecording = forwardState is ForwardRecordingUiState.Recording
    val elapsedClock = (forwardState as? ForwardRecordingUiState.Recording)?.let {
        formatMillisAsClock(it.elapsedMillis)
    }
    val liveAction = forwardActionResources(isForwardRecording)
    // Issue #443: the engine's own countdown (null for Pro/Unknown), shown only in the final window.
    val freeRemainingClock = (forwardState as? ForwardRecordingUiState.Recording)?.freeRemainingMillis
        ?.takeIf { it < FREE_CAP_WARNING_MILLIS }
        ?.let { formatMillisAsClock(it) }
    val liveCaption = if (uiState.captureStatus is CaptureStatus.Recovering) {
        stringResource(R.string.audio_input_no_microphone_title)
    } else if (freeRemainingClock != null) {
        stringResource(R.string.pro_remaining, freeRemainingClock)
    } else if (elapsedClock != null) {
        stringResource(R.string.dashboard_panel_live_caption_recording, elapsedClock)
    } else {
        stringResource(R.string.dashboard_panel_live_caption_idle)
    }
    val liveCaptionVariants = listOf(
        stringResource(R.string.dashboard_panel_live_caption_idle),
        stringResource(R.string.audio_input_no_microphone_title),
        stringResource(R.string.dashboard_panel_live_caption_recording, "9999:59"),
        stringResource(R.string.pro_remaining, "9999:59"),
    )
    // The elapsed clock is announced through the live button's own live region (PR #343 round 2);
    // a plain Compose semantics liveRegion, unrelated to the RemoteViews restriction of #291.
    val liveCd = if (uiState.captureStatus is CaptureStatus.Recovering) {
        stringResource(R.string.audio_input_no_microphone_title) + " · " +
            stringResource(liveAction.contentDescription)
    } else if (elapsedClock != null) {
        stringResource(
            R.string.dashboard_forward_live_announcement,
            if (freeRemainingClock != null) {
                stringResource(R.string.pro_remaining_cd, freeRemainingClock)
            } else {
                stringResource(R.string.dashboard_forward_elapsed_cd, elapsedClock)
            },
            stringResource(liveAction.contentDescription),
        )
    } else {
        stringResource(liveAction.contentDescription)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (showSave) SaveHazardButton(
            title = saveTitle,
            caption = saveCaption,
            armed = uiState.canSave,
            inProgress = isExporting,
            progress = uiState.saveProgress,
            captionVariants = captionVariants,
            contentDescription = saveCd,
            onClick = {
                val now = System.currentTimeMillis()
                if (now - lastSaveClickTime >= 500L) {
                    lastSaveClickTime = now
                    onSaveRecent()
                }
            },
            modifier = Modifier.testTag(SAVE_BUTTON_TEST_TAG),
            onTitleLayout = onSaveTitleLayout,
            onCaptionLayout = onSaveCaptionLayout,
        )
        if (showLive) LiveKeyButton(
            label = stringResource(liveAction.label),
            caption = liveCaption,
            captionVariants = liveCaptionVariants,
            pulsing = isForwardRecording && uiState.captureStatus !is CaptureStatus.Recovering,
            contentDescription = liveCd,
            onClick = if (isForwardRecording) onStopForwardRecording else onStartForwardRecording,
            modifier = Modifier
                .testTag(if (isForwardRecording) FORWARD_STOP_BUTTON_TEST_TAG else FORWARD_START_BUTTON_TEST_TAG)
                .semantics { if (isForwardRecording) liveRegion = LiveRegionMode.Polite },
        )
    }
}
