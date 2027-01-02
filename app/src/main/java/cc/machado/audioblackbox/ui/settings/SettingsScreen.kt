package cc.machado.audioblackbox.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import cc.machado.audioblackbox.BuildConfig
import cc.machado.audioblackbox.R
import cc.machado.audioblackbox.settings.ClampNotice
import cc.machado.audioblackbox.ui.theme.InstrumentWell
import cc.machado.audioblackbox.ui.theme.AvionicsConfirmation
import androidx.compose.foundation.layout.heightIn
import cc.machado.audioblackbox.ui.ScreenHeader
import cc.machado.audioblackbox.ui.specLabelRes
import cc.machado.audioblackbox.ui.theme.AudioBlackboxTheme
import cc.machado.audioblackbox.ui.theme.AvionicsCard
import cc.machado.audioblackbox.ui.theme.AvionicsCardHeaderBar
import cc.machado.audioblackbox.ui.theme.AvionicsGreen
import cc.machado.audioblackbox.ui.theme.AvionicsTag
import cc.machado.audioblackbox.ui.theme.CautionAmber
import cc.machado.audioblackbox.ui.theme.CockpitBorder
import cc.machado.audioblackbox.ui.theme.FlightOrange
import cc.machado.audioblackbox.ui.theme.FlightOrangeContainer
import cc.machado.audioblackbox.ui.theme.RADIUS_SM
import cc.machado.audioblackbox.ui.theme.SCREEN_GUTTER
import cc.machado.audioblackbox.ui.theme.SECTION_SPACING
import cc.machado.audioblackbox.ui.theme.TextDim
import cc.machado.audioblackbox.ui.theme.TextMuted
import cc.machado.audioblackbox.ui.theme.WarningRed
import androidx.compose.foundation.clickable
import cc.machado.audioblackbox.audio.QualityPreset
import cc.machado.audioblackbox.audio.CaptureState
import cc.machado.audioblackbox.ui.theme.AvionicsGreenDim
import cc.machado.audioblackbox.ui.theme.AvionicsKeySwitch
import cc.machado.audioblackbox.ui.theme.CockpitPanelRaised
import cc.machado.audioblackbox.measurement.MemoryMeasurementController
import cc.machado.audioblackbox.measurement.MemoryMeasurementRunner
import cc.machado.audioblackbox.service.RecorderService
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import cc.machado.audioblackbox.settings.SaveAudioFormat
import cc.machado.audioblackbox.settings.SaveAudioFormatPreferences
import kotlinx.coroutines.flow.catch
import androidx.compose.runtime.DisposableEffect
import cc.machado.audioblackbox.audio.AudioInputState
import cc.machado.audioblackbox.audio.AudioInputMonitorOwner
import kotlinx.coroutines.flow.StateFlow
import cc.machado.audioblackbox.notice.AppNotices
import cc.machado.audioblackbox.notice.NoticeEntry
import cc.machado.audioblackbox.notice.NoticeType
import cc.machado.audioblackbox.ui.AvionicsNoticesCard
import cc.machado.audioblackbox.ui.dashboard.DashboardViewModel
import cc.machado.audioblackbox.ui.dashboard.ErrorLogModal
import cc.machado.audioblackbox.ui.dashboard.formatErrorLogPageForClipboard
import cc.machado.audioblackbox.ui.dashboard.DiagnosticsReportHelper
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow

/** Test tag on the "Support the project" row (issue #444). */
const val SETTINGS_SUPPORT_ROW_TEST_TAG = "settings_support_row"

private fun String.keepUnitTogether(): String = replace(" kHz", "\u00a0kHz")
    .replace(" min", "\u00a0min")
    .replace(" Min.", "\u00a0Min.")
    .replace(" MiB", "\u00a0MiB")
    .replace(" MB", "\u00a0MB")
    .replace(" Hz", "\u00a0Hz")

/**
 * Hosts [SettingsViewModel] and renders [SettingsScreen] against its live state -- same
 * Route/Screen seam as [cc.machado.audioblackbox.ui.dashboard.DashboardRoute], so every visual
 * state is a plain, previewable function of a [SettingsUiState] value.
 *
 * Does not host its own [androidx.compose.material3.Scaffold] (issue #73): like
 * [cc.machado.audioblackbox.ui.dashboard.DashboardRoute], this is one of two destinations switched
 * by the floating bottom bar in [cc.machado.audioblackbox.ui.MainActivity]. That single outer
 * `Scaffold`'s `innerPadding` (system-bar insets plus the floating bar's own real, measured height
 * via its `bottomBar` slot) is applied once, above this screen -- see
 * [cc.machado.audioblackbox.ui.dashboard.DashboardRoute]'s doc and
 * [cc.machado.audioblackbox.ui.FloatingBottomBar]'s class doc for why this screen does not take its
 * own `contentPadding` parameter for that.
 */
internal fun formatRefusalNeedsInlineError(applied: Boolean,
    noticesBefore: Map<NoticeType, Long>, noticesAfter: Map<NoticeType, Long>): Boolean =
    !applied && noticesBefore == noticesAfter

