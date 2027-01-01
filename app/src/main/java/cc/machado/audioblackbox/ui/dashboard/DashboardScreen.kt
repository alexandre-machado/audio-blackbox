package cc.machado.audioblackbox.ui.dashboard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cc.machado.audioblackbox.settings.SaveAudioFormat
import cc.machado.audioblackbox.settings.SaveAudioFormatPreferences
import cc.machado.audioblackbox.telemetry.DeviceGauges
import kotlinx.coroutines.flow.catch
import cc.machado.audioblackbox.ui.ScreenHeader
import cc.machado.audioblackbox.R
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import cc.machado.audioblackbox.audio.CaptureErrorReason
import cc.machado.audioblackbox.audio.CaptureState
import cc.machado.audioblackbox.audio.QualityPreset
import cc.machado.audioblackbox.export.ErrorLogEntry
import cc.machado.audioblackbox.export.ErrorLogSeverity
import cc.machado.audioblackbox.export.ExportFailureReason
import cc.machado.audioblackbox.ui.theme.AudioBlackboxTheme
import cc.machado.audioblackbox.ui.theme.AvionicsCard
import cc.machado.audioblackbox.ui.theme.AvionicsCardHeaderBar
import cc.machado.audioblackbox.ui.theme.AvionicsGreen
import cc.machado.audioblackbox.ui.theme.AvionicsModal
import cc.machado.audioblackbox.ui.theme.AvionicsTag
import cc.machado.audioblackbox.ui.theme.CautionAmber
import cc.machado.audioblackbox.ui.theme.CockpitBorder
import cc.machado.audioblackbox.ui.theme.CockpitSlate
import cc.machado.audioblackbox.ui.theme.FlightOrange
import cc.machado.audioblackbox.ui.theme.RADIUS_SM
import cc.machado.audioblackbox.ui.theme.RemoveBeforeFlightTag
import cc.machado.audioblackbox.ui.theme.SCREEN_GUTTER
import cc.machado.audioblackbox.ui.theme.SECTION_SPACING
import cc.machado.audioblackbox.ui.theme.TelemetryCyan
import cc.machado.audioblackbox.ui.theme.TextMuted
import cc.machado.audioblackbox.ui.theme.TextStencil
import cc.machado.audioblackbox.ui.theme.WarningRed
import cc.machado.audioblackbox.ui.theme.WarningRedGlow
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first

/**
 * Hosts [DashboardViewModel] and renders [DashboardScreen] against its live state. The seam
 * between this and [DashboardScreen] exists so every visual state is a plain, previewable
 * function of a [DashboardUiState] value -- see the `@Preview`s below -- without needing a real
 * [cc.machado.audioblackbox.service.RecorderService] running.
 */
@Composable
fun DashboardRoute(
    modifier: Modifier = Modifier,
    viewModel: DashboardViewModel = viewModel(factory = DashboardViewModel.Factory),
    onOpenTelemetry: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val automaticCutWarning by cc.machado.audioblackbox.service.RecorderService.automaticCutWarning
        .collectAsStateWithLifecycle()
    val memoryNotice by cc.machado.audioblackbox.service.RecorderService.memoryNotice
        .collectAsStateWithLifecycle()
    val automaticMemoryEnabled by cc.machado.audioblackbox.service.RecorderService.automaticMemoryEnabled
        .collectAsStateWithLifecycle()
    val (proState, onPurchase) = cc.machado.audioblackbox.ui.rememberProPurchase()
    val errorLogUiState by viewModel.errorLogUiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val gauges by viewModel.gauges.collectAsStateWithLifecycle()
    // An unreadable preference leaves the codec out rather than naming the wrong one.
    val saveFormat by remember(context) { SaveAudioFormatPreferences(context).format.catch { } }
        .collectAsStateWithLifecycle(initialValue = null)
    DashboardScreen(
        uiState = uiState,
        automaticCutWarning = automaticCutWarning,
        memoryNotice = if (cc.machado.audioblackbox.BuildConfig.IS_TEST_VERSION) memoryNotice else
            cc.machado.audioblackbox.service.MemorySwitchNotice.NONE,
        automaticMemoryEnabled = cc.machado.audioblackbox.BuildConfig.IS_TEST_VERSION && automaticMemoryEnabled,
        gauges = gauges,
        saveFormat = saveFormat,
        onOpenTelemetry = onOpenTelemetry,
        proState = proState,
        onPurchase = onPurchase,
        onToggleEngine = viewModel::toggleEngine,
        onSaveRecent = viewModel::requestSave,
        onDismissSaveNotice = viewModel::dismissSaveNotice,
        onStartForwardRecording = viewModel::startForwardRecording,
        onStopForwardRecording = viewModel::stopForwardRecording,
        onDismissForwardNotice = viewModel::dismissForwardRecordingNotice,
        errorLogUiState = errorLogUiState,
        onOpenErrorLog = viewModel::openErrorLog,
        onDismissErrorLog = viewModel::dismissErrorLog,
        onNextErrorLogPage = viewModel::nextErrorLogPage,
        onPreviousErrorLogPage = viewModel::previousErrorLogPage,
        onRequestClearErrorLog = viewModel::requestClearErrorLog,
        onDismissClearErrorLogConfirmation = viewModel::dismissClearErrorLogConfirmation,
        onConfirmClearErrorLog = viewModel::confirmClearErrorLog,
        onCopyErrorLogPage = { entries ->
            DiagnosticsReportHelper.copyToClipboard(context, formatErrorLogPageForClipboard(entries))
        },
        modifier = modifier,
    )
}