@Composable
fun SettingsRoute(
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory),
    dashboardViewModel: DashboardViewModel? = null,
    isSelected: Boolean = true,
    scrollToTopToken: Int = 0,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val runningLiveFormat by viewModel.runningLiveFormat.collectAsStateWithLifecycle()
    val (proState, onPurchase) = cc.machado.audioblackbox.ui.rememberProPurchase()
    val context = androidx.compose.ui.platform.LocalContext.current
    val noticeCenter = androidx.compose.runtime.remember(context) { AppNotices.initialize(context) }
    val notices by noticeCenter.state.collectAsStateWithLifecycle()
    val errorLogFlow = androidx.compose.runtime.remember(dashboardViewModel) {
        dashboardViewModel?.errorLogUiState ?: kotlinx.coroutines.flow.MutableStateFlow(
            cc.machado.audioblackbox.ui.dashboard.ErrorLogUiState())
    }
    val errorLogUiState by errorLogFlow.collectAsStateWithLifecycle()
    val captureState by RecorderService.captureState.collectAsStateWithLifecycle()
    val retrySaveState = dashboardViewModel?.uiState?.collectAsStateWithLifecycle()?.value
    val automaticEnabled by RecorderService.automaticMemoryEnabled.collectAsStateWithLifecycle()
    val automaticCutWarning by RecorderService.automaticCutWarning.collectAsStateWithLifecycle()
    val memoryNotice by RecorderService.memoryNotice.collectAsStateWithLifecycle()
    val automaticHistory by RecorderService.automaticCapacityHistory.collectAsStateWithLifecycle()
    val effectiveCapacity by RecorderService.effectiveCapacityMinutesFlow.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val inputMonitor = if (BuildConfig.IS_TEST_VERSION) rememberStartedResource(
        lifecycle = lifecycle, key = context,
        acquire = { AudioInputMonitorOwner.acquire(context) },
        release = AudioInputMonitorOwner::release,
    ) else null
    val inputState = if (inputMonitor != null) {
        val state by inputMonitor.registry.state.collectAsStateWithLifecycle()
        state
    } else AudioInputState()
    val inputReturnedToDevice = if (BuildConfig.IS_TEST_VERSION) {
        val returned by RecorderService.inputReturnedToDevice.collectAsStateWithLifecycle()
        returned
    } else false
    LaunchedEffect(context) {
        if (BuildConfig.IS_TEST_VERSION) RecorderService.loadAutomaticMemoryPreference(context)
    }
    val measurementState by MemoryMeasurementController.state.collectAsStateWithLifecycle()
    var measurementSnapshot by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<MemoryMeasurementRunner.Snapshot?>(null) }
    var requestedLongRun by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<Boolean?>(null) }
    LaunchedEffect(BuildConfig.IS_TEST_VERSION, lifecycle) {
        if (BuildConfig.IS_TEST_VERSION) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                MemoryMeasurementController.refresh(context)
                while (true) {
                    measurementSnapshot = withContext(Dispatchers.IO) { MemoryMeasurementController.snapshot(context) }
                    withContext(Dispatchers.IO) { RecorderService.refreshAutomaticCapacityHistory(context) }
                    delay(5_000)
                }
            }
        }
    }
    val coroutineScope = androidx.compose.runtime.rememberCoroutineScope()
    val formatPreferences = androidx.compose.runtime.remember(context) { SaveAudioFormatPreferences(context) }
    var formatError by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val formatFlow = androidx.compose.runtime.remember(formatPreferences) {
        formatPreferences.format.catch { formatError = true }
    }
    val saveFormat by formatFlow.collectAsStateWithLifecycle(initialValue = null)
    val opusAvailable by androidx.compose.runtime.produceState<Boolean?>(null, uiState.selectedPreset) {
        value = null
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            cc.machado.audioblackbox.export.OpusEncoding.available(
                cc.machado.audioblackbox.audio.AudioConfig(
                    sampleRateHz = uiState.selectedPreset.sampleRateHz,
                    channelCount = uiState.selectedPreset.channelCount,
                ),
            )
        }
    }
    // Issue #388 / PR #390 `@rev` finding 1: guards against a double-tap launching two concurrent
    // exports (each doing its own ~12 MB-worst-case read+redact+write) while one is already
    // in flight -- the button itself is disabled via this same flag (see DiagnosticsSection).
    var isExportingDiagnosticLog by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(false)
    }
    SettingsScreen(
        uiState = uiState,
        notices = notices.entries,
        noticesSelected = isSelected,
        scrollToTopToken = scrollToTopToken,
        onNoticesVisible = noticeCenter::markCardVisible,
        onAcknowledgeNotice = noticeCenter::acknowledge,
        onViewNoticeLog = { dashboardViewModel?.openErrorLog() },
        onRetryNoticeSave = { dashboardViewModel?.retrySaveFromNotice() },
        canRetryNoticeSave = retrySaveState?.let {
            cc.machado.audioblackbox.ui.dashboard.canRetrySaveFromNotice(
                captureState, it.bufferedMillis)
        } == true,
        onRetryNoticeLive = { dashboardViewModel?.startForwardRecording() },
        saveAudioFormat = saveFormat,
        runningLiveFormat = runningLiveFormat,
        opusAvailable = opusAvailable,
        formatError = formatError,
        memoryNotice = if (BuildConfig.IS_TEST_VERSION) memoryNotice else
            cc.machado.audioblackbox.service.MemorySwitchNotice.NONE,
        onSelectSaveAudioFormat = { selected ->
            coroutineScope.launch {
                try {
                    if (cc.machado.audioblackbox.BuildConfig.IS_TEST_VERSION &&
                        cc.machado.audioblackbox.service.RecorderService.engine.isRunning()) {
                        val before = noticeCenter.state.value.entries.filter {
                            it.type == NoticeType.SWITCH_FAILED || it.type == NoticeType.PARTIAL_FILE
                        }.associate { it.type to it.atMillis }
                        val applied = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                            cc.machado.audioblackbox.service.RecorderService.switchMemoryFormat(selected)
                        }
                        val after = noticeCenter.state.value.entries.filter {
                            it.type == NoticeType.SWITCH_FAILED || it.type == NoticeType.PARTIAL_FILE
                        }.associate { it.type to it.atMillis }
                        formatError = formatRefusalNeedsInlineError(applied, before, after)
                    } else {
                        formatPreferences.set(selected)
                        formatError = false
                    }
                } catch (e: java.io.IOException) { formatError = true }
            }
        },
        proState = proState,
        onPurchase = onPurchase,
        onSelectQualityPreset = viewModel::selectQualityPreset,
        onDecrement = viewModel::decrementPending,
        onIncrement = viewModel::incrementPending,
        onAcknowledgeClampNotice = viewModel::acknowledgeClampNotice,
        onDismissResizeError = viewModel::dismissResizeError,
        onExportDiagnosticLog = {
            if (!isExportingDiagnosticLog) {
                isExportingDiagnosticLog = true
                coroutineScope.launch {
                    try {
                        cc.machado.audioblackbox.export.exportFullDiagnosticLog(
                            context = context,
                            preset = uiState.selectedPreset,
                            retentionMinutes = uiState.retentionStepper.committedMinutes,
                        )
                    } finally {
                        isExportingDiagnosticLog = false
                    }
                }
            }
        },
        isExportingDiagnosticLog = isExportingDiagnosticLog,
        // Issue #444: the Route owns the Intent; the Screen only reports the tap.
        onSupportClick = { launchSupportLink(context) },
        showMeasurement = BuildConfig.IS_TEST_VERSION,
        showAutomaticMemory = BuildConfig.IS_TEST_VERSION,
        automaticMemoryEnabled = automaticEnabled,
        automaticMemoryEditable = captureState !is CaptureState.Recording &&
            captureState !is CaptureState.Paused && captureState !is CaptureState.Recovering &&
            memoryNotice != cc.machado.audioblackbox.service.MemorySwitchNotice.SAVING,
        automaticCapacityMinutes = effectiveCapacity,
        automaticHistory = automaticHistory,
        automaticCutWarning = automaticCutWarning,
        automaticMemoryActive = captureState is CaptureState.Recording ||
            captureState is CaptureState.Paused || captureState is CaptureState.Recovering,
        onAutomaticMemoryChange = { RecorderService.setAutomaticMemoryEnabled(context, it) },
        measurementSnapshot = measurementSnapshot,
        measurementState = measurementState,
        isRecordingForMeasurement = captureState is CaptureState.Recording,
        onStartShortMeasurement = { requestedLongRun = false },
        onStartLongMeasurement = { requestedLongRun = true },
        onCancelMeasurement = MemoryMeasurementController::cancel,
        showAudioInput = shouldShowAudioInputCard(
            isTestVersion = BuildConfig.IS_TEST_VERSION,
            state = inputState,
            recovering = captureState is CaptureState.Recovering,
        ),
        audioInputState = inputState,
        audioInputLevelFlow = if (BuildConfig.IS_TEST_VERSION) RecorderService.inputLevel else null,
        audioInputRecording = captureState is CaptureState.Recording,
        audioInputPaused = captureState is CaptureState.Paused,
        audioInputNoMicrophone = captureState is CaptureState.Recovering,
        audioInputReturnedToDevice = inputReturnedToDevice || inputState.routeFallbackNotice,
        onSelectAudioInput = { type ->
            if (BuildConfig.IS_TEST_VERSION) inputMonitor?.selectInputType(type)
        },
        modifier = modifier,
    )
    if (errorLogUiState.isModalOpen && dashboardViewModel != null) {
        ErrorLogModal(
            errorLogUiState = errorLogUiState,
            onDismiss = dashboardViewModel::dismissErrorLog,
            onNextPage = dashboardViewModel::nextErrorLogPage,
            onPreviousPage = dashboardViewModel::previousErrorLogPage,
            onRequestClear = dashboardViewModel::requestClearErrorLog,
            onDismissClearConfirmation = dashboardViewModel::dismissClearErrorLogConfirmation,
            onConfirmClear = dashboardViewModel::confirmClearErrorLog,
            onCopyPage = { entries -> DiagnosticsReportHelper.copyToClipboard(context,
                formatErrorLogPageForClipboard(entries)) },
        )
    }
    requestedLongRun?.let { longRun ->
        AvionicsConfirmation(
            onDismissRequest = { requestedLongRun = null },
            title = stringResource(R.string.memory_confirm_title),
            titleColor = CautionAmber,
            message = stringResource(R.string.memory_warning),
            confirmLabel = stringResource(R.string.memory_confirm_action),
            onConfirm = {
                MemoryMeasurementController.start(context, longRun)
                requestedLongRun = null
            },
        )
    }
}

@Composable
fun SettingsScreen(
    uiState: SettingsUiState,
    onSelectQualityPreset: (QualityPreset) -> Unit,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
    onAcknowledgeClampNotice: () -> Unit,
    onDismissResizeError: () -> Unit = {},
    onExportDiagnosticLog: () -> Unit = {},
    isExportingDiagnosticLog: Boolean = false,
    modifier: Modifier = Modifier,
    versionName: String = BuildConfig.VERSION_NAME,
    saveAudioFormat: SaveAudioFormat? = SaveAudioFormat.AAC,
    opusAvailable: Boolean? = null,
    formatError: Boolean = false,
    memoryNotice: cc.machado.audioblackbox.service.MemorySwitchNotice =
        cc.machado.audioblackbox.service.MemorySwitchNotice.NONE,
    runningLiveFormat: SaveAudioFormat? = null,
    onSelectSaveAudioFormat: (SaveAudioFormat) -> Unit = {},
    proState: cc.machado.audioblackbox.ui.ProCardState = cc.machado.audioblackbox.ui.ProCardState(),
    onPurchase: () -> Unit = {},
    onSupportClick: () -> Unit = {},
    showMeasurement: Boolean = false,
    showAutomaticMemory: Boolean = false,
    automaticMemoryEnabled: Boolean = false,
    automaticMemoryEditable: Boolean = true,
    automaticCapacityMinutes: Int = 5,
    automaticHistory: Pair<Int, Int>? = null,
    automaticCutWarning: Boolean = false,
    automaticMemoryActive: Boolean = false,
    onAutomaticMemoryChange: (Boolean) -> Unit = {},
    measurementSnapshot: MemoryMeasurementRunner.Snapshot? = null,
    measurementState: MemoryMeasurementController.State = MemoryMeasurementController.State(),
    isRecordingForMeasurement: Boolean = false,
    onStartShortMeasurement: () -> Unit = {},
    onStartLongMeasurement: () -> Unit = {},
    onCancelMeasurement: () -> Unit = {},
    showAudioInput: Boolean = false,
    audioInputState: AudioInputState = AudioInputState(),
    audioInputLevel: Float = 0f,
    audioInputLevelFlow: StateFlow<Float>? = null,
    audioInputRecording: Boolean = false,
    audioInputPaused: Boolean = false,
    notices: List<NoticeEntry> = emptyList(),
    noticesSelected: Boolean = true,
    scrollToTopToken: Int = 0,
    onNoticesVisible: () -> Unit = {},
    onAcknowledgeNotice: (NoticeType) -> Unit = {},
    onViewNoticeLog: () -> Unit = {},
    onRetryNoticeSave: () -> Unit = {},
    canRetryNoticeSave: Boolean = false,
    onRetryNoticeLive: () -> Unit = {},
    audioInputNoMicrophone: Boolean = false,
    audioInputReturnedToDevice: Boolean = false,
    onSelectAudioInput: (Int?) -> Unit = {},
) {
    val editingEnabled = memoryNotice !=
        cc.machado.audioblackbox.service.MemorySwitchNotice.SAVING
    val scrollState = rememberScrollState()
    var handledTopToken by androidx.compose.runtime.saveable.rememberSaveable {
        androidx.compose.runtime.mutableIntStateOf(0)
    }
    LaunchedEffect(scrollToTopToken) {
        if (scrollToTopToken != 0 && scrollToTopToken != handledTopToken) {
            scrollState.scrollTo(0)
            handledTopToken = scrollToTopToken
        }
    }
    var noticesViewport by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf<androidx.compose.ui.geometry.Rect?>(null)
    }
    var noticesCardBounds by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf<androidx.compose.ui.geometry.Rect?>(null)
    }
    val noticesCardVisible = noticesCardBounds?.let { card -> noticesViewport?.let { viewport ->
        card.bottom > viewport.top && card.top < viewport.bottom
    } } == true
    LaunchedEffect(noticesSelected, noticesCardVisible, notices) {
        if (noticesSelected && noticesCardVisible && notices.isNotEmpty()) onNoticesVisible()
    }
    Column(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { noticesViewport = it.boundsInWindow() }
            .verticalScroll(scrollState)
            .padding(SCREEN_GUTTER),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(SECTION_SPACING),
    ) {
        SettingsHeader()
        if (notices.isNotEmpty()) AvionicsNoticesCard(
            entries = notices,
            onAcknowledge = onAcknowledgeNotice,
            onViewLog = onViewNoticeLog,
            onRetrySave = onRetryNoticeSave,
            canRetrySave = canRetryNoticeSave,
            onRetryLive = onRetryNoticeLive,
            modifier = Modifier.onGloballyPositioned { coords ->
                noticesCardBounds = coords.boundsInWindow()
            },
        )
        cc.machado.audioblackbox.ui.ProCard(proState, onPurchase)
        QualityPresetSection(
            presets = uiState.qualityPresets,
            onSelectQualityPreset = onSelectQualityPreset,
            editingEnabled = editingEnabled,
        )
        RetentionStepperSection(
            stepper = uiState.retentionStepper,
            limit = uiState.retentionLimit,
            showAutomaticMemory = showAutomaticMemory,
            automaticEnabled = showAutomaticMemory && automaticMemoryEnabled,
            automaticEditable = automaticMemoryEditable && editingEnabled,
            automaticActive = automaticMemoryActive,
            capacityMinutes = automaticCapacityMinutes,
            history = automaticHistory,
            cutWarning = automaticCutWarning,
            onAutomaticChange = onAutomaticMemoryChange,
            onDecrement = onDecrement,
            onIncrement = onIncrement,
            editingEnabled = editingEnabled,
        )
        SaveAudioFormatSection(saveAudioFormat, opusAvailable, formatError, runningLiveFormat,
            memoryNotice, editingEnabled, onSelectSaveAudioFormat)
        if (showAudioInput) AudioInputSection(
            state = audioInputState,
            level = audioInputLevel,
            levelFlow = audioInputLevelFlow,
            recording = audioInputRecording,
            paused = audioInputPaused,
            noMicrophone = audioInputNoMicrophone,
            returnedToDevice = audioInputReturnedToDevice,
            onSelectInput = onSelectAudioInput,
        )
        AudioSpecsSection(selectedPreset = uiState.selectedPreset, saveAudioFormat = saveAudioFormat)
        ConsumptionTelemetrySection(telemetry = uiState.telemetry)
        if (showMeasurement) MemoryMeasurementSection(
            snapshot = measurementSnapshot,
            state = measurementState,
            isRecording = isRecordingForMeasurement,
            onStartShort = onStartShortMeasurement,
            onStartLong = onStartLongMeasurement,
            onCancel = onCancelMeasurement,
        )
        DiagnosticsSection(
            onExportDiagnosticLog = onExportDiagnosticLog,
            isExporting = isExportingDiagnosticLog,
        )
        PrivacySection(versionName = versionName, onSupportClick = onSupportClick)
    }
    uiState.clampNotice?.let { notice ->
        ClampNoticeDialog(notice = notice, onAcknowledge = onAcknowledgeClampNotice)
    }
    uiState.resizeError?.let { errorInfo ->
        ResizeErrorDialog(errorInfo = errorInfo, onAcknowledge = onDismissResizeError)
    }
}