@Composable
fun DashboardScreen(
    uiState: DashboardUiState,
    onToggleEngine: () -> Unit,
    onSaveRecent: () -> Unit,
    onDismissSaveNotice: () -> Unit,
    onStartForwardRecording: () -> Unit,
    onStopForwardRecording: () -> Unit,
    onDismissForwardNotice: () -> Unit,
    // Issue #346: all default to a no-op/empty state so every existing positional call site
    // (including every `@Preview` below) keeps compiling unchanged -- only DashboardRoute wires
    // these to a real ViewModel.
    errorLogUiState: ErrorLogUiState = ErrorLogUiState(),
    onOpenErrorLog: () -> Unit = {},
    onDismissErrorLog: () -> Unit = {},
    onNextErrorLogPage: () -> Unit = {},
    onPreviousErrorLogPage: () -> Unit = {},
    onRequestClearErrorLog: () -> Unit = {},
    onDismissClearErrorLogConfirmation: () -> Unit = {},
    onConfirmClearErrorLog: () -> Unit = {},
    onCopyErrorLogPage: (List<ErrorLogEntry>) -> Unit = {},
    modifier: Modifier = Modifier,
    proState: cc.machado.audioblackbox.ui.ProCardState = cc.machado.audioblackbox.ui.ProCardState(),
    onPurchase: () -> Unit = {},
    gauges: DeviceGauges = DeviceGauges(),
    /** What Save writes. Null until the preference is read; the codec is then left out. */
    saveFormat: SaveAudioFormat? = null,
    onOpenTelemetry: () -> Unit = {},
    automaticCutWarning: Boolean = false,
    automaticMemoryEnabled: Boolean = false,
    memoryNotice: cc.machado.audioblackbox.service.MemorySwitchNotice =
        cc.machado.audioblackbox.service.MemorySwitchNotice.NONE,
) {
    // Responsive pinning (AB-2212-02): at normal text on a phone-sized viewport Save and Live sit
    // fixed just above the tabs and only the engine panel scrolls. As available height shrinks
    // relative to font scale, Live joins the scroll first, then Save.
    val density = LocalDensity.current
    val fontScale = density.fontScale
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val extraScale = (fontScale - 1f).coerceAtLeast(0f)
        // Viewport budgets, not button heights: enlarged controls need more room, while a taller
        // phone can still keep Save pinned at 200% text.
        val saveBudget = PIN_SAVE_MIN_HEIGHT + 140.dp * extraScale
        val bothBudget = PIN_BOTH_MIN_HEIGHT + 220.dp * extraScale
        val pin = when {
            maxHeight < saveBudget -> DashboardPin.None
            maxHeight < bothBudget -> DashboardPin.SaveOnly
            else -> DashboardPin.SaveAndLive
        }
        val pinSave = pin != DashboardPin.None
        val pinLive = pin == DashboardPin.SaveAndLive
        val scrollTopPadding = SCREEN_GUTTER
        val scrollBottomPadding = if (pinSave) 8.dp else SCREEN_GUTTER
        val topPaddingPx = with(density) { scrollTopPadding.roundToPx() }
        val bottomPaddingPx = with(density) { scrollBottomPadding.roundToPx() }

        val scrollState = rememberScrollState()
        var saveNoticeBounds by remember { mutableStateOf<IntRange?>(null) }
        var forwardNoticeBounds by remember { mutableStateOf<IntRange?>(null) }

        val successNotice = rememberSuccessNotice(
            uiState.saveState, uiState.forwardRecordingState,
            onDismissSaveNotice, onDismissForwardNotice,
        )
        val saveOutcomeKey = uiState.saveState.takeIf { it.needsOutcomeCard() }
        val forwardOutcomeKey = uiState.forwardRecordingState.takeIf {
            it.needsOutcomeCard()
        }
        ScrollNewOutcomeIntoViewOnce(saveOutcomeKey) {
            scrollState.scrollOutcomeIntoView({ saveNoticeBounds }, bottomPaddingPx)
        }
        ScrollNewOutcomeIntoViewOnce(forwardOutcomeKey) {
            scrollState.scrollOutcomeIntoView({ forwardNoticeBounds }, bottomPaddingPx)
        }

        Column(modifier = Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                // On short screens Live scrolls below the instruments, so they keep their minimum
                // height: growing them would push it out of sight.
                val instrumentsWidth = maxWidth - (SCREEN_GUTTER + CHASSIS_PADDING) * 2
                val instrumentsHeight = with(density) {
                    if (pinLive) (constraints.maxHeight - topPaddingPx - bottomPaddingPx).coerceAtLeast(0).toDp() else 0.dp
                }
                val errorLogCard: @Composable () -> Unit = {
                    if (errorLogUiState.hasCrashOrErrorEntries) {
                        DurableErrorLogCard(
                            errorCount = errorLogUiState.errorCount,
                            crashCount = errorLogUiState.crashCount,
                            onClick = onOpenErrorLog,
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .padding(
                            start = SCREEN_GUTTER,
                            end = SCREEN_GUTTER,
                            top = scrollTopPadding,
                            bottom = scrollBottomPadding,
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(INSTRUMENT_GAP),
                ) {
                    SpareHeightColumn(
                        gap = INSTRUMENT_GAP,
                        gapWeight = 0.3f,
                        // Draw order, not layout. The REMOVE BEFORE FLIGHT tag is an overlay hosted
                        // inside EngineCard's slot. zIndex(1f) keeps it above later siblings in this
                        // scroll container where no LiftOverlayHost paints it (previews, isolated
                        // tests); in the app a dragged tag is painted above the whole window.
                        modifier = Modifier.zIndex(1f).fillMaxWidth().heightIn(min = instrumentsHeight),
                    ) {
                        ScreenHeader(
                            title = stringResource(R.string.app_name),
                            subtitle = stringResource(R.string.dashboard_app_subtitle),
                            dividerGap = INSTRUMENT_GAP,
                        )
                        EngineCard(
                            uiState = uiState,
                            onToggleEngine = onToggleEngine,
                            gauges = gauges,
                            // Decided by the screen alone, so no state change can move the panel.
                            gaugeLayout = gaugeLayout(
                                width = instrumentsWidth,
                                roomForDials = fontScale <= DIALS_MAX_FONT_SCALE && instrumentsHeight >= DIALS_MIN_HEIGHT,
                            ),
                            saveFormat = saveFormat,
                            onOpenTelemetry = onOpenTelemetry,
                            modifier = Modifier.zIndex(1f).spare(weight = 5f),
                        )
                        if (automaticMemoryEnabled) Text(
                            text = stringResource(R.string.automatic_memory_cut_warning),
                            color = if (automaticCutWarning) CautionAmber else androidx.compose.ui.graphics.Color.Transparent,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.fillMaxWidth().testTag("automatic_memory_dashboard_warning").then(if (automaticCutWarning)
                                Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                            else Modifier.clearAndSetSemantics { }),
                        )
                        if (memoryNotice != cc.machado.audioblackbox.service.MemorySwitchNotice.NONE) {
                            val message = when (memoryNotice) {
                                cc.machado.audioblackbox.service.MemorySwitchNotice.SAVING ->
                                    R.string.memory_saving_to_switch
                                cc.machado.audioblackbox.service.MemorySwitchNotice.SWITCH_FAILED ->
                                    R.string.memory_switch_failed
                                cc.machado.audioblackbox.service.MemorySwitchNotice.ENCODER_FAILED ->
                                    R.string.memory_encoder_failed
                                cc.machado.audioblackbox.service.MemorySwitchNotice.PARTIAL_FILE ->
                                    R.string.memory_partial_file
                                cc.machado.audioblackbox.service.MemorySwitchNotice.LIVE_QUALITY_BLOCKED ->
                                    R.string.memory_live_quality_blocked
                                cc.machado.audioblackbox.service.MemorySwitchNotice.NONE ->
                                    error("unreachable")
                            }
                            Text(stringResource(message), color = CautionAmber,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.fillMaxWidth().testTag("memorySwitchNotice")
                                    .semantics { liveRegion = LiveRegionMode.Polite })
                        }
                        if (pinLive) errorLogCard()
                    }
                    // Save (primary) with Live (secondary) below it, outside the chassis (issue #543).
                    if (!pinSave || !pinLive) {
                        SaveAndLiveControls(
                            uiState = uiState,
                            onSaveRecent = onSaveRecent,
                            onStartForwardRecording = onStartForwardRecording,
                            onStopForwardRecording = onStopForwardRecording,
                            showSave = !pinSave,
                            showLive = !pinLive,
                        )
                    }
                    if (!pinLive) errorLogCard()
                    if (errorLogUiState.isModalOpen) {
                        ErrorLogModal(
                            errorLogUiState = errorLogUiState,
                            onDismiss = onDismissErrorLog,
                            onNextPage = onNextErrorLogPage,
                            onPreviousPage = onPreviousErrorLogPage,
                            onRequestClear = onRequestClearErrorLog,
                            onDismissClearConfirmation = onDismissClearErrorLogConfirmation,
                            onConfirmClear = onConfirmClearErrorLog,
                            onCopyPage = onCopyErrorLogPage,
                        )
                    }
                    if (saveOutcomeKey != null) {
                        DisposableEffect(Unit) { onDispose { saveNoticeBounds = null } }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .onGloballyPositioned { coords ->
                                    val top = topPaddingPx + coords.positionInParent().y.roundToInt()
                                    saveNoticeBounds = top..(top + coords.size.height)
                                },
                        ) {
                            SaveOutcomeNotice(
                                saveState = uiState.saveState as SaveUiState.Error,
                                onDismiss = onDismissSaveNotice,
                                onRetry = onSaveRecent,
                            )
                        }
                    }
                    if (forwardOutcomeKey != null) {
                        DisposableEffect(Unit) { onDispose { forwardNoticeBounds = null } }
                        // Group the forward outcome and free-limit ProCard together so auto-scroll
                        // fits both when they fit, or aligns the notice's top edge when taller.
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .onGloballyPositioned { coords ->
                                    val top = topPaddingPx + coords.positionInParent().y.roundToInt()
                                    forwardNoticeBounds = top..(top + coords.size.height)
                                },
                            verticalArrangement = Arrangement.spacedBy(INSTRUMENT_GAP),
                        ) {
                            ForwardOutcomeNotice(
                                forwardState = uiState.forwardRecordingState,
                                onDismiss = onDismissForwardNotice,
                                onRetry = onStartForwardRecording,
                            )
                            // Issue #443: the cap notice links to the same purchase flow as Settings.
                            // Shown only for a session the engine itself reports as stopped at the
                            // free limit, never inferred here.
                            if ((uiState.forwardRecordingState as? ForwardRecordingUiState.Success)?.freeLimitReached == true) {
                                cc.machado.audioblackbox.ui.ProCard(state = proState, onPurchase = onPurchase)
                            }
                        }
                    }
                }
                SuccessNotice(
                    successNotice,
                    Modifier.align(Alignment.BottomCenter)
                        .padding(horizontal = SCREEN_GUTTER)
                        .padding(bottom = if (pinSave) 0.dp else SCREEN_GUTTER),
                )
            }
            if (pinSave) {
                SaveAndLiveControls(
                    uiState = uiState,
                    onSaveRecent = onSaveRecent,
                    onStartForwardRecording = onStartForwardRecording,
                    onStopForwardRecording = onStopForwardRecording,
                    showSave = true,
                    showLive = pinLive,
                    modifier = Modifier.padding(
                        start = SCREEN_GUTTER,
                        end = SCREEN_GUTTER,
                        top = 8.dp,
                        bottom = SCREEN_GUTTER,
                    ),
                )
            }
        }
    }
}

/**
 * Runs [scroll] once per new [outcome], without overriding manual scrolls later. The outcome stays
 * in the ViewModel until dismissed while this screen is disposed on a tab switch or rotation, so
 * the last one shown is saved: coming back to an old notice must not move the screen again.
 */
@Composable
private fun ScrollNewOutcomeIntoViewOnce(outcome: Any?, scroll: suspend () -> Unit) {
    var shown by rememberSaveable { mutableStateOf<Int?>(null) }
    LaunchedEffect(outcome) {
        val key = outcome?.toString()?.hashCode()
        if (key != shown) {
            shown = key
            if (key != null) scroll()
        }
    }
}

/**
 * Scrolls a newly-shown outcome notice into view: shows the whole notice (including its buttons)
 * when it fits in the viewport, or aligns its top edge with the top of the viewport when taller.
 */
private suspend fun ScrollState.scrollOutcomeIntoView(
    boundsProvider: () -> IntRange?,
    bottomPaddingPx: Int,
) {
    withFrameNanos {}
    val bounds = snapshotFlow {
        val b = boundsProvider() ?: return@snapshotFlow null
        val viewport = viewportSize
        if (viewport <= 0) return@snapshotFlow null
        if (b.last + bottomPaddingPx > viewport + maxValue + 2) return@snapshotFlow null
        b
    }.first { it != null }!!
    val target = minOf(
        bounds.first,
        (bounds.last + bottomPaddingPx - viewportSize).coerceAtLeast(0),
    ).coerceIn(0, maxValue)
    scrollTo(target)
}