/** Limit notice text, rendered inside the ceiling's live-region node; absent text adds no space. */
@Composable
private fun RetentionLimitNotice(limit: ClampNotice?) {
    limit?.let {
        Text(
            text = stringResource(R.string.settings_retention_clamp_notice_body, it.previousMinutes, it.newMinutes),
            style = MaterialTheme.typography.bodySmall,
            color = CautionAmber,
        )
    }
}

@Composable
private fun RetentionManualNotes(stepper: RetentionStepperUiState, limit: ClampNotice?) {
    Column(
        modifier = Modifier.testTag("retention_limit_notice")
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = stringResource(R.string.settings_retention_ceiling, stepper.maxSelectableMinutes)
                .keepUnitTogether(),
            style = MaterialTheme.typography.bodySmall,
            color = TextMuted,
        )
        RetentionLimitNotice(limit)
    }
    if (stepper.isDirty) {
        Text(
            text = stringResource(R.string.settings_retention_pending, stepper.committedMinutes)
                .keepUnitTogether(),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Composable
private fun SettingsHeader() {
    ScreenHeader(
        title = stringResource(R.string.settings_title),
        subtitle = stringResource(R.string.settings_subtitle),
    )
}

/** The retention-window stepper (issue #73) -- how many minutes of audio the ring buffer is
 * *configured* to hold. Superseded the dashboard's fixed-chip selector (#45/#57): a `-`/`+` pair
 * in [AudioConfig.RETENTION_WINDOW_STEP_MINUTES][cc.machado.audioblackbox.audio.AudioConfig.RETENTION_WINDOW_STEP_MINUTES]
 * increments adjusts a *pending* value locally, which [SettingsViewModel] persists and applies on
 * its own, debounced 500 ms after the last tap (issue #299) -- there is no Apply button any more. */
@Composable
private fun RetentionStepperSection(
    stepper: RetentionStepperUiState,
    limit: ClampNotice?,
    showAutomaticMemory: Boolean,
    automaticEnabled: Boolean,
    automaticEditable: Boolean,
    automaticActive: Boolean,
    capacityMinutes: Int,
    history: Pair<Int, Int>?,
    cutWarning: Boolean,
    onAutomaticChange: (Boolean) -> Unit,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
    editingEnabled: Boolean = true,
) {
    val decrementCd = stringResource(R.string.settings_retention_decrement_cd)
    val incrementCd = stringResource(R.string.settings_retention_increment_cd)
    val stateAnnouncement = if (stepper.isDirty) {
        stringResource(R.string.settings_retention_value_pending_cd, stepper.pendingMinutes, stepper.approxPendingRamMb)
    } else {
        stringResource(R.string.settings_retention_value_active_cd, stepper.pendingMinutes, stepper.approxPendingRamMb)
    }
    val automaticValueAnnouncement = if (automaticActive) {
        stringResource(R.string.automatic_memory_capacity, capacityMinutes)
    } else {
        stringResource(R.string.automatic_memory_active)
    }

    AvionicsCard(
        modifier = Modifier.fillMaxWidth()
            .then(if (showAutomaticMemory) Modifier.testTag("automatic_memory_section") else Modifier),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AvionicsCardHeaderBar(
                label = stringResource(R.string.settings_card_retention_label),
                consistentHeight = true,
                tag = {
                    Box(if (automaticEnabled) Modifier.alpha(0f).clearAndSetSemantics { }
                        else Modifier) {
                        AvionicsTag(text = "~${stepper.approxPendingRamMb}\u00a0MB")
                    }
                },
            )
            if (showAutomaticMemory) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val switchLabel = stringResource(R.string.automatic_memory_option)
                    val switchState = stringResource(
                        if (automaticEnabled) R.string.automatic_memory_switch_on
                        else R.string.automatic_memory_switch_off,
                    )
                    val lockedReason = if (automaticEditable) "" else
                        stringResource(R.string.automatic_memory_locked)
                    val manualInactive = if (automaticEnabled)
                        stringResource(R.string.automatic_memory_fixed_inactive) else ""
                    val stateDetails = listOf(switchState, manualInactive, lockedReason)
                        .filter { it.isNotEmpty() }.joinToString(". ")
                    AvionicsKeySwitch(
                        checked = automaticEnabled,
                        enabled = automaticEditable,
                        borderColor = if (automaticEnabled) {
                            if (automaticEditable) AvionicsGreen else AvionicsGreen.copy(alpha = 0.55f)
                        } else if (automaticEditable) TextMuted else TextDim,
                        trackColor = if (automaticEnabled) AvionicsGreenDim else CockpitPanelRaised,
                        label = switchLabel,
                        stateText = stateDetails,
                        onToggle = { onAutomaticChange(!automaticEnabled) },
                        modifier = Modifier.testTag("automatic_memory_toggle_row"),
                        faceModifier = Modifier.testTag("automatic_memory_switch"),
                        disabledAlpha = 1f,
                        rowLabel = {
                            Text(switchLabel, style = MaterialTheme.typography.bodyLarge,
                                color = if (automaticEditable) MaterialTheme.colorScheme.onSurface
                                    else TextMuted)
                        },
                    )
                    Text(
                        stringResource(R.string.automatic_memory_explanation),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                    )
                }
            }
            // Keep the release card's existing order. In the test build, the manual ceiling
            // follows the shared well so the mode switch does not push a stale limit above it.
            if (!showAutomaticMemory) RetentionManualNotes(stepper, limit)

            val wellHeight = (160f * maxOf(1f, LocalDensity.current.fontScale / 1.3f)).dp
            InstrumentWell(
                modifier = Modifier.testTag("retention_well")
                    .then(if (showAutomaticMemory) Modifier.heightIn(min = wellHeight) else Modifier),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = if (automaticEnabled) automaticValueAnnouncement
                            else stateAnnouncement
                    },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = when {
                            automaticEnabled && !automaticActive -> stringResource(R.string.automatic_memory_auto_label)
                            automaticEnabled -> "${capacityMinutes}\u00a0min"
                            else -> "${stepper.pendingMinutes}\u00a0min"
                        },
                        style = MaterialTheme.typography.headlineMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("retention_well_value"),
                    )
                    if (!automaticEnabled || !automaticActive) Text(
                        text = if (automaticEnabled) stringResource(R.string.automatic_memory_active)
                            else stringResource(R.string.settings_retention_buffer_type),
                        style = if (showAutomaticMemory) MaterialTheme.typography.bodySmall
                            else MaterialTheme.typography.labelSmall,
                        fontFamily = if (showAutomaticMemory) FontFamily.Default else FontFamily.Monospace,
                        color = TextMuted,
                        modifier = Modifier.testTag("retention_well_caption"),
                    )
                }
                if (automaticEnabled) {
                    if (automaticActive || history != null) AutomaticMemoryHistory(history)
                } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    OutlinedButton(
                        shape = RoundedCornerShape(RADIUS_SM),
                        onClick = onDecrement, enabled = editingEnabled && !automaticEnabled && stepper.canDecrement,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("retention_well_decrement")
                            .semantics { contentDescription = decrementCd },
                    ) { Text("−") }
                    OutlinedButton(
                        shape = RoundedCornerShape(RADIUS_SM),
                        onClick = onIncrement, enabled = editingEnabled && !automaticEnabled && stepper.canIncrement,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("retention_well_increment")
                            .semantics { contentDescription = incrementCd },
                    ) { Text("+") }
                }
            }
            if (showAutomaticMemory && !automaticEditable) {
                Text(
                    stringResource(R.string.automatic_memory_locked),
                    color = TextMuted,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (showAutomaticMemory && !automaticEnabled) {
                RetentionManualNotes(stepper, limit)
            }

        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QualityPresetSection(
    presets: List<QualityPresetOption>,
    onSelectQualityPreset: (QualityPreset) -> Unit,
    editingEnabled: Boolean = true,
) {
    val selectedOption = presets.firstOrNull { it.isSelected }
    // Single source of truth for this label (issue #334): QualityPreset.specLabelRes(), the same
    // mapping the per-option rows below use for their own spec line.
    val selectedTag = selectedOption?.preset?.let { stringResource(it.specLabelRes()) } ?: ""

    AvionicsCard(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AvionicsCardHeaderBar(
                label = stringResource(R.string.settings_card_preset_label),
                consistentHeight = true,
                tag = {
                    if (selectedTag.isNotEmpty()) {
                        AvionicsTag(text = selectedTag, preserveUnitCase = true)
                    }
                },
            )
            Text(
                text = stringResource(R.string.settings_quality_preset_explanation),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            presets.forEach { option ->
                val isSelected = option.isSelected
                val (titleRes, descRes) = when (option.preset) {
                    QualityPreset.VOICE -> R.string.settings_preset_voice_title to R.string.settings_preset_voice_desc
                    QualityPreset.BALANCED -> R.string.settings_preset_balanced_title to R.string.settings_preset_balanced_desc
                    QualityPreset.HIGH_FIDELITY ->
                        R.string.settings_preset_high_fidelity_title to R.string.settings_preset_high_fidelity_desc
                }
                // specsRes: QualityPreset.specLabelRes() -- the same single source of truth the
                // header tag above uses, rather than a second parallel mapping (issue #334).
                val specsRes = option.preset.specLabelRes()

                InstrumentWell(
                    selected = isSelected,
                    spacing = 4.dp,
                    modifier = Modifier.clickable(enabled = editingEnabled) {
                        onSelectQualityPreset(option.preset)
                    },
                ) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            modifier = Modifier.padding(end = 8.dp),
                            text = stringResource(titleRes),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurface,
                        )
                        if (option.preset == QualityPreset.VOICE) {
                            AvionicsTag(
                                text = stringResource(R.string.settings_tag_default),
                                color = FlightOrange,
                                containerColor = FlightOrangeContainer,
                            )
                        }
                    }
                    Text(
                        text = stringResource(descRes),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                    )
                    Text(
                        text = "${stringResource(specsRes)} · ${stringResource(R.string.settings_preset_max_window, option.maxRetentionMinutes)}".keepUnitTogether(),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isSelected) FlightOrange else TextDim,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun AudioSpecsSection(selectedPreset: QualityPreset = QualityPreset.DEFAULT, saveAudioFormat: SaveAudioFormat? = SaveAudioFormat.AAC) {
    AvionicsCard(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AvionicsCardHeaderBar(
                label = stringResource(R.string.settings_card_specs_label),
                consistentHeight = true,
            )

            InstrumentWell(spacing = 12.dp) {
                SpecRow(label = stringResource(R.string.settings_specs_format_label), value = stringResource(R.string.settings_specs_format_value), isMonospace = true)
                HorizontalDivider(color = CockpitBorder)
                SpecRow(label = stringResource(R.string.settings_specs_export_label), value = when (saveAudioFormat) {
                    SaveAudioFormat.AAC -> stringResource(R.string.settings_specs_export_value)
                    SaveAudioFormat.OPUS -> stringResource(R.string.audio_format_opus_extension)
                    null -> ""
                }, isMonospace = true)
                HorizontalDivider(color = CockpitBorder)
                SpecRow(
                    label = stringResource(R.string.settings_specs_sample_rate_label),
                    value = "${selectedPreset.sampleRateHz}\u00a0Hz",
                    isMonospace = true,
                )
                HorizontalDivider(color = CockpitBorder)
                SpecRow(
                    label = stringResource(R.string.settings_specs_channels_label),
                    value = if (selectedPreset.channelCount == 1) {
                        stringResource(R.string.settings_specs_channels_value)
                    } else {
                        stringResource(R.string.settings_specs_channels_stereo_value)
                    },
                    isMonospace = true,
                )
                HorizontalDivider(color = CockpitBorder)
                SpecRow(label = stringResource(R.string.settings_specs_persistence_label), value = stringResource(R.string.settings_specs_persistence_value), isMonospace = true)
            }
        }
    }
}

@Composable
private fun SpecRow(label: String, value: String, isMonospace: Boolean = true) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value.keepUnitTogether(),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            fontFamily = if (isMonospace) FontFamily.Monospace else FontFamily.Default,
        )
    }
}