private enum class DashboardPin { None, SaveOnly, SaveAndLive }

/** Padding between the panel's edge and its instruments, see EngineChassisCard. */
private val CHASSIS_PADDING = 16.dp

/** Room the header and instruments need, in every state, before the gauges can have dials. */
private val DIALS_MIN_HEIGHT = 370.dp

/** Larger text needs more height than [DIALS_MIN_HEIGHT] allows for. */
private const val DIALS_MAX_FONT_SCALE = 1.05f

private val PIN_SAVE_MIN_HEIGHT = 440.dp
private val PIN_BOTH_MIN_HEIGHT = 560.dp

/** Least space between the instruments; spare height widens it. */
private val INSTRUMENT_GAP = 6.dp

/**
 * Remembers that the REMOVE BEFORE FLIGHT tag has been off the panel at least once during this
 * composition of [EngineCard], which is what tells the tag apart from "the screen just opened"
 * (issue #284): a returning tag animates back on, a freshly-opened screen does not animate at all.
 *
 * Deliberately a plain holder rather than a `MutableState`: the flag is written in the frame where
 * the tag is *not* composed and read in a later frame where it is, so it never needs to invalidate
 * anything, and making it observable would only add a needless recomposition (and a write-during-
 * composition to a value read in the same pass).
 */
private class RbfTagReturn {
    var hasBeenAway: Boolean = false
}

/**
 * Where the mic-input-level (VU) rack sits inside [EngineCard]'s slot, in that slot's own pixels,
 * so [RbfTagOverlay] can lay the REMOVE BEFORE FLIGHT tag over it.
 *
 * Measured rather than hardcoded because the rack's position moves with font scale, locale and
 * width, and an overlay pinned to a guessed offset would drift off it. Both edges of the
 * subtraction move together when the dashboard scrolls, so [bounds] does not change during a
 * scroll and the overlay is not re-laid-out for one: the tag scrolls with the card because it is
 * inside the same scrolling Column, not because anything recomputes per frame.
 */
internal class RbfOverlaySlot {
    private var host: LayoutCoordinates? = null
    private var anchor: LayoutCoordinates? = null

    /** Null until both the slot and the rack have been positioned once. */
    var bounds: IntRect? by mutableStateOf(null)
        private set

    fun onHost(coordinates: LayoutCoordinates) {
        host = coordinates
        recompute()
    }

    fun onAnchor(coordinates: LayoutCoordinates) {
        anchor = coordinates
        recompute()
    }

    private fun recompute() {
        val host = host ?: return
        val anchor = anchor ?: return
        if (!host.isAttached || !anchor.isAttached) return
        val topLeft = host.localPositionOf(anchor, Offset.Zero).round()
        val next = IntRect(topLeft, anchor.size)
        if (next != bounds) bounds = next
    }
}

/**
 * Hosts the REMOVE BEFORE FLIGHT tag over the mic-input-level rack (issue #284, the owner's verdict
 * after testing the gesture on the device: *"poderia ficar por cima do 'mic input level' de modo
 * que o card abaixo não sofra resize, e a etiqueta sobreponha qualquer elemento da tela"*). In Idle
 * that anchor well sits directly under status and above MemoryWell so the tag is visible without
 * scrolling and drags over MemoryWell inside the scroll viewport.
 *
 * Two invariants, and how each is met:
 *
 * **Showing or hiding the tag moves and resizes nothing.** `Modifier.matchParentSize()` is
 * precisely the "do not take part in sizing this Box" contract: the surrounding Box is measured
 * from [EngineChassisCard] alone, and this overlay is then measured a second time against whatever
 * size that produced. So the card below cannot reflow when the tag appears or disappears -- not
 * because the tag happens to be shorter than the card, but because the tag's measurement is never
 * an input to anyone else's.
 *
 * **The tag draws above everything while dragged** (owner decision, 2026-12-26): the pinned Save
 * and Live buttons and the tab bar included. Those live outside this scroll viewport, which clips,
 * so no `zIndex` in here can reach over them. The tag is painted instead by the
 * [cc.machado.audioblackbox.ui.theme.LiftOverlayHost] in `AppScaffold` for as long as it is away
 * from its resting place. Only the painting moves: at rest the tag is ordinary content of this
 * slot, so `ScreenLayoutTest`'s "content stays clear of the bar" assertion is unaffected.
 *
 * The overlay is given the whole slot's size rather than a zero one so that the tag at rest is
 * inside its parent's bounds and is unambiguously hit-testable. Once a drag is under way the
 * pointer is held by `detectDragGestures` for the rest of the gesture, so the tag keeps following
 * the finger even where it has travelled outside every bound in sight.
 */
@Composable
private fun BoxScope.RbfTagOverlay(
    slot: RbfOverlaySlot,
    content: @Composable () -> Unit,
) {
    val bounds = slot.bounds
    Layout(content = content, modifier = Modifier.matchParentSize()) { measurables, constraints ->
        val width = bounds?.width ?: constraints.maxWidth
        // The tag covers the whole meter well. Only a minimum height: text at large font scales may
        // need more, and it is never cut.
        val placeable = measurables.first().measure(
            Constraints(minWidth = width, maxWidth = width, minHeight = bounds?.height ?: 0),
        )
        // Height is unbounded only when the card is asked for its minimum height, which the tag must
        // not influence: it is laid over the card, never part of its size.
        layout(constraints.maxWidth, if (constraints.hasBoundedHeight) constraints.maxHeight else 0) {
            // Before the first layout pass has positioned the rack there is nowhere honest to put
            // the tag, so it is measured but not placed for that one frame rather than flashing at
            // the slot's origin and jumping.
            if (bounds != null) {
                placeable.place(
                    x = bounds.left,
                    y = bounds.top + (bounds.height - placeable.height) / 2,
                )
            }
        }
    }
}