@Composable
private fun ConsumptionTelemetrySection(telemetry: PowerTelemetryUiState) {
    AvionicsCard(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AvionicsCardHeaderBar(
                label = stringResource(R.string.settings_card_telemetry_label),
                consistentHeight = true,
                tag = {
                    AvionicsTag(
                        text = android.os.Build.MODEL,
                        color = AvionicsGreen,
                        containerColor = AvionicsGreen.copy(alpha = 0.15f),
                        borderColor = AvionicsGreen.copy(alpha = 0.4f),
                    )
                },
            )
            Text(
                text = stringResource(R.string.settings_consumption_explanation),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            val batteryChargingText = if (telemetry.isCharging) {
                stringResource(R.string.settings_consumption_battery_charging)
            } else {
                stringResource(R.string.settings_consumption_battery_discharging)
            }
            val batteryLevelValue = stringResource(
                R.string.settings_consumption_battery_level_value,
                telemetry.batteryPercent,
                batteryChargingText,
            )
            val batteryOptValue = if (telemetry.isIgnoringBatteryOptimizations) {
                stringResource(R.string.settings_consumption_battery_opt_unrestricted)
            } else {
                stringResource(R.string.settings_consumption_battery_opt_optimized)
            }
            val ramBufferValue = stringResource(
                R.string.settings_consumption_ram_buffer_value,
                telemetry.bufferMemoryMb,
            )
            val ramHeapValue = stringResource(
                R.string.settings_consumption_ram_heap_value,
                telemetry.usedHeapMb,
                telemetry.maxHeapMb,
            )

            InstrumentWell(spacing = 12.dp) {
                SpecRow(
                    label = stringResource(R.string.settings_consumption_battery_level_label),
                    value = batteryLevelValue,
                    isMonospace = true,
                )
                HorizontalDivider(color = CockpitBorder)
                SpecRow(
                    label = stringResource(R.string.settings_consumption_battery_opt_label),
                    value = batteryOptValue,
                )
                HorizontalDivider(color = CockpitBorder)
                SpecRow(
                    label = stringResource(R.string.settings_consumption_ram_buffer_label),
                    value = ramBufferValue,
                    isMonospace = true,
                )
                HorizontalDivider(color = CockpitBorder)
                SpecRow(
                    label = stringResource(R.string.settings_consumption_ram_heap_label),
                    value = ramHeapValue,
                    isMonospace = true,
                )
                HorizontalDivider(color = CockpitBorder)
                SpecRow(
                    label = stringResource(R.string.settings_consumption_battery_drain_label),
                    value = stringResource(R.string.settings_consumption_battery_drain_value),
                    isMonospace = true,
                )
                Text(
                    text = stringResource(R.string.settings_consumption_battery_drain_context),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted,
                )
            }
        }
    }
}