/**
 * The engine card's slot: the chassis card itself, plus the REMOVE BEFORE FLIGHT tag laid over its
 * mic-input-level rack.
 *
 * The tag used to be an item in the card's own Column, between the annunciator and the VU rack,
 * which meant showing or hiding it reflowed everything below it -- and, once it became draggable
 * (issue #284), that the card's `Surface` clipped it the moment it left the card. It is now an
 * overlay instead, on the owner's call after testing the gesture on the device. [RbfTagOverlay]
 * carries the whole argument for how that stays true.
 */
@Composable
private fun EngineCard(
    uiState: DashboardUiState,
    onToggleEngine: () -> Unit,
    gauges: DeviceGauges,
    gaugeLayout: GaugeLayout,
    saveFormat: SaveAudioFormat?,
    onOpenTelemetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tagReturn = remember { RbfTagReturn() }
    val rbfSlot = remember { RbfOverlaySlot() }

    Box(modifier = modifier.fillMaxWidth().onGloballyPositioned(rbfSlot::onHost)) {
        EngineChassisCard(
            uiState = uiState,
            onToggleEngine = onToggleEngine,
            rbfSlot = rbfSlot,
            gauges = gauges,
            gaugeLayout = gaugeLayout,
            saveFormat = saveFormat,
            onOpenTelemetry = onOpenTelemetry,
        )

        // Standby / "REMOVE BEFORE FLIGHT" ribbon tag.
        //
        // Pulling the tag off arms the recorder (issue #284) by calling the very same
        // onToggleEngine() the Switch calls -- two ways in, one destination, so the gesture can be
        // dropped at any time without leaving the screen without a way to start recording.
        //
        // Whether the tag is here at all, and whether a pull may arm, are both
        // RemoveBeforeFlightTagPolicy's to answer: they are the rule that keeps the gesture
        // one-way, and they are exhaustively tested over every CaptureStatus rather than defended
        // by reading (PR #320 review, `@rev` finding 4).
        if (RemoveBeforeFlightTagPolicy.isOnPanel(uiState.captureStatus, uiState.engineSwitch)) {
            RbfTagOverlay(rbfSlot) {
                RemoveBeforeFlightTag(
                    text = stringResource(R.string.dashboard_rbf_tag),
                    onRemove = onToggleEngine.takeIf {
                        RemoveBeforeFlightTagPolicy.mayArm(uiState.engineSwitch)
                    },
                    removeEnabled = uiState.engineSwitch.enabled,
                    removeActionLabel = stringResource(R.string.dashboard_rbf_remove_action),
                    playEntryAnimation = tagReturn.hasBeenAway,
                )
            }
        } else {
            // Recording: the tag is off the panel. Remember that, so that when the recorder is
            // switched off the tag is animated back on instead of blinking into existence.
            tagReturn.hasBeenAway = true
        }
    }
}

@Composable
private fun SaveOutcomeNotice(
    saveState: SaveUiState.Error,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
) {
    val title = stringResource(R.string.dashboard_save_error_title)
    val body = if (saveState.reason == ExportFailureReason.OPUS_UNAVAILABLE)
        stringResource(R.string.settings_format_opus_unavailable) else saveState.message
    val announcement = stringResource(R.string.dashboard_save_outcome_announcement, title, body)
    val context = LocalContext.current

    AvionicsCard(
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = announcement
            },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            AvionicsCardHeaderBar(
                label = stringResource(R.string.dashboard_card_save_outcome_label),
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = WarningRed,
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(RADIUS_SM),
                color = CockpitSlate,
                border = BorderStroke(1.dp, CockpitBorder),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.dashboard_error_telemetry_title),
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = FlightOrange,
                    )
                    Text(
                        text = stringResource(R.string.dashboard_error_telemetry_code, saveState.reason.name),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                    Text(
                        text = stringResource(
                            R.string.dashboard_error_telemetry_preset,
                            "${saveState.qualityPreset.name} (${saveState.qualityPreset.sampleRateHz} Hz)",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                    // Frozen at the moment of failure (saveState.*), not read live off uiState --
                    // see SaveUiState.Error's doc (issue #206, `@rev` finding on PR #207): capture
                    // keeps running after a save failure, so uiState.bufferedMillis/capacityMillis
                    // keep ticking for as long as this notice stays on screen.
                    val capacityMin = (saveState.capacityMillis / 60_000L).toInt()
                    val bufferedSec = "${saveState.bufferedMillis / 1000L}s"
                    Text(
                        text = stringResource(R.string.dashboard_error_telemetry_buffer, capacityMin, bufferedSec),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }

            val report = remember(saveState) {
                DiagnosticsReportHelper.buildSaveErrorReport(
                    reason = saveState.reason.name,
                    message = saveState.message,
                    preset = saveState.qualityPreset,
                    capacityMinutes = (saveState.capacityMillis / 60_000L).toInt(),
                    bufferedMillis = saveState.bufferedMillis,
                    timestampMillis = saveState.timestampMillis,
                )
            }
            val chooserTitle = stringResource(R.string.dashboard_error_share_chooser_title)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    shape = RoundedCornerShape(RADIUS_SM),
                    onClick = { DiagnosticsReportHelper.copyToClipboard(context, report) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(text = stringResource(R.string.dashboard_error_action_copy))
                }
                OutlinedButton(
                    shape = RoundedCornerShape(RADIUS_SM),
                    onClick = { DiagnosticsReportHelper.shareReport(context, report, chooserTitle) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(text = stringResource(R.string.dashboard_error_action_share))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(shape = RoundedCornerShape(RADIUS_SM), onClick = onDismiss, modifier = Modifier.weight(1f)) {
                    Text(text = stringResource(R.string.dashboard_save_notice_dismiss))
                }
                Button(shape = RoundedCornerShape(RADIUS_SM), onClick = onRetry, modifier = Modifier.weight(1f)) {
                    Text(text = stringResource(R.string.dashboard_error_action_retry))
                }
            }
        }
    }
}

@Composable
private fun ForwardOutcomeNotice(
    forwardState: ForwardRecordingUiState,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
) {
    val titleRes: Int
    val body: String
    when (forwardState) {
        is ForwardRecordingUiState.Success -> {
            titleRes = R.string.dashboard_forward_success_title
            if (!forwardState.freeLimitReached) return
            body = stringResource(R.string.pro_limit_saved, forwardState.displayName)
        }
        is ForwardRecordingUiState.Error -> {
            titleRes = R.string.dashboard_forward_error_title
            body = if (forwardState.reason == cc.machado.audioblackbox.export.ForwardRecordingFailureReason.OPUS_UNAVAILABLE)
                stringResource(R.string.settings_format_opus_unavailable) else forwardState.message
        }
        else -> return
    }
    val title = stringResource(titleRes)
    val announcement = stringResource(R.string.dashboard_forward_outcome_announcement, title, body)
    val context = LocalContext.current

    AvionicsCard(
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = announcement
            },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            AvionicsCardHeaderBar(
                label = stringResource(R.string.dashboard_card_forward_outcome_label),
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = when (forwardState) {
                    is ForwardRecordingUiState.Success -> AvionicsGreen
                    is ForwardRecordingUiState.Error -> WarningRed
                    else -> FlightOrange
                },
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (forwardState is ForwardRecordingUiState.Error) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(RADIUS_SM),
                    color = CockpitSlate,
                    border = BorderStroke(1.dp, CockpitBorder),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.dashboard_error_telemetry_title),
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = FlightOrange,
                        )
                        Text(
                            text = stringResource(R.string.dashboard_error_telemetry_code, forwardState.reason.name),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                        )
                        Text(
                            text = stringResource(
                                R.string.dashboard_error_telemetry_preset,
                                "${forwardState.qualityPreset.name} (${forwardState.qualityPreset.sampleRateHz} Hz)",
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }

                // Frozen at the moment of failure (forwardState.*), not read live off uiState --
                // see ForwardRecordingUiState.Error's doc (issue #206, `@rev` finding on PR #207).
                val report = remember(forwardState) {
                    DiagnosticsReportHelper.buildForwardErrorReport(
                        reason = forwardState.reason.name,
                        message = forwardState.message,
                        preset = forwardState.qualityPreset,
                        capacityMinutes = (forwardState.capacityMillis / 60_000L).toInt(),
                        timestampMillis = forwardState.timestampMillis,
                    )
                }
                val chooserTitle = stringResource(R.string.dashboard_error_share_chooser_title)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        shape = RoundedCornerShape(RADIUS_SM),
                        onClick = { DiagnosticsReportHelper.copyToClipboard(context, report) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(text = stringResource(R.string.dashboard_error_action_copy))
                    }
                    OutlinedButton(
                        shape = RoundedCornerShape(RADIUS_SM),
                        onClick = { DiagnosticsReportHelper.shareReport(context, report, chooserTitle) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(text = stringResource(R.string.dashboard_error_action_share))
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(shape = RoundedCornerShape(RADIUS_SM), onClick = onDismiss, modifier = Modifier.weight(1f)) {
                        Text(text = stringResource(R.string.dashboard_save_notice_dismiss))
                    }
                    Button(shape = RoundedCornerShape(RADIUS_SM), onClick = onRetry, modifier = Modifier.weight(1f)) {
                        Text(text = stringResource(R.string.dashboard_error_action_retry))
                    }
                }
            } else {
                OutlinedButton(shape = RoundedCornerShape(RADIUS_SM), onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                    Text(text = stringResource(R.string.dashboard_save_notice_dismiss))
                }
            }
        }
    }
}

/**
 * Durable error-list card (issue #346) -- rendered by [DashboardScreen] only when
 * [ErrorLogUiState.hasCrashOrErrorEntries] is `true` (see that property's doc for why an
 * [ErrorLogSeverity.AUDIT]-only log does not trigger this, and why -- issue #387 -- a
 * [ErrorLogSeverity.CRASH]-only log does). Tapping anywhere on the card opens [ErrorLogModal]. No
 * empty state exists for this card -- it simply is not composed when there is nothing to show, per
 * the acceptance criterion.
 *
 * [errorCount] and [crashCount] are reported and displayed separately (issue #387's acceptance
 * criterion 2): an app crash is never folded into "recording errors" wording or counted by
 * [ErrorLogUiState.errorCount], so the card never claims a recording failed when only a
 * [ErrorLogSeverity.CRASH] entry exists, and a mixed log states both counts rather than one
 * combined number.
 */
@Composable
private fun DurableErrorLogCard(
    errorCount: Int,
    crashCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasError = errorCount > 0
    val hasCrash = crashCount > 0
    val bodyRes = when {
        hasError && hasCrash -> R.string.dashboard_error_log_card_body_mixed
        hasCrash -> R.string.dashboard_error_log_card_body_crash_only
        else -> R.string.dashboard_error_log_card_body
    }
    val description = when {
        hasError && hasCrash -> stringResource(
            R.string.dashboard_error_log_card_content_description_mixed,
            errorCount,
            crashCount,
        )
        hasCrash -> stringResource(R.string.dashboard_error_log_card_content_description_crash_only, crashCount)
        else -> stringResource(R.string.dashboard_error_log_card_content_description, errorCount)
    }
    AvionicsCard(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .semantics {
                contentDescription = description
            },
    ) {
        AvionicsCardHeaderBar(
            label = stringResource(R.string.dashboard_card_error_log_label),
            tag = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (hasError) {
                        AvionicsTag(
                            text = errorCount.coerceAtMost(99).toString(),
                            color = WarningRed,
                            containerColor = WarningRedGlow,
                        )
                    }
                    if (hasCrash) {
                        AvionicsTag(
                            text = stringResource(
                                R.string.dashboard_error_log_card_crash_tag,
                                crashCount.coerceAtMost(99),
                            ),
                            color = WarningRed,
                            containerColor = WarningRedGlow,
                        )
                    }
                }
            },
        )
        Text(
            text = stringResource(bodyRes),
            style = MaterialTheme.typography.bodySmall,
            color = TextMuted,
        )
    }
}