@Composable
private fun AutomaticMemoryHistory(
    history: Pair<Int, Int>?,
) {
    val historyText = when {
        history == null -> stringResource(R.string.automatic_memory_history_empty)
        history.first == history.second -> stringResource(R.string.automatic_memory_history_same, history.first)
        else -> stringResource(R.string.automatic_memory_history_range, history.first, history.second)
    }
    Box(modifier = Modifier.fillMaxWidth().testTag("automatic_memory_history")) {
        // Keep the history line stable as the seven-day range changes.
        Text(stringResource(R.string.automatic_memory_history_range, 9999, 9999),
            color = Color.Transparent, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.clearAndSetSemantics { })
        Text(stringResource(R.string.automatic_memory_history_same, 9999),
            color = Color.Transparent, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.clearAndSetSemantics { })
        Text(stringResource(R.string.automatic_memory_history_empty),
            color = Color.Transparent, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.clearAndSetSemantics { })
        Text(historyText.keepUnitTogether(), style = MaterialTheme.typography.bodySmall, color = TextMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite })
    }
}

@Composable
private fun MemoryMeasurementSection(
    snapshot: MemoryMeasurementRunner.Snapshot?,
    state: MemoryMeasurementController.State,
    isRecording: Boolean,
    onStartShort: () -> Unit,
    onStartLong: () -> Unit,
    onCancel: () -> Unit,
) {
    val pending = stringResource(R.string.memory_pending)
    fun value(number: Number?): String = number?.let { "$it\u00a0MiB" } ?: pending
    AvionicsCard(modifier = Modifier.fillMaxWidth().testTag("memory_measurement_section")) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AvionicsCardHeaderBar(
                label = stringResource(R.string.memory_card_label),
                modifier = Modifier.testTag("memory_measurement_header"),
                consistentHeight = true,
            )
            InstrumentWell(modifier = Modifier.testTag("memory_measurement_limits"), spacing = 10.dp) {
                SpecRow(stringResource(R.string.memory_heap_max), value(snapshot?.heapMaxMiB), true)
                SpecRow(stringResource(R.string.memory_class), value(snapshot?.memoryClassMiB), true)
                SpecRow(stringResource(R.string.memory_large_class), value(snapshot?.largeMemoryClassMiB), true)
                HorizontalDivider(color = CockpitBorder)
                SpecRow(stringResource(R.string.memory_used), value(snapshot?.usedHeapMiB), true)
                SpecRow(stringResource(R.string.memory_ram_total), value(snapshot?.totalRamMiB), true)
                SpecRow(stringResource(R.string.memory_ram_free), value(snapshot?.availableRamMiB), true)
                SpecRow(stringResource(R.string.memory_low_threshold), value(snapshot?.lowThresholdMiB), true)
                HorizontalDivider(color = CockpitBorder)
                SpecRow(stringResource(R.string.memory_last_exit), snapshot?.lastExit ?: pending)
            }
            Text(
                text = stringResource(if (isRecording) R.string.memory_warning else R.string.memory_start_recording),
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
            )
            OutlinedButton(
                onClick = onStartShort, enabled = isRecording && !state.running,
                shape = RoundedCornerShape(RADIUS_SM),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.memory_short)) }
            OutlinedButton(
                onClick = onStartLong, enabled = isRecording && !state.running,
                shape = RoundedCornerShape(RADIUS_SM),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("memory_measurement_actions"),
            ) { Text(stringResource(R.string.memory_long)) }
            if (state.running) {
                Text(
                    text = state.progress,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                OutlinedButton(
                    onClick = onCancel, shape = RoundedCornerShape(RADIUS_SM),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.memory_cancel)) }
            }
            Text(stringResource(R.string.memory_last_result), style = MaterialTheme.typography.labelMedium)
            Text(
                text = state.summary.ifBlank { stringResource(R.string.memory_no_result) },
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
            )
        }
    }
}