/**
 * The paginated error-list modal (issue #346), built on [AvionicsModal] -- the first avionics
 * dialog/modal primitive in this design system, added by this issue (see [AvionicsModal]'s own
 * doc for why no earlier primitive covered this shape).
 *
 * Newest-first (that ordering already comes from [cc.machado.audioblackbox.export.readErrorLog]),
 * one page ([ErrorLogUiState.pageEntries]) rendered at a time via [LazyColumn] so an arbitrarily
 * long page still scrolls rather than overflowing the modal's own height cap. Actions share that
 * viewport so enlarged text cannot squeeze the list to zero height or clip the footer.
 */
@Composable
private fun ErrorLogModal(
    errorLogUiState: ErrorLogUiState,
    onDismiss: () -> Unit,
    onNextPage: () -> Unit,
    onPreviousPage: () -> Unit,
    onRequestClear: () -> Unit,
    onDismissClearConfirmation: () -> Unit,
    onConfirmClear: () -> Unit,
    onCopyPage: (List<ErrorLogEntry>) -> Unit,
) {
    AvionicsModal(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.dashboard_error_log_modal_title),
    ) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (errorLogUiState.entries.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.dashboard_error_log_modal_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextMuted,
                    )
                }
            } else {
                items(errorLogUiState.pageEntries) { entry -> ErrorLogEntryRow(entry) }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(
                                R.string.dashboard_error_log_page_indicator,
                                errorLogUiState.page + 1,
                                errorLogUiState.pageCount,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = TextMuted,
                        )
                        OutlinedButton(
                            shape = RoundedCornerShape(RADIUS_SM),
                            onClick = onPreviousPage,
                            enabled = errorLogUiState.page > 0,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) { Text(stringResource(R.string.dashboard_error_log_page_previous)) }
                        OutlinedButton(
                            shape = RoundedCornerShape(RADIUS_SM),
                            onClick = onNextPage,
                            enabled = errorLogUiState.page < errorLogUiState.pageCount - 1,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) { Text(stringResource(R.string.dashboard_error_log_page_next)) }
                    }
                }
            }
            item {
                OutlinedButton(
                    shape = RoundedCornerShape(RADIUS_SM),
                    onClick = { onCopyPage(errorLogUiState.pageEntries) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    enabled = errorLogUiState.pageEntries.isNotEmpty(),
                ) { Text(stringResource(R.string.dashboard_error_action_copy)) }
            }
            item {
                OutlinedButton(
                    shape = RoundedCornerShape(RADIUS_SM),
                    onClick = onRequestClear,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    enabled = errorLogUiState.entries.isNotEmpty(),
                ) { Text(stringResource(R.string.dashboard_error_log_clear)) }
            }
            if (errorLogUiState.isClearConfirmVisible) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(RADIUS_SM),
                        color = CockpitSlate,
                        border = BorderStroke(1.dp, WarningRed.copy(alpha = 0.5f)),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.dashboard_error_log_clear_confirm_body),
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextStencil,
                            )
                            OutlinedButton(
                                shape = RoundedCornerShape(RADIUS_SM),
                                onClick = onDismissClearConfirmation,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            ) { Text(stringResource(R.string.dashboard_error_log_clear_cancel)) }
                            OutlinedButton(
                                shape = RoundedCornerShape(RADIUS_SM),
                                onClick = onConfirmClear,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            ) { Text(stringResource(R.string.dashboard_error_log_clear_confirm), color = WarningRed) }
                        }
                    }
                }
            }
            item {
                OutlinedButton(
                    shape = RoundedCornerShape(RADIUS_SM),
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.dashboard_save_notice_dismiss)) }
            }
        }
    }
}

@Composable
private fun ErrorLogEntryRow(entry: ErrorLogEntry) {
    // Issue #371: CRASH is rendered like ERROR (both are worth the owner's attention), AUDIT alone
    // stays the quieter color -- this is presentation only and does not affect
    // `ErrorLogUiState.hasVisibleErrors` (counts ERROR alone -- "did a recording fail") nor
    // `ErrorLogUiState.hasCrashOrErrorEntries` (issue #387; counts ERROR or CRASH -- "does the card
    // have anything to show"), see `ErrorLogSeverity`'s doc.
    val severityColor = if (entry.severity == ErrorLogSeverity.AUDIT) TelemetryCyan else WarningRed
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(RADIUS_SM),
        color = CockpitSlate,
        border = BorderStroke(1.dp, CockpitBorder),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = formatErrorLogTimestamp(entry.timestampMillis),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = TextMuted,
                )
                Text(
                    text = entry.severity.name,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = severityColor,
                )
            }
            Text(
                text = "${entry.component} · ${entry.reason}",
                style = MaterialTheme.typography.labelMedium,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = TextStencil,
            )
            Text(
                text = entry.message,
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
            )
        }
    }
}

// ---- Previews ----

private fun previewState(
    status: CaptureStatus,
    bufferedMillis: Long = 0L,
    capacityMinutes: Int = 30,
    saveState: SaveUiState = SaveUiState.Idle,
    forwardRecordingState: ForwardRecordingUiState = ForwardRecordingUiState.Idle,
    enginePending: Boolean = false,
): DashboardUiState = DashboardViewModel.mapUiState(
    captureState = when (status) {
        is CaptureStatus.Idle -> CaptureState.Idle
        is CaptureStatus.Recording -> CaptureState.Recording
        is CaptureStatus.Paused -> CaptureState.Paused
        is CaptureStatus.Recovering -> CaptureState.Recovering
        is CaptureStatus.Error -> CaptureState.Error(status.reason, status.message)
    },
    bufferedMillis = bufferedMillis,
    capacityMinutes = capacityMinutes,
    saveState = saveState,
    forwardRecordingState = forwardRecordingState,
    enginePending = enginePending,
)

@Preview(showBackground = true, name = "Idle")
@Composable
private fun DashboardScreenIdlePreview() {
    AudioBlackboxTheme {
        DashboardScreen(previewState(CaptureStatus.Idle), {}, {}, {}, {}, {}, {})
    }
}