/**
 * Issue #388: the one, always-reachable action for exporting the *entire* on-disk diagnostic log
 * (`export_errors.log` + its rotated `.old` generation, and `crash_log.log` + its own `.old`) --
 * unlike the dashboard's `ErrorLogModal`, this card is not gated behind an `ERROR` entry existing;
 * it renders unconditionally in Settings. Tapping the button hands off to
 * [cc.machado.audioblackbox.export.exportFullDiagnosticLog] via [onExportDiagnosticLog], which
 * itself shows a toast instead of sharing when the underlying log is empty (see that function's
 * doc) -- this composable stays a plain, stateless trigger.
 */
@Composable
private fun DiagnosticsSection(
    onExportDiagnosticLog: () -> Unit,
    isExporting: Boolean = false,
) {
    AvionicsCard(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AvionicsCardHeaderBar(
                label = stringResource(R.string.settings_card_diagnostics_label),
                consistentHeight = true,
            )
            Text(
                text = stringResource(R.string.settings_diagnostics_explanation),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                shape = RoundedCornerShape(RADIUS_SM),
                onClick = onExportDiagnosticLog,
                enabled = !isExporting,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Share,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.size(8.dp))
                Text(text = stringResource(R.string.settings_diagnostics_export_action))
            }
        }
    }
}