@Preview(showBackground = true, name = "Recording")
@Composable
private fun DashboardScreenRecordingPreview() {
    AudioBlackboxTheme {
        DashboardScreen(previewState(CaptureStatus.Recording, bufferedMillis = 12 * 60_000L + 34_000L), {}, {}, {}, {}, {}, {})
    }
}

@Preview(showBackground = true, name = "Paused")
@Composable
private fun DashboardScreenPausedPreview() {
    AudioBlackboxTheme {
        DashboardScreen(previewState(CaptureStatus.Paused, bufferedMillis = 8 * 60_000L), {}, {}, {}, {}, {}, {})
    }
}

@Preview(showBackground = true, name = "Error - AudioRecord init failed")
@Composable
private fun DashboardScreenErrorPreview() {
    AudioBlackboxTheme {
        DashboardScreen(
            previewState(
                CaptureStatus.Error(CaptureErrorReason.AUDIO_RECORD_INIT_FAILED, "AudioRecord.state = 0"),
            ),
            {}, {}, {}, {}, {}, {},
        )
    }
}

@Preview(showBackground = true, name = "Error - Buffer allocation failed")
@Composable
private fun DashboardScreenErrorBufferAllocationPreview() {
    AudioBlackboxTheme {
        DashboardScreen(
            previewState(
                CaptureStatus.Error(
                    CaptureErrorReason.BUFFER_ALLOCATION_FAILED,
                    "Failed to allocate 57600000-byte ring buffer: OutOfMemoryError",
                ),
            ),
            {}, {}, {}, {}, {}, {},
        )
    }
}

@Preview(showBackground = true, name = "Engine switch starting (pending)")
@Composable
private fun DashboardScreenEngineStartingPreview() {
    AudioBlackboxTheme {
        DashboardScreen(previewState(CaptureStatus.Idle, enginePending = true), {}, {}, {}, {}, {}, {})
    }
}

@Preview(showBackground = true, name = "Engine switch stopping (pending)")
@Composable
private fun DashboardScreenEngineStoppingPreview() {
    AudioBlackboxTheme {
        DashboardScreen(
            previewState(CaptureStatus.Recording, bufferedMillis = 5 * 60_000L, enginePending = true),
            {}, {}, {}, {}, {}, {},
        )
    }
}

@Preview(showBackground = true, name = "Buffer full")
@Composable
private fun DashboardScreenBufferFullPreview() {
    AudioBlackboxTheme {
        DashboardScreen(
            previewState(CaptureStatus.Recording, bufferedMillis = 30 * 60_000L),
            {}, {}, {}, {}, {}, {},
        )
    }
}

@Preview(showBackground = true, name = "Forward recording active")
@Composable
private fun DashboardScreenForwardRecordingPreview() {
    AudioBlackboxTheme {
        DashboardScreen(
            previewState(
                CaptureStatus.Recording,
                bufferedMillis = 15 * 60_000L,
                forwardRecordingState = ForwardRecordingUiState.Recording(
                    displayName = "blackbox_2026-08-25_14-30-00_forward.m4a",
                    elapsedMillis = 74_000L,
                ),
            ),
            {}, {}, {}, {}, {}, {},
        )
    }
}

@Preview(showBackground = true, name = "Save exporting")
@Composable
private fun DashboardScreenSaveExportingPreview() {
    AudioBlackboxTheme {
        DashboardScreen(
            previewState(
                CaptureStatus.Recording,
                bufferedMillis = 30 * 60_000L,
                saveState = SaveUiState.Exporting,
            ),
            {}, {}, {}, {}, {}, {},
        )
    }
}

@Preview(showBackground = true, name = "Save success")
@Composable
private fun DashboardScreenSaveSuccessPreview() {
    AudioBlackboxTheme {
        DashboardScreen(
            previewState(
                CaptureStatus.Recording,
                bufferedMillis = 30 * 60_000L,
                saveState = SaveUiState.Success("blackbox_2026-08-21_10-15-00_30min.m4a"),
            ),
            {}, {}, {}, {}, {}, {},
        )
    }
}

@Preview(showBackground = true, name = "Save error")
@Composable
private fun DashboardScreenSaveErrorPreview() {
    AudioBlackboxTheme {
        DashboardScreen(
            previewState(
                CaptureStatus.Recording,
                bufferedMillis = 30 * 60_000L,
                saveState = SaveUiState.Error(
                    reason = ExportFailureReason.SINK_OPEN_FAILED,
                    message = "MediaStore insert rejected",
                    timestampMillis = 1_755_000_000_000L,
                    bufferedMillis = 30 * 60_000L,
                    capacityMillis = 30 * 60_000L,
                    qualityPreset = QualityPreset.DEFAULT,
                ),
            ),
            {}, {}, {}, {}, {}, {},
        )
    }
}

/** Issue #443: the live card starts showing remaining free time inside this final window. */
const val FREE_CAP_WARNING_MILLIS = 10 * 60 * 1000L

/** Test tag for the continuous recording engine switch control. */
const val ENGINE_SWITCH_TEST_TAG = "dashboard_engine_switch"

/** Test tag for the "Save recent audio" primary CTA button. */
const val SAVE_BUTTON_TEST_TAG = "dashboard_save_button"

/** Test tag for the start continuous recording button. */
const val FORWARD_START_BUTTON_TEST_TAG = "dashboard_forward_start_button"

/** Test tag for the stop continuous recording button. */
const val FORWARD_STOP_BUTTON_TEST_TAG = "dashboard_forward_stop_button"

/** Parses start timestamp from standard filename format: blackbox_yyyy-MM-dd_HH-mm-ss_... */
fun parseTimestampFromFilename(filename: String): Long? {
    return try {
        val parts = filename.removePrefix("blackbox_").split("_")
        if (parts.size >= 2) {
            val datePart = parts[0]
            val timePart = parts[1]
            val format = java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", java.util.Locale.US)
            format.parse("${datePart}_${timePart}")?.time
        } else null
    } catch (_: Exception) {
        null
    }
}