@Composable
private fun PrivacySection(
    versionName: String = BuildConfig.VERSION_NAME,
    onSupportClick: () -> Unit = {},
    buildDate: String = BuildConfig.BUILD_DATE,
) {
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    val productUrl = stringResource(R.string.settings_website_url)
    val privacyPolicyUrl = stringResource(R.string.settings_privacy_policy_url)
    // `@sec` review on PR #396: derive the displayed label from the same resource the click opens
    // (only strip the scheme for the compact on-screen form) rather than a second hand-copied
    // literal, so the two can never silently drift apart.
    val privacyPolicyDisplayUrl = privacyPolicyUrl.removePrefix("https://")

    AvionicsCard(
        modifier = Modifier.fillMaxWidth().testTag("settings_last_card"),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AvionicsCardHeaderBar(
                label = stringResource(R.string.settings_card_privacy_label),
                consistentHeight = true,
            )
            Text(
                text = stringResource(R.string.settings_privacy_explanation),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider(color = CockpitBorder)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { uriHandler.openUri(productUrl) },
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_website_label),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "alexandre.machado.cc/audio-blackbox",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    color = FlightOrange,
                )
            }
            HorizontalDivider(color = CockpitBorder)
            // Issue #394: Play requires a privacy-policy link or text reachable from inside the
            // app, not just declared in Play Console -- the onboarding consent screen already had
            // one, but a user past onboarding had no way back to it. Reuses the same clickable-row
            // + LocalUriHandler.openUri mechanism as the website row above rather than inventing a
            // second navigation path.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { uriHandler.openUri(privacyPolicyUrl) },
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_privacy_policy_label),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = privacyPolicyDisplayUrl,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    color = FlightOrange,
                )
            }
            HorizontalDivider(color = CockpitBorder)
            // Issue #444: same secondary clickable-row style as the website/privacy rows above
            // (not a card-level FlightOrange CTA, AGENTS.md section 5). The Route launches the
            // Intent; this row only reports the tap through onSupportClick.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(onClick = onSupportClick)
                    .testTag(SETTINGS_SUPPORT_ROW_TEST_TAG),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_support_label),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = SUPPORT_URL.removePrefix("https://"),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    color = FlightOrange,
                )
            }
            HorizontalDivider(color = CockpitBorder)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_about_title),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.settings_version_with_date_label, versionName, buildDate),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

/** Shown when the user's stored retention window was clamped down on load (issue #84). */
@Composable
private fun ClampNoticeDialog(notice: ClampNotice, onAcknowledge: () -> Unit) {
    AvionicsConfirmation(
        onDismissRequest = onAcknowledge,
        title = stringResource(R.string.settings_retention_clamp_notice_title),
        titleColor = CautionAmber,
        message = stringResource(R.string.settings_retention_clamp_notice_body, notice.previousMinutes, notice.newMinutes),
        confirmLabel = stringResource(R.string.settings_retention_clamp_notice_dismiss),
        onConfirm = onAcknowledge,
    )
}

/**
 * Shown when a live settings change was refused because the ring buffer resize it required could
 * not fit given the device's current heap state (issue #272). [errorInfo] carries the real,
 * specific numbers computed by [SettingsViewModel.describeRefusal]; the wording itself comes from
 * `strings.xml` (`R.string.settings_resize_error_body`/`_no_mb`), never a generic failure toast,
 * per AGENTS.md §5 "never fake a signal in the UI". The previously-active setting is still in
 * force; this dialog only informs, it does not offer a retry, since the underlying condition
 * (transient heap pressure) may not have changed.
 */
@Composable
private fun ResizeErrorDialog(errorInfo: ResizeErrorInfo, onAcknowledge: () -> Unit) {
    val message = if (errorInfo.automaticQualityChange) {
        stringResource(R.string.automatic_memory_quality_refused)
    } else errorInfo.requestedMb?.let { requestedMb ->
        stringResource(R.string.settings_resize_error_body, errorInfo.requestedMinutes, requestedMb)
    } ?: stringResource(R.string.settings_resize_error_body_no_mb, errorInfo.requestedMinutes)
    AvionicsConfirmation(
        onDismissRequest = onAcknowledge,
        title = stringResource(R.string.settings_resize_error_title),
        titleColor = WarningRed,
        message = message,
        confirmLabel = stringResource(R.string.settings_resize_error_dismiss),
        onConfirm = onAcknowledge,
    )
}

// ---- Previews ----

private fun previewStepperState(
    committedMinutes: Int = 30,
    pendingMinutes: Int = 30,
    canDecrement: Boolean = true,
    canIncrement: Boolean = true,
    selectedPreset: QualityPreset = QualityPreset.VOICE,
): SettingsUiState = SettingsUiState(
    retentionStepper = RetentionStepperUiState(
        committedMinutes = committedMinutes,
        pendingMinutes = pendingMinutes,
        approxPendingRamMb = pendingMinutes * 2,
        isDirty = committedMinutes != pendingMinutes,
        canDecrement = canDecrement,
        canIncrement = canIncrement,
    ),
    // Illustrative per-preset ceilings for a hypothetical device (issue #298: there is no
    // AudioConfig constant these could reference any more -- DeviceMemoryBudget computes a real
    // one per device/preset at runtime instead). Only the relative order (VOICE >= BALANCED >=
    // HIGH_FIDELITY, matching each preset's byte rate) matters for what this preview demonstrates.
    qualityPresets = listOf(
        QualityPresetOption(QualityPreset.VOICE, maxRetentionMinutes = 90, isSelected = selectedPreset == QualityPreset.VOICE),
        QualityPresetOption(QualityPreset.BALANCED, maxRetentionMinutes = 45, isSelected = selectedPreset == QualityPreset.BALANCED),
        QualityPresetOption(QualityPreset.HIGH_FIDELITY, maxRetentionMinutes = 20, isSelected = selectedPreset == QualityPreset.HIGH_FIDELITY),
    ),
    selectedPreset = selectedPreset,
)

@Preview(showBackground = true, name = "Clean (30 min)")
@Composable
private fun SettingsScreenCleanPreview() {
    AudioBlackboxTheme {
        SettingsScreen(previewStepperState(), {}, {}, {}, {})
    }
}

@Preview(showBackground = true, name = "Dirty (30 -> 45 min)")
@Composable
private fun SettingsScreenDirtyPreview() {
    AudioBlackboxTheme {
        SettingsScreen(previewStepperState(pendingMinutes = 45), {}, {}, {}, {})
    }
}

@Preview(showBackground = true, name = "At minimum (5 min)")
@Composable
private fun SettingsScreenAtMinPreview() {
    AudioBlackboxTheme {
        SettingsScreen(previewStepperState(committedMinutes = 5, pendingMinutes = 5, canDecrement = false), {}, {}, {}, {})
    }
}

@Preview(showBackground = true, name = "At maximum (45 min)")
@Composable
private fun SettingsScreenAtMaxPreview() {
    AudioBlackboxTheme {
        SettingsScreen(previewStepperState(committedMinutes = 45, pendingMinutes = 45, canIncrement = false), {}, {}, {}, {})
    }
}
