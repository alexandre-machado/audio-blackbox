package cc.machado.audioblackbox.ui

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.AccessibilityManager
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.click
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Offset
import androidx.test.ext.junit.runners.AndroidJUnit4
import cc.machado.audioblackbox.settings.SaveAudioFormat
import cc.machado.audioblackbox.telemetry.DeviceGauges
import cc.machado.audioblackbox.ui.dashboard.GAUGE_STRIP_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.GAUGE_DIAL_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.AUDIO_SPEC_TEST_TAG
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.performClick
import cc.machado.audioblackbox.R
import cc.machado.audioblackbox.audio.CaptureErrorReason
import cc.machado.audioblackbox.audio.CaptureState
import cc.machado.audioblackbox.audio.QualityPreset
import cc.machado.audioblackbox.export.ExportFailureReason
import cc.machado.audioblackbox.export.ForwardRecordingFailureReason
import cc.machado.audioblackbox.ui.dashboard.CHASSIS_PLATE_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.DashboardScreen
import cc.machado.audioblackbox.ui.dashboard.DashboardUiState
import cc.machado.audioblackbox.ui.dashboard.DashboardViewModel
import cc.machado.audioblackbox.ui.dashboard.ENGINE_SWITCH_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.FORWARD_START_BUTTON_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.FORWARD_STOP_BUTTON_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.ForwardRecordingUiState
import cc.machado.audioblackbox.ui.dashboard.MEMORY_TIME_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.MEMORY_WELL_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.MEMORY_TAPE_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.STATUS_WELL_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.SAVE_BUTTON_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.SAVE_CAPTION_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.SAVE_FACE_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.SAVE_FRAME_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.SAVE_TITLE_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.SAVE_PROGRESS_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.SUCCESS_LIVE_REGION_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.SUCCESS_NOTICE_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.SaveUiState
import cc.machado.audioblackbox.ui.dashboard.VU_WELL_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.statusExplanationRes
import cc.machado.audioblackbox.ui.theme.AudioBlackboxTheme
import cc.machado.audioblackbox.ui.theme.AvionicsGreen
import cc.machado.audioblackbox.ui.theme.CautionAmber
import cc.machado.audioblackbox.ui.theme.RIVET_ZONE
import cc.machado.audioblackbox.ui.theme.TextMuted
import java.util.Locale
import kotlin.math.absoluteValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Dashboard v3 (issue #543), instrumented tier. Every oracle reads real measured bounds, real text
 * layouts or real rendered pixels from the production [DashboardScreen] inside the production
 * [AppScaffold]; fixtures are real [DashboardViewModel.mapUiState] outputs.
 *
 * Recording states run with `mainClock.autoAdvance = false`: the annunciator lamp pulses forever
 * (`PulsingDot`), and a never-settling animation would otherwise stop `waitForIdle` returning
 * (same constraint `ScreenshotCaptureTest` documents). The size/locale tests use Paused fixtures,
 * which have no infinite animation, so they keep the normal auto-synchronised clock and use no
 * sleeps or retries.
 *
 * Not verified by mutation locally: there is no local emulator (AGENTS.md §6 Tier 1 is CI-only).
 */
@RunWith(AndroidJUnit4::class)
class DashboardV3Test {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val locale = mutableStateOf(Locale.ENGLISH)
    private val state = mutableStateOf(fixture(CaptureState.Paused, 18))
    private val fontScale = mutableFloatStateOf(1f)
    private val phoneWidth = mutableStateOf(360.dp)
    private val phoneHeight = mutableStateOf(640.dp)
    private var toggles = 0
    private var saves = 0
    private var starts = 0
    private var saveConsumptions = 0
    private var forwardConsumptions = 0
    private var acknowledgeSuccess = false
    private var recommendedTimeout = 4_000L
    private val dashboardVisible = mutableStateOf(true)
    private val accessibility = object : AccessibilityManager {
        override fun calculateRecommendedTimeoutMillis(
            originalTimeoutMillis: Long,
            containsIcons: Boolean,
            containsText: Boolean,
            containsControls: Boolean,
        ): Long {
            assertEquals(4_000L, originalTimeoutMillis)
            assertTrue(containsText && containsIcons && !containsControls)
            return recommendedTimeout
        }
    }

    private fun fixture(
        capture: CaptureState,
        bufferedMinutes: Int,
        save: SaveUiState = SaveUiState.Idle,
        forward: ForwardRecordingUiState = ForwardRecordingUiState.Idle,
        level: Float = 0f,
        pending: Boolean = false,
    ): DashboardUiState = DashboardViewModel.mapUiState(
        captureState = capture,
        bufferedMillis = bufferedMinutes * 60_000L,
        capacityMinutes = 30,
        saveState = save,
        forwardRecordingState = forward,
        inputLevel = level,
        enginePending = pending,
    )

    private val gauges = mutableStateOf(SAMPLE_GAUGES)
    private val saveFormat = mutableStateOf<SaveAudioFormat?>(SaveAudioFormat.AAC)
    private var telemetryOpened = 0

    /** Scale [setPhone] applied to fit the phone on the device; root dp / this = the phone's own dp. */
    private var deviceFit = 1f

    private fun setPhone(
        width: Dp = 360.dp,
        height: Dp = 640.dp,
        fitToDevice: Boolean = false,
        restoration: StateRestorationTester? = null,
    ) {
        phoneWidth.value = width
        phoneHeight.value = height
        val content: @Composable () -> Unit = {
            val l by locale
            val scale by fontScale
            val config = Configuration(LocalConfiguration.current).apply { setLocale(l) }
            val context = LocalContext.current.createConfigurationContext(config)
            val base = LocalDensity.current
            BoxWithConstraints(Modifier.fillMaxSize()) {
                // The CI device's Activity is shorter than the requested 780dp case. An
                // oversized requiredSize child is centered with a negative top offset by Compose,
                // which manufactured the -36dp "opening scrolled" failure. Fit the logical dp
                // viewport into the real root; DashboardScreen still receives the requested dp.
                val fit = if (fitToDevice) minOf(
                    1f,
                    maxWidth.value / phoneWidth.value.value,
                    maxHeight.value / phoneHeight.value.value,
                ) * 0.98f else 1f
                deviceFit = fit
                CompositionLocalProvider(
                    LocalAccessibilityManager provides accessibility,
                    LocalConfiguration provides config,
                    LocalContext provides context,
                    LocalDensity provides Density(base.density * fit, fontScale = scale),
                ) {
                    Box(Modifier.requiredSize(phoneWidth.value, phoneHeight.value)) {
                        AudioBlackboxTheme {
                            AppScaffold(
                                selectedDestination = Destination.DASHBOARD,
                                onSelectDestination = {},
                                showBottomBar = true,
                            ) {
                                if (dashboardVisible.value) DashboardScreen(
                                    uiState = state.value,
                                    onToggleEngine = { toggles++ },
                                    onSaveRecent = { saves++ },
                                    onDismissSaveNotice = {
                                        saveConsumptions++
                                        if (acknowledgeSuccess) state.value = state.value.copy(saveState = SaveUiState.Idle)
                                    },
                                    onStartForwardRecording = { starts++ },
                                    onStopForwardRecording = {},
                                    onDismissForwardNotice = {
                                        forwardConsumptions++
                                        if (acknowledgeSuccess) state.value = state.value.copy(forwardRecordingState = ForwardRecordingUiState.Idle)
                                    },
                                    gauges = gauges.value,
                                    saveFormat = saveFormat.value,
                                    onOpenTelemetry = { telemetryOpened++ },
                                )
                            }
                        }
                    }
                }
            }
        }
        if (restoration != null) restoration.setContent(content) else composeRule.setContent(content)
    }

    private fun str(id: Int, vararg args: Any): String {
        val target = locale.value
        val config = Configuration(composeRule.activity.resources.configuration).apply { setLocale(target) }
        return composeRule.activity.createConfigurationContext(config).getString(id, *args)
    }

    private fun settle() {
        if (!composeRule.mainClock.autoAdvance) {
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.advanceTimeBy(400L)
            repeat(4) { composeRule.mainClock.advanceTimeByFrame() }
        }
    }

    /**
     * [performScrollTo] that also works on a manual clock, where it refuses to run: scrolls the
     * dashboard's own viewport by the missing distance and advances the clock past the animation.
     */
    private fun SemanticsNodeInteraction.bringIntoView() {
        if (composeRule.mainClock.autoAdvance) {
            performScrollTo()
            return
        }
        val scroller = composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        val viewport = scroller.getUnclippedBoundsInRoot()
        val bounds = getUnclippedBoundsInRoot()
        val delta = when {
            bounds.bottom > viewport.bottom -> bounds.bottom - viewport.bottom
            bounds.top < viewport.top -> bounds.top - viewport.top
            else -> return
        }
        val deltaPx = with(composeRule.density) { delta.toPx() }
        scroller.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, deltaPx) }
        composeRule.mainClock.advanceTimeBy(1_000L)
        settle()
    }

    /** Bottom edge of the dashboard's scroll viewport, in the same scaled dp as child bounds. */
    private fun scrollViewportBottom(): Dp =
        composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            .getUnclippedBoundsInRoot().bottom

    // ---- gauge strip ------------------------------------------------------------------------

    /**
     * Oracle: the gauges have dials on a common phone and only numbers where the panel
     * has no height for them, and there every instrument keeps the place it has without a reading.
     * Fails if a reading, its absence, an alert or the charging mark moves anything.
     */
    @Test
    fun gaugeReadingsNeverMoveTheInstruments() {
        composeRule.mainClock.autoAdvance = false
        setPhone(width = 360.dp, height = 710.dp, fitToDevice = true)
        val readings = listOf(
            SAMPLE_GAUGES,
            DeviceGauges(),
            SAMPLE_GAUGES.copy(batteryPercent = 100, isCharging = true),
            SAMPLE_GAUGES.copy(
                usedHeapBytes = 250L shl 20, batteryPercent = 9, batteryCelsius = 46, freeStorageBytes = 1_400_000_000L,
            ),
        )
        // Phone width and height, text size, dials. 320dp is a small phone or a larger display size.
        val phones = listOf(
            Triple(360.dp to 760.dp, 1f, 4), Triple(360.dp to 568.dp, 1f, 0), Triple(320.dp to 760.dp, 1f, 0),
            Triple(360.dp to 760.dp, 1.15f, 0), Triple(360.dp to 760.dp, 1.3f, 0),
            Triple(360.dp to 760.dp, 1.5f, 0), Triple(360.dp to 760.dp, 2f, 0), Triple(320.dp to 760.dp, 2f, 0),
        )
        val tags = listOf(GAUGE_STRIP_TEST_TAG, STATUS_WELL_TEST_TAG, VU_WELL_TEST_TAG, MEMORY_WELL_TEST_TAG)
        for ((size, scale, dials) in phones) for (language in listOf("en", "pt-BR", "es", "fr", "de", "it")) {
            val bounds = readings.map { reading ->
                composeRule.runOnIdle {
                    phoneWidth.value = size.first
                    phoneHeight.value = size.second
                    fontScale.floatValue = scale
                    locale.value = Locale.forLanguageTag(language)
                    gauges.value = reading
                    state.value = fixture(CaptureState.Recording, 18, level = 0.4f)
                }
                settle()
                composeRule.onAllNodesWithTag(GAUGE_DIAL_TEST_TAG, useUnmergedTree = true).assertCountEquals(dials)
                assertTextsWholeIn(GAUGE_STRIP_TEST_TAG, "$language $size $scale $reading", count = 8)
                tags.map { composeRule.onScreenTag(it).getUnclippedBoundsInRoot() }
            }
            for (now in bounds) assertEquals("$language $size $scale", bounds.first(), now)
        }
    }

    /** Oracle: Save's format and bit rate stand beside the capture rate, on one line in every language. */
    @Test
    fun memoryHeaderNamesTheSaveFormat() {
        composeRule.mainClock.autoAdvance = false
        setPhone(width = 360.dp, height = 710.dp, fitToDevice = true)
        val specs = mapOf(
            (SaveAudioFormat.AAC to QualityPreset.VOICE) to "AAC 64k 16 kHz mono",
            (SaveAudioFormat.OPUS to QualityPreset.VOICE) to "Opus 24k 16 kHz mono",
            (SaveAudioFormat.AAC to QualityPreset.HIGH_FIDELITY) to "AAC 128k 44.1 kHz",
            (null to QualityPreset.VOICE) to "16 kHz mono",
        )
        for (scale in listOf(1f, 1.15f)) for (language in listOf("en", "pt-BR", "es", "fr", "de", "it")) {
            for ((case, spec) in specs) {
                composeRule.runOnIdle {
                    fontScale.floatValue = scale
                    locale.value = Locale.forLanguageTag(language)
                    saveFormat.value = case.first
                    state.value = fixture(CaptureState.Recording, 18, level = 0.4f).copy(qualityPreset = case.second)
                }
                settle()
                val node = composeRule.onNodeWithTag(AUDIO_SPEC_TEST_TAG, useUnmergedTree = true)
                node.assertTextEquals(spec)
                assertTextWhole("$language $scale $spec", node.textLayout())
                val label = composeRule.onNodeWithText(str(R.string.dashboard_memory_label).uppercase(), useUnmergedTree = true)
                assertEquals("$language $scale label lines", 1, label.textLayout().lineCount)
            }
        }
    }

    @Test
    fun tappingTheGaugesOpensTheirDetails() {
        setPhone(width = 360.dp, height = 710.dp, fitToDevice = true)
        composeRule.onNodeWithTag(GAUGE_STRIP_TEST_TAG).performClick()
        composeRule.runOnIdle { assertEquals(1, telemetryOpened) }
    }

    // ---- the four reference states ---------------------------------------------------------

    /**
     * Oracle for #559: at every usable height from short to tall phones, not only the two approved
     * sizes, the memory well is whole above pinned Save in the states with the longest text.
     * No hole is left between the instruments and Save either.
     * Fails if the instruments are cut off, or stay small when there is height to use.
     */
    @Test
    fun instrumentsFillTheSpaceAboveSaveAtEveryPhoneHeight() {
        composeRule.mainClock.autoAdvance = false
        setPhone(width = 360.dp, height = 960.dp, fitToDevice = true)
        val states = listOf(
            "recording" to fixture(CaptureState.Recording, 18, level = 0.62f),
            "paused" to fixture(CaptureState.Paused, 18),
            "error" to fixture(CaptureState.Error(CaptureErrorReason.UNSUPPORTED_CONFIG, "AudioRecord failed"), 0),
        )
        val failures = mutableListOf<String>()
        for (scale in listOf(1f, 1.15f)) for (width in listOf(360.dp, 411.dp)) {
            for (height in (if (scale == 1f) 660 else 780)..960 step 20) for (language in listOf("pt-BR", "es", "fr")) {
                for ((name, ui) in states) {
                    composeRule.runOnIdle {
                        fontScale.floatValue = scale
                        phoneWidth.value = width
                        phoneHeight.value = height.dp
                        locale.value = Locale.forLanguageTag(language)
                        state.value = ui
                    }
                    settle()
                    val memory = composeRule.onScreenTag(MEMORY_WELL_TEST_TAG)
                        .getUnclippedBoundsInRoot()
                    val bottom = scrollViewportBottom()
                    val case = "$width x $height / $scale / $language / $name"
                    if (memory.bottom > bottom) failures += "$case: cut, ${memory.bottom} > $bottom"
                    // Spare height belongs to the instruments, on short and tall phones alike.
                    val plate = composeRule.onScreenTag(CHASSIS_PLATE_TEST_TAG).getUnclippedBoundsInRoot()
                    val hole = (bottom - plate.bottom) / deviceFit
                    if ((plate.bottom - memory.bottom) / deviceFit < RIVET_ZONE) failures += "$case: memory reaches the rivets"
                    // An error's own reason can be long; there only the memory well must stay whole.
                    if (hole < 0.dp && name != "error") failures += "$case: panel edge cut by ${-hole}"
                    if (hole > 16.dp) failures += "$case: hole of $hole above Save"
                }
            }
        }
        assertTrue("${failures.size} bad layouts above Save:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    /**
     * Turning the recorder on or off, another app taking the microphone, sound arriving and memory
     * filling must not move or resize any instrument, in the languages with the longest labels too.
     * At normal text size the status text also fits its two lines. Fails if one of them does not.
     */
    @Test
    fun transitionsMoveNothing() {
        composeRule.mainClock.autoAdvance = false
        setPhone(width = 360.dp, height = 708.dp, fitToDevice = true)
        val tags = listOf(STATUS_WELL_TEST_TAG, VU_WELL_TEST_TAG, MEMORY_WELL_TEST_TAG, MEMORY_TIME_TEST_TAG, MEMORY_TAPE_TEST_TAG)
        val states = listOf(
            "standby" to fixture(CaptureState.Idle, 0),
            "starting" to fixture(CaptureState.Idle, 0, pending = true),
            "silence" to fixture(CaptureState.Recording, 0, level = 0f),
            "sound" to fixture(CaptureState.Recording, 0, level = 0.62f),
            "later" to fixture(CaptureState.Recording, 18, level = 0.4f),
            "paused" to fixture(CaptureState.Paused, 18),
            "stopping" to fixture(CaptureState.Recording, 18, level = 0.4f, pending = true),
            "off, memory not cleared yet" to fixture(CaptureState.Idle, 18),
        )
        val failures = mutableListOf<String>()
        for (scale in listOf(1f, 1.15f, 1.3f)) for (language in listOf("en", "pt-BR", "es", "fr", "de", "it")) {
            val bounds = states.map { (name, ui) ->
                composeRule.runOnIdle {
                    fontScale.floatValue = scale
                    locale.value = Locale.forLanguageTag(language)
                    state.value = ui
                }
                settle()
                if (scale == 1f) {
                    val text = str(statusExplanationRes(ui.captureStatus, ui.bufferedMillis))
                    val lines = composeRule.onNodeWithText(text, useUnmergedTree = true).textLayout().lineCount
                    if (lines > 2) failures += "$language $name: $lines lines: $text"
                }
                name to tags.associateWith { composeRule.onScreenTag(it).getUnclippedBoundsInRoot() }
            }
            for ((name, now) in bounds.drop(1)) for (tag in tags) {
                if (now[tag] != bounds.first().second[tag]) {
                    failures += "$scale $language $name: $tag ${bounds.first().second[tag]} -> ${now[tag]}"
                }
            }
        }
        assertTrue("${failures.size} failures:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    /**
     * On a 360x680 phone (608dp without system bars) only Save is pinned and Live scrolls. Fails if
     * the instruments grow into the free space and leave no sign of Live above Save.
     */
    @Test
    fun liveStaysInSightOnShortPhones() {
        composeRule.mainClock.autoAdvance = false
        setPhone(width = 360.dp, height = 608.dp, fitToDevice = true)
        composeRule.runOnIdle { state.value = fixture(CaptureState.Recording, 18, level = 0.62f) }
        settle()
        val live = composeRule.onNodeWithTag(FORWARD_START_BUTTON_TEST_TAG).getUnclippedBoundsInRoot()
        val bottom = scrollViewportBottom()
        assertTrue("Live starts at ${live.top}, below the visible area ending at $bottom", live.top < bottom)
    }

    /**
     * Oracle for #543/#546: on the two approved phone viewports (with status bar + 48dp 3-button
     * navigation bar subtracted from available height), Save's entire striped frame is visible
     * above navigation before any scroll, and header, status and switch sit whole above Save's top
     * edge and inside the real scroll viewport. So do the buffered-time digits (including
     * `/ 30:00`) and complete memory tape in every state. The REMOVE BEFORE FLIGHT tag in Idle
     * and Error remains whole above memory, and the VU always occupies the slot between status
     * and memory. Fails if any of them clips behind pinned Save or the instruments swap order.
     */
    @Test
    fun saveIsWholeWithoutScrollingOnApprovedPhones() {
        composeRule.mainClock.autoAdvance = false
        val systemBarInsets = 24.dp + 48.dp
        setPhone(width = 360.dp, height = 780.dp - systemBarInsets, fitToDevice = true)
        val locales = listOf("en", "pt-BR", "es", "fr", "de", "it").map(Locale::forLanguageTag)
        val states = listOf(
            "recording" to fixture(CaptureState.Recording, 18, level = 0.62f),
            "paused" to fixture(CaptureState.Paused, 18),
            "empty" to fixture(CaptureState.Recording, 0, level = 0.21f),
            "idle" to fixture(CaptureState.Idle, 0),
            "error" to fixture(CaptureState.Error(CaptureErrorReason.UNSUPPORTED_CONFIG, "AudioRecord failed"), 0),
            "saving" to fixture(CaptureState.Recording, 18, save = SaveUiState.Exporting).copy(saveProgress = 42),
        )
        for ((width, height) in listOf(
            360.dp to (780.dp - systemBarInsets),
            411.dp to (731.dp - systemBarInsets),
        )) {
            if (width == 411.dp) composeRule.runOnIdle {
                phoneWidth.value = width
                phoneHeight.value = height
            }
            for (language in locales) {
                for ((name, ui) in states) {
                    composeRule.runOnIdle { locale.value = language; state.value = ui }
                    settle()
                    val case = "$width x $height / ${language.toLanguageTag()} / $name"
                    val frame = composeRule.onScreenTag(SAVE_FRAME_TEST_TAG)
                        .getUnclippedBoundsInRoot()
                    val root = composeRule.onRoot().getUnclippedBoundsInRoot()
                    val barTop = composeRule.onNodeWithTag(FLOATING_BOTTOM_BAR_TEST_TAG)
                        .getUnclippedBoundsInRoot().top
                    val viewportBottom = scrollViewportBottom()
                    assertTrue(
                        "$case: scroll viewport extends behind Save: viewport=$viewportBottom, saveTop=${frame.top}",
                        viewportBottom <= frame.top + 1.dp,
                    )
                    val visibleBottom = minOf(frame.top, viewportBottom)
                    val titleRes = when (name) {
                        "paused" -> R.string.dashboard_state_paused_title
                        "idle" -> R.string.dashboard_state_idle_title
                        "error" -> R.string.dashboard_state_error_title
                        else -> R.string.dashboard_state_recording_title
                    }
                    for (node in listOf(
                        composeRule.onNodeWithText(str(R.string.app_name)),
                        composeRule.onNodeWithText(str(titleRes).uppercase()),
                        composeRule.onScreenTag(ENGINE_SWITCH_TEST_TAG),
                    )) {
                        node.assertIsDisplayed()
                        val bounds = node.getUnclippedBoundsInRoot()
                        assertTrue(
                            "$case: header, state or switch clipped or behind Save: $bounds, visibleBottom=$visibleBottom",
                            bounds.top >= root.top && bounds.bottom <= visibleBottom,
                        )
                    }
                    if (name == "idle" || name == "error") {
                        val tag = composeRule.onNodeWithText(rbfText())
                        tag.assertIsDisplayed()
                        val tagBounds = tag.getUnclippedBoundsInRoot()
                        assertTrue(
                            "$case: RBF tag clipped or behind Save: $tagBounds, visibleBottom=$visibleBottom",
                            tagBounds.top >= root.top && tagBounds.bottom <= visibleBottom,
                        )
                        // Oracle: the tag is exactly the meter well's size, on all four edges.
                        val well = composeRule.onScreenTag(VU_WELL_TEST_TAG)
                            .getUnclippedBoundsInRoot()
                        assertEquals("$case: tag left", well.left.value, tagBounds.left.value, 0.5f)
                        assertEquals("$case: tag right", well.right.value, tagBounds.right.value, 0.5f)
                        assertEquals("$case: tag top", well.top.value, tagBounds.top.value, 0.5f)
                        assertEquals("$case: tag bottom", well.bottom.value, tagBounds.bottom.value, 0.5f)
                        val memoryBounds = composeRule.onScreenTag(MEMORY_WELL_TEST_TAG)
                            .getUnclippedBoundsInRoot()
                        assertTrue(
                            "$case: RBF tag must sit above Audio in memory: tag=$tagBounds, memory=$memoryBounds",
                            tagBounds.bottom <= memoryBounds.top,
                        )
                    }
                    for (node in listOf(
                        composeRule.onScreenTag(MEMORY_WELL_TEST_TAG),
                        composeRule.onScreenTag(MEMORY_TIME_TEST_TAG),
                        composeRule.onScreenTag(MEMORY_TAPE_TEST_TAG),
                        composeRule.onNodeWithText("/ 30:00"),
                    )) {
                        node.assertIsDisplayed()
                        val bounds = node.getUnclippedBoundsInRoot()
                        assertTrue(
                            "$case: memory readout or tape clipped or behind Save: $bounds, visibleBottom=$visibleBottom",
                            bounds.top >= root.top && bounds.bottom <= visibleBottom,
                        )
                    }
                    val vu = composeRule.onScreenTag(VU_WELL_TEST_TAG).getUnclippedBoundsInRoot()
                    val status = composeRule.onScreenTag(STATUS_WELL_TEST_TAG).getUnclippedBoundsInRoot()
                    val memory = composeRule.onScreenTag(MEMORY_WELL_TEST_TAG).getUnclippedBoundsInRoot()
                    assertTrue("$case: expected status, VU, memory", status.bottom <= vu.top && vu.bottom <= memory.top)
                    assertTrue("$case: Save frame is clipped horizontally: $frame", frame.left >= root.left && frame.right <= root.right)
                    assertTrue("$case: Save starts above the window: $frame", frame.top >= root.top)
                    assertTrue("$case: Save needs scrolling or overlaps tabs: $frame, barTop=$barTop", frame.bottom <= barTop)
                    composeRule.onNodeWithTag(SAVE_BUTTON_TEST_TAG).assertIsDisplayed()
                }
            }
        }
    }

    /**
     * Oracle: with Save and Live pinned on approved phone viewports (minus status + 48dp 3-button
     * nav insets), entering Save Error automatically brings the full notice (title
     * and action buttons) into view above Save without manual scrolling — once per new outcome,
     * without overriding a user who scrolls back up afterwards.
     */
    @Test
    fun saveErrorsBecomeVisibleWithoutManualScrolling() {
        val systemBarInsets = 24.dp + 48.dp
        state.value = fixture(CaptureState.Paused, 18)
        setPhone(width = 360.dp, height = 780.dp - systemBarInsets, fitToDevice = true)
        composeRule.waitForIdle()

        val errorState = SaveUiState.Error(
            reason = ExportFailureReason.SINK_OPEN_FAILED,
            message = "MediaStore insert rejected",
            timestampMillis = 1_755_000_000_000L,
            bufferedMillis = 18 * 60_000L,
            capacityMillis = 30 * 60_000L,
            qualityPreset = QualityPreset.DEFAULT,
        )

        for ((width, height) in listOf(
            360.dp to (780.dp - systemBarInsets),
            411.dp to (731.dp - systemBarInsets),
        )) {
            val case = "$width x $height"
            composeRule.runOnIdle {
                phoneWidth.value = width
                phoneHeight.value = height
                state.value = fixture(CaptureState.Paused, 18)
            }
            composeRule.waitForIdle()

            val rootTop = composeRule.onRoot().getUnclippedBoundsInRoot().top
            // Reset to Idle, then enter Save Error: title and all four action buttons must be whole.
            composeRule.runOnIdle { state.value = fixture(CaptureState.Paused, 18) }
            composeRule.waitForIdle()
            composeRule.runOnIdle { state.value = fixture(CaptureState.Paused, 18, save = errorState) }
            composeRule.waitForIdle()
            composeRule.onScreenTag(SUCCESS_NOTICE_TEST_TAG).assertDoesNotExist()
            val visibleBottomError = minOf(
                composeRule.onScreenTag(SAVE_FRAME_TEST_TAG).getUnclippedBoundsInRoot().top,
                scrollViewportBottom(),
            )
            for (text in listOf(
                str(R.string.dashboard_save_error_title),
                str(R.string.dashboard_error_action_copy),
                str(R.string.dashboard_error_action_share),
                str(R.string.dashboard_save_notice_dismiss),
                str(R.string.dashboard_error_action_retry),
            )) {
                val node = composeRule.onNodeWithText(text)
                node.assertIsDisplayed()
                val bounds = node.getUnclippedBoundsInRoot()
                assertTrue(
                    "$case / error: \"$text\" not whole above Save: $bounds, visibleBottom=$visibleBottomError",
                    bounds.top >= rootTop && bounds.bottom <= visibleBottomError,
                )
            }

            // Scrolling back up must survive later recompositions with the same outcome.
            composeRule.onNodeWithText(str(R.string.app_name)).performScrollTo()
            composeRule.runOnIdle {
                state.value = state.value.copy(bufferedMillis = state.value.bufferedMillis + 500L)
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithText(str(R.string.app_name)).assertIsDisplayed()
        }
    }

    /**
     * Oracle: errors and free-limit outcomes scroll its title into view by itself, and disposing and
     * restoring the screen (tab switch, rotation) with the notice still open keeps the position the
     * user left. Fails if either auto-scroll is removed or runs again for an outcome already shown.
     */
    @Test
    fun eachOutcomeScrollsOnceAndNotAgainAfterTheScreenIsRestored() {
        val restoration = StateRestorationTester(composeRule)
        state.value = fixture(CaptureState.Paused, 18)
        setPhone(width = 360.dp, height = 708.dp, fitToDevice = true, restoration = restoration)
        val outcomes = listOf(
            R.string.dashboard_forward_success_title to fixture(
                CaptureState.Paused, 18,
                forward = ForwardRecordingUiState.Success("live.aac", 4_096L, freeLimitReached = true),
            ),
            R.string.dashboard_forward_error_title to fixture(
                CaptureState.Paused, 18,
                forward = ForwardRecordingUiState.Error(
                    reason = ForwardRecordingFailureReason.CAPTURE_NOT_ACTIVE,
                    message = "Capture is not active",
                    timestampMillis = 1_755_000_000_000L,
                    capacityMillis = 30 * 60_000L,
                    qualityPreset = QualityPreset.DEFAULT,
                ),
            ),
        )
        fun headerTop() = composeRule.onNodeWithText(str(R.string.app_name)).getUnclippedBoundsInRoot().top
        for ((index, outcome) in outcomes.withIndex()) {
            val (titleRes, ui) = outcome
            val case = "outcome $index"
            composeRule.runOnIdle { state.value = fixture(CaptureState.Paused, 18) }
            composeRule.waitForIdle()
            composeRule.onNodeWithText(str(R.string.app_name)).performScrollTo()
            composeRule.waitForIdle()
            val home = headerTop()

            composeRule.runOnIdle { state.value = ui }
            composeRule.waitForIdle()
            composeRule.onScreenTag(SUCCESS_NOTICE_TEST_TAG).assertDoesNotExist()
            if ((ui.forwardRecordingState as? ForwardRecordingUiState.Success)?.freeLimitReached == true) {
                composeRule.onNodeWithText(str(R.string.pro_card_label).uppercase()).assertExists()
            }
            val title = composeRule.onNodeWithText(str(titleRes))
            title.assertIsDisplayed()
            assertTrue(
                "$case: title behind Save: ${title.getUnclippedBoundsInRoot()}",
                title.getUnclippedBoundsInRoot().bottom <= scrollViewportBottom(),
            )
            assertTrue("$case: the notice did not scroll into view", headerTop() < home)

            composeRule.onNodeWithText(str(R.string.app_name)).performScrollTo()
            composeRule.waitForIdle()
            val left = headerTop()
            restoration.emulateSavedInstanceStateRestore()
            composeRule.waitForIdle()
            assertEquals("$case: the restored screen moved", left.value, headerTop().value, 1f)
        }
    }

    /**
     * Oracle: real Save/Live success is consumed once, does not change measured header, memory,
     * controls or scroll range, sits above Save, and disappears on the accessibility deadline.
     * Removing acknowledgement, placing it in the Column, or replaying on recomposition fails.
     */
    @Test
    fun successFloatsWithoutReflowAndExpiresAtRecommendedTimeout() {
        composeRule.mainClock.autoAdvance = false
        recommendedTimeout = 8_000L
        setPhone(width = 360.dp, height = 708.dp, fitToDevice = true)
        settle()
        // The region exists before any result and only then gets its description, so TalkBack sees a change.
        val region = composeRule.onNodeWithTag(SUCCESS_LIVE_REGION_TEST_TAG)
        region.assertExists()
        region.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
        fun bounds(tag: String) = composeRule.onScreenTag(tag).getUnclippedBoundsInRoot()
        val header = bounds(SCREEN_HEADER_TEST_TAG)
        val memory = bounds(MEMORY_WELL_TEST_TAG)
        val save = bounds(SAVE_FRAME_TEST_TAG)
        val live = bounds(FORWARD_START_BUTTON_TEST_TAG)
        val scroller = composeRule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        val rangeBefore = scroller.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue()
        composeRule.runOnIdle {
            state.value = state.value.copy(saveState = SaveUiState.Success("first.m4a"))
        }
        settle()
        val notice = composeRule.onScreenTag(SUCCESS_NOTICE_TEST_TAG)
        notice.assertIsDisplayed()
        region.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, androidx.compose.ui.semantics.LiveRegionMode.Polite))
        region.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription))
        assertTrue(notice.getUnclippedBoundsInRoot().bottom <= save.top)
        assertEquals(header, bounds(SCREEN_HEADER_TEST_TAG))
        assertEquals(memory, bounds(MEMORY_WELL_TEST_TAG))
        assertEquals(save, bounds(SAVE_FRAME_TEST_TAG))
        assertEquals(live, bounds(FORWARD_START_BUTTON_TEST_TAG))
        assertEquals(rangeBefore, scroller.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue(), 0f)
        assertEquals(1, saveConsumptions)
        // Real hit testing, not semantics dispatch: the overlay must not swallow either control.
        composeRule.onNodeWithTag(SAVE_BUTTON_TEST_TAG).performTouchInput { click() }
        composeRule.onNodeWithTag(FORWARD_START_BUTTON_TEST_TAG).performTouchInput { click() }
        assertEquals(1, saves)
        assertEquals(1, starts)
        composeRule.mainClock.advanceTimeBy(4_000L)
        notice.assertIsDisplayed()
        composeRule.mainClock.advanceTimeBy(4_100L)
        notice.assertDoesNotExist()
        composeRule.runOnIdle { state.value = state.value.copy(bufferedMillis = 18 * 60_000L + 1_000L) }
        settle()
        notice.assertDoesNotExist()
        assertEquals(1, saveConsumptions)
    }

    /** Oracle: the newest result replaces the previous one and gets its own complete lifetime. */
    @Test
    fun consecutiveSaveAndLiveResultsReplaceRatherThanQueue() {
        composeRule.mainClock.autoAdvance = false
        setPhone(fitToDevice = true)
        settle()
        composeRule.runOnIdle { state.value = state.value.copy(saveState = SaveUiState.Success("first.m4a")) }
        settle()
        composeRule.mainClock.advanceTimeBy(2_000L)
        composeRule.runOnIdle { state.value = state.value.copy(saveState = SaveUiState.Success("second.m4a")) }
        settle()
        composeRule.onNodeWithText("first.m4a", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("second.m4a", substring = true).assertIsDisplayed()
        composeRule.mainClock.advanceTimeBy(2_000L)
        composeRule.onScreenTag(SUCCESS_NOTICE_TEST_TAG).assertIsDisplayed()
        composeRule.runOnIdle {
            state.value = state.value.copy(forwardRecordingState = ForwardRecordingUiState.Success("latest.aac", 4096))
        }
        settle()
        composeRule.onNodeWithText("second.m4a", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("latest.aac", substring = true).assertIsDisplayed()
        assertEquals(2, saveConsumptions)
        assertEquals(1, forwardConsumptions)
        composeRule.mainClock.advanceTimeBy(4_100L)
        composeRule.onScreenTag(SUCCESS_NOTICE_TEST_TAG).assertDoesNotExist()
    }

    /** Oracle: a stale Live success re-emitted while Live restarts leaves as soon as recording begins. */
    @Test
    fun startingLiveAgainRetiresThePreviousTip() {
        composeRule.mainClock.autoAdvance = false
        setPhone(fitToDevice = true)
        settle()
        composeRule.runOnIdle {
            state.value = state.value.copy(forwardRecordingState = ForwardRecordingUiState.Success("old.aac", 4096))
        }
        settle()
        composeRule.onScreenTag(SUCCESS_NOTICE_TEST_TAG).assertIsDisplayed()
        composeRule.runOnIdle { state.value = state.value.copy(forwardRecordingState = ForwardRecordingUiState.Recording("new.aac", 0L)) }
        settle()
        composeRule.onScreenTag(SUCCESS_NOTICE_TEST_TAG).assertDoesNotExist()
        // A save made while Live keeps running still shows its own tip.
        composeRule.runOnIdle { state.value = state.value.copy(saveState = SaveUiState.Success("during-live.m4a")) }
        settle()
        composeRule.onNodeWithText("during-live.m4a", substring = true).assertIsDisplayed()
    }

    /** Oracle: only consumed identities are saved; an active notice is not restored after rotation. */
    @Test
    fun activeSuccessDoesNotReplayAfterStateRestoration() {
        composeRule.mainClock.autoAdvance = false
        val restoration = StateRestorationTester(composeRule)
        setPhone(fitToDevice = true, restoration = restoration)
        settle()
        composeRule.runOnIdle { state.value = state.value.copy(saveState = SaveUiState.Success("saved.m4a")) }
        settle()
        composeRule.onScreenTag(SUCCESS_NOTICE_TEST_TAG).assertIsDisplayed()
        // The tester only disposes the old content on a recomposition, which a stopped clock never runs.
        composeRule.mainClock.autoAdvance = true
        restoration.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()
        composeRule.onScreenTag(SUCCESS_NOTICE_TEST_TAG).assertDoesNotExist()
        assertEquals(1, saveConsumptions)
    }

    /** Oracle: acknowledgement reaches the state owner before leaving, even before the 4s timeout. */
    @Test
    fun consumedSuccessDoesNotReplayWhenReturningToTab() {
        composeRule.mainClock.autoAdvance = false
        acknowledgeSuccess = true
        setPhone(fitToDevice = true)
        settle()
        composeRule.runOnIdle { state.value = state.value.copy(forwardRecordingState = ForwardRecordingUiState.Success("saved.aac", 4096)) }
        settle()
        composeRule.onScreenTag(SUCCESS_NOTICE_TEST_TAG).assertIsDisplayed()
        assertEquals(ForwardRecordingUiState.Idle, state.value.forwardRecordingState)
        composeRule.runOnIdle { dashboardVisible.value = false }
        settle()
        composeRule.runOnIdle { dashboardVisible.value = true }
        settle()
        composeRule.onScreenTag(SUCCESS_NOTICE_TEST_TAG).assertDoesNotExist()
        assertEquals(1, forwardConsumptions)
    }

    /** Oracle: on a short viewport the overlay sits above tabs without moving scrolling controls. */
    @Test
    fun unpinnedSuccessFloatsAboveTabsAndLeavesScrollPositionAlone() {
        composeRule.mainClock.autoAdvance = false
        setPhone(width = 360.dp, height = 420.dp, fitToDevice = true)
        settle()
        composeRule.onNodeWithTag(FORWARD_START_BUTTON_TEST_TAG).bringIntoView()
        val before = composeRule.onNodeWithTag(FORWARD_START_BUTTON_TEST_TAG).getUnclippedBoundsInRoot()
        composeRule.runOnIdle { state.value = state.value.copy(saveState = SaveUiState.Success("saved.m4a")) }
        settle()
        val notice = composeRule.onScreenTag(SUCCESS_NOTICE_TEST_TAG)
        notice.assertIsDisplayed()
        assertEquals(before, composeRule.onNodeWithTag(FORWARD_START_BUTTON_TEST_TAG).getUnclippedBoundsInRoot())
        assertTrue(notice.getUnclippedBoundsInRoot().bottom <=
            composeRule.onNodeWithTag(FLOATING_BOTTOM_BAR_TEST_TAG).getUnclippedBoundsInRoot().top)
        composeRule.onNodeWithTag(FORWARD_START_BUTTON_TEST_TAG).performTouchInput { click() }
        assertEquals(1, starts)
    }

    /**
     * Oracle: the four frames of the approved reference, driven from the real mapper. Fails if a
     * state shows another state's title/explanation, if Save's enabled state or caption does not
     * follow the real buffer, if the switch position or its state colour (green/amber/neutral,
     * sampled from the rendered border) is wrong, or if the REMOVE BEFORE FLIGHT tag is on the panel
     * while recording (or missing while off).
     */
    @Test
    fun fourReferenceStatesRenderTheirRealState() {
        composeRule.mainClock.autoAdvance = false
        state.value = fixture(CaptureState.Recording, 18, level = 0.62f)
        setPhone(height = 900.dp)
        settle()

        // 1. Recording with 18 min buffered.
        assertTitle(R.string.dashboard_state_recording_title)
        assertShown(str(R.string.dashboard_state_recording_sub))
        assertShown(str(R.string.dashboard_switch_warning))
        assertTimeAndCapacity("18:00", "/ 30:00")
        assertSave(enabled = true, caption = str(R.string.dashboard_save_caption_last_min, 18))
        assertSwitch(on = true, border = AvionicsGreen)
        composeRule.onNodeWithText(rbfText()).assertDoesNotExist()

        // 2. Paused: another app holds the microphone (the only pause cause in production).
        state.value = fixture(CaptureState.Paused, 18)
        settle()
        assertTitle(R.string.dashboard_state_paused_title)
        assertShown(str(R.string.dashboard_state_paused_sub))
        assertShown(str(R.string.dashboard_paused_explanation))
        assertTimeAndCapacity("18:00", "/ 30:00")
        assertSave(enabled = true, caption = str(R.string.dashboard_save_caption_last_min, 18))
        assertSwitch(on = true, border = CautionAmber)

        // 3. Recording, nothing buffered yet.
        state.value = fixture(CaptureState.Recording, 0, level = 0.2f)
        settle()
        assertTimeAndCapacity("00:00", "/ 30:00")
        assertSave(enabled = false, caption = str(R.string.dashboard_panel_save_caption_no_audio))

        // 4. Off: standby, tag on the panel, nothing in memory.
        state.value = fixture(CaptureState.Idle, 0)
        settle()
        assertTitle(R.string.dashboard_state_idle_title)
        assertShown(str(R.string.dashboard_idle_empty_explanation))
        assertSave(enabled = false, caption = str(R.string.dashboard_panel_save_caption_no_audio))
        assertSwitch(on = false, border = TextMuted)
        composeRule.onNodeWithText(rbfText()).assertExists()
    }

    private fun rbfText() = str(R.string.dashboard_rbf_tag).uppercase()

    private fun assertTitle(titleRes: Int) =
        composeRule.onNodeWithText(str(titleRes).uppercase()).apply { performScrollTo(); assertIsDisplayed() }

    private fun assertShown(text: String) =
        composeRule.onNodeWithText(text).apply { performScrollTo(); assertIsDisplayed() }

    private fun assertTimeAndCapacity(time: String, capacity: String) {
        val node = composeRule.onScreenTag(MEMORY_TIME_TEST_TAG)
        node.performScrollTo()
        assertEquals(time, node.textLayout().layoutInput.text.text)
        composeRule.onNodeWithText(capacity).assertIsDisplayed()
    }

    private fun assertSave(enabled: Boolean, caption: String) {
        val save = composeRule.onNodeWithTag(SAVE_BUTTON_TEST_TAG)
        // The 900dp reference viewport pins Save outside the panel's scroll container.
        if (enabled) save.assertIsEnabled() else save.assertIsNotEnabled()
        assertEquals(
            caption,
            composeRule.onScreenTag(SAVE_CAPTION_TEST_TAG).textLayout().layoutInput.text.text,
        )
    }

    private fun assertSwitch(on: Boolean, border: Color) {
        val node = composeRule.onScreenTag(ENGINE_SWITCH_TEST_TAG)
        node.performScrollTo()
        if (on) node.assertIsOn() else node.assertIsOff()
        val pixels = node.captureToImage().toPixelMap()
        val sample = pixels[1, pixels.height / 2] // inside the 2dp state-coloured frame
        assertTrue(
            "switch frame colour $sample is not the expected state colour $border",
            (sample.red - border.red).absoluteValue < 0.03f &&
                (sample.green - border.green).absoluteValue < 0.03f &&
                (sample.blue - border.blue).absoluteValue < 0.03f,
        )
    }

    // ---- 360x640dp, 200% text, six locales -------------------------------------------------

    /**
     * Oracle: at the smallest supported window and the largest text scale, in every shipped locale,
     * SAVE is whole and reachable: its title is one unbroken line without visual overflow and sits
     * inside the button, its caption and Live's caption never break inside a word and stay inside
     * their buttons, the button is clear of the floating bar after scrolling, every control meets
     * the 48dp target, and the screen has exactly one scroll viewport. Run for an armed Save and a
     * disabled one, since the two use different second lines.
     */
    @Test
    fun saveAndLiveAreWholeAndReachableAt200PercentInEverySupportedLocale() {
        fontScale.floatValue = 2f
        setPhone()
        val locales = listOf("en", "pt-BR", "es", "fr", "de", "it").map(Locale::forLanguageTag)
        val states = listOf(
            "armed" to fixture(CaptureState.Paused, 18),
            "no audio" to fixture(CaptureState.Paused, 0),
            "exporting" to fixture(CaptureState.Paused, 18, save = SaveUiState.Exporting),
        )
        for (tag in locales) {
            for ((name, ui) in states) {
                composeRule.runOnIdle { locale.value = tag; state.value = ui }
                composeRule.waitForIdle()
                val case = "${tag.toLanguageTag()}/$name"
                assertSaveWhole(case)
                assertLiveWhole(case)
                assertSingleScrollViewport(case)
                assertAllTextWhole(case)
            }
        }
    }

    private fun assertSaveWhole(case: String) {
        val save = composeRule.onNodeWithTag(SAVE_BUTTON_TEST_TAG)
        save.bringIntoView()
        save.assertIsDisplayed()
        val root = composeRule.onRoot().getUnclippedBoundsInRoot()
        val box = save.getUnclippedBoundsInRoot()
        // The striped frame is 8dp wider than the face on every side; it is what must stay whole.
        val frame = composeRule.onScreenTag(SAVE_FRAME_TEST_TAG).getUnclippedBoundsInRoot()
        assertTrue("$case: Save frame leaves the window: $frame vs $root", frame.left >= root.left && frame.right <= root.right)
        assertClearOfBar("$case: Save frame", frame.bottom)
        assertTrue("$case: Save is under 48dp tall: ${box.bottom - box.top}", box.bottom - box.top >= 48.dp)

        val title = composeRule.onScreenTag(SAVE_TITLE_TEST_TAG)
        val titleLayout = title.textLayout()
        assertTrue(
            "$case: SAVE title must be one line, no overflow: lines=${titleLayout.lineCount} " +
                "overflow=${titleLayout.hasVisualOverflow} size=${titleLayout.size}",
            titleLayout.lineCount == 1 && !titleLayout.hasVisualOverflow && !titleLayout.didOverflowWidth,
        )
        assertInside("$case: SAVE title", title.getUnclippedBoundsInRoot(), box)

        val caption = composeRule.onScreenTag(SAVE_CAPTION_TEST_TAG)
        assertNoMidWordBreak("$case: Save caption", caption.textLayout())
        val captionBounds = caption.getUnclippedBoundsInRoot()
        assertInside("$case: Save caption", captionBounds, box)
        val face = composeRule.onScreenTag(SAVE_FACE_TEST_TAG).getUnclippedBoundsInRoot()
        // 8dp dark lip + 6dp clear space; allow 1dp for raster/rounding at device density.
        assertTrue("$case: caption touches Save's lower lip: ${face.bottom - captionBounds.bottom}",
            face.bottom - captionBounds.bottom >= 13.dp)
    }

    private fun assertLiveWhole(case: String) {
        val live = composeRule.onNodeWithTag(FORWARD_START_BUTTON_TEST_TAG)
        live.performScrollTo()
        live.assertIsDisplayed()
        val box = live.getUnclippedBoundsInRoot()
        val root = composeRule.onRoot().getUnclippedBoundsInRoot()
        assertTrue("$case: Live leaves the window: $box", box.left >= root.left && box.right <= root.right)
        assertClearOfBar("$case: Live", box.bottom)
        assertTrue("$case: Live is under 48dp tall", box.bottom - box.top >= 48.dp)
        val label = composeRule.onNodeWithText(str(R.string.dashboard_panel_live_label).uppercase(), useUnmergedTree = true)
        assertNoMidWordBreak("$case: Live label", label.textLayout())
        val caption = composeRule.onNodeWithText(str(R.string.dashboard_panel_live_caption_idle), useUnmergedTree = true)
        assertNoMidWordBreak("$case: Live caption", caption.textLayout())
        assertInside("$case: Live caption", caption.getUnclippedBoundsInRoot(), box)

        val switchBox = composeRule.onScreenTag(ENGINE_SWITCH_TEST_TAG)
            .apply { performScrollTo() }.getUnclippedBoundsInRoot()
        assertTrue(
            "$case: switch target under 48dp: $switchBox",
            switchBox.bottom - switchBox.top >= 48.dp && switchBox.right - switchBox.left >= 48.dp,
        )
        assertTrue("$case: switch leaves the window", switchBox.right <= root.right)
    }

    private fun assertSingleScrollViewport(case: String) {
        val scrollables = composeRule
            .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            .fetchSemanticsNodes()
        assertEquals("$case: the dashboard must have exactly one vertical scroll viewport", 1, scrollables.size)
    }

    private fun assertClearOfBar(what: String, bottom: Dp) {
        val barTop = composeRule.onNodeWithTag(FLOATING_BOTTOM_BAR_TEST_TAG).getUnclippedBoundsInRoot().top
        assertTrue("$what is under the floating bar: bottom=$bottom barTop=$barTop", bottom <= barTop)
    }

    private fun assertInside(what: String, inner: androidx.compose.ui.unit.DpRect, outer: androidx.compose.ui.unit.DpRect) {
        assertTrue(
            "$what is clipped by its button: $inner not inside $outer",
            inner.left >= outer.left && inner.right <= outer.right && inner.top >= outer.top && inner.bottom <= outer.bottom,
        )
    }

    private fun assertNoMidWordBreak(what: String, layout: TextLayoutResult) = assertTextWhole(what, layout)

    /**
     * Every text node of the dashboard's content area (unmerged tree: the chassis titles, plate,
     * VU header, readout, notes, Save and Live texts) is whole: no overflow and no break inside a
     * word. This is what the Save/Live-only checks above cannot see.
     */
    private fun assertAllTextWhole(case: String) {
        val nodes = composeRule.onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult) and
                hasAnyAncestor(hasTestTag(APP_CONTENT_TEST_TAG)),
            useUnmergedTree = true,
        )
        val count = nodes.fetchSemanticsNodes().size
        assertTrue("$case: expected the dashboard's text nodes, found $count", count >= 10)
        for (i in 0 until count) {
            val results = mutableListOf<TextLayoutResult>()
            nodes[i].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            results.firstOrNull()?.let { assertTextWhole("$case: text #$i", it) }
        }
    }

    /**
     * Oracle: at 360x640dp and 200% text in all six locales, active Live recording keeps its stop
     * title ("SAVE & END" / "SPEICHERN & BEENDEN" / ...), Save's live caption ("Saving live") and
     * the free-cap countdown (`pro_remaining`) whole, inside their buttons and clear of the bar.
     * Runs on a manual clock because the active Live lamp pulses continuously (`PulsingDot`).
     */
    @Test
    fun liveRecordingIsWholeAndReachableAt200PercentInEverySupportedLocale() {
        composeRule.mainClock.autoAdvance = false
        fontScale.floatValue = 2f
        setPhone()
        val locales = listOf("en", "pt-BR", "es", "fr", "de", "it").map(Locale::forLanguageTag)
        val states = listOf(
            "live" to fixture(
                CaptureState.Paused,
                18,
                forward = ForwardRecordingUiState.Recording("live.aac", elapsedMillis = 74_000L),
            ),
            "live free cap" to fixture(
                CaptureState.Paused,
                18,
                forward = ForwardRecordingUiState.Recording(
                    "live.aac",
                    elapsedMillis = 115L * 60_000L,
                    freeRemainingMillis = 5L * 60_000L,
                ),
            ),
        )
        for (tag in locales) {
            for ((name, ui) in states) {
                composeRule.runOnIdle { locale.value = tag; state.value = ui }
                settle()
                val case = "${tag.toLanguageTag()}/$name"
                val save = composeRule.onNodeWithTag(SAVE_BUTTON_TEST_TAG)
                save.assertIsNotEnabled()
                assertEquals(
                    str(R.string.dashboard_panel_save_caption_live),
                    composeRule.onScreenTag(SAVE_CAPTION_TEST_TAG)
                        .textLayout().layoutInput.text.text,
                )
                assertSaveWhole(case)

                val live = composeRule.onNodeWithTag(FORWARD_STOP_BUTTON_TEST_TAG)
                live.bringIntoView()
                live.assertIsDisplayed()
                val box = live.getUnclippedBoundsInRoot()
                val root = composeRule.onRoot().getUnclippedBoundsInRoot()
                assertTrue("$case: Live stop leaves the window: $box", box.left >= root.left && box.right <= root.right)
                assertClearOfBar("$case: Live stop", box.bottom)
                assertTrue("$case: Live stop is under 48dp tall", box.bottom - box.top >= 48.dp)

                val stopTitle = composeRule.onNodeWithText(
                    str(R.string.dashboard_panel_live_stop_label).uppercase(),
                    useUnmergedTree = true,
                )
                assertNoMidWordBreak("$case: Live stop label", stopTitle.textLayout())
                assertInside("$case: Live stop label", stopTitle.getUnclippedBoundsInRoot(), box)

                val expectedCaption = if (name == "live free cap") {
                    str(R.string.pro_remaining, "05:00")
                } else {
                    str(R.string.dashboard_panel_live_caption_recording, "01:14")
                }
                val liveCaption = composeRule.onNodeWithText(expectedCaption, useUnmergedTree = true)
                assertNoMidWordBreak("$case: Live caption", liveCaption.textLayout())
                assertInside("$case: Live caption", liveCaption.getUnclippedBoundsInRoot(), box)

                assertSingleScrollViewport(case)
                assertAllTextWhole(case)
            }
        }
    }

    /**
     * Oracle: chassis status titles ("ENREGISTREMENT", "REGISTRAZIONE", "PAUSADO"...) are whole in
     * every state and locale at 360x640dp and 200% text. Recording has an infinite pulse, so this
     * runs on a manual clock.
     */
    @Test
    fun chassisTextIsWholeAt200PercentInEveryStateAndLocale() {
        composeRule.mainClock.autoAdvance = false
        fontScale.floatValue = 2f
        setPhone()
        val states = mapOf(
            "recording" to fixture(CaptureState.Recording, 18, level = 0.4f),
            "paused" to fixture(CaptureState.Paused, 18),
            "idle" to fixture(CaptureState.Idle, 0),
            "error" to fixture(
                CaptureState.Error(cc.machado.audioblackbox.audio.CaptureErrorReason.AUDIO_RECORD_INIT_FAILED, "x"), 0,
            ),
            "300 min" to DashboardViewModel.mapUiState(
                CaptureState.Paused, 300L * 60_000L, 300, SaveUiState.Idle,
            ),
        )
        for (tag in listOf("en", "pt-BR", "es", "fr", "de", "it").map(Locale::forLanguageTag)) {
            for ((name, ui) in states) {
                composeRule.runOnIdle { locale.value = tag; state.value = ui }
                settle()
                assertAllTextWhole("${tag.toLanguageTag()}/$name")
            }
        }
    }

    /**
     * Negative control (AGENTS.md §2): the whole-text oracle must be able to fail. A word forced
     * into a too-narrow slot has to be rejected by the very same [assertTextWhole].
     */
    @Test
    fun wholeTextOracleRejectsAWordBrokenAcrossLines() {
        var layout: TextLayoutResult? = null
        composeRule.setContent {
            val measurer = rememberTextMeasurer()
            layout = measurer.measure(AnnotatedString("ENREGISTREMENT"), constraints = Constraints(maxWidth = 60))
        }
        val broken = checkNotNull(layout)
        assertTrue("fixture must really break the word: lines=${broken.lineCount}", broken.lineCount > 1)
        val failure = assertThrows(AssertionError::class.java) { assertTextWhole("control", broken) }
        assertTrue(failure.message.orEmpty().contains("inside a word"))
    }

    // ---- REMOVE BEFORE FLIGHT regression ---------------------------------------------------

    /** Oracle: changing from ready/empty/full to real progress never changes Save's measured
     * height, at either phone width and any tested font scale/locale. Progress has a range but
     * no live region, and the caption uses the locale's percent formatter. */
    @Test
    fun saveProgressKeepsHeightAndExposesRangeWithoutLiveAnnouncements() {
        setPhone(width = 360.dp, height = 900.dp, fitToDevice = true)
        for (width in listOf(360.dp, 411.dp)) {
            for (language in listOf("en", "pt-BR", "es", "fr", "de", "it")) {
                for (scale in listOf(1f, 1.3f, 2f)) {
                    composeRule.runOnIdle {
                        phoneWidth.value = width
                        locale.value = Locale.forLanguageTag(language)
                        fontScale.floatValue = scale
                        state.value = fixture(CaptureState.Paused, 18)
                    }
                    val case = "$width / $language / $scale"
                    composeRule.waitForIdle()
                    fun saveHeight(): Float {
                        val b = composeRule.onScreenTag(SAVE_FRAME_TEST_TAG).getUnclippedBoundsInRoot()
                        return (b.bottom - b.top).value
                    }
                    val height = saveHeight()
                    for (percent in listOf(0, 42, 99, 100)) {
                        composeRule.runOnIdle {
                            state.value = fixture(CaptureState.Paused, 18, save = SaveUiState.Exporting)
                                .copy(saveProgress = percent)
                        }
                        composeRule.waitForIdle()
                        assertEquals("$case / $percent: Save changed height", height, saveHeight(), 1f)
                        val bar = composeRule.onScreenTag(SAVE_PROGRESS_TEST_TAG)
                        bar.assert(SemanticsMatcher.expectValue(
                            SemanticsProperties.ProgressBarRangeInfo,
                            androidx.compose.ui.semantics.ProgressBarRangeInfo(percent / 100f, 0f..1f),
                        ))
                        bar.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
                        // The merged button is the node TalkBack reads, so it must carry the range too.
                        composeRule.onNodeWithTag(SAVE_BUTTON_TEST_TAG)
                            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
                            .assert(SemanticsMatcher.expectValue(
                                SemanticsProperties.ProgressBarRangeInfo,
                                androidx.compose.ui.semantics.ProgressBarRangeInfo(percent / 100f, 0f..1f),
                            ))
                        val expected = str(R.string.dashboard_panel_save_caption_saving) + " " +
                            java.text.NumberFormat.getPercentInstance(locale.value).format(percent / 100.0)
                        val caption = composeRule.onScreenTag(SAVE_CAPTION_TEST_TAG).textLayout()
                        assertEquals(expected, caption.layoutInput.text.text)
                        for (line in 0 until caption.lineCount) {
                            assertTrue("$case: caption clipped", caption.getLineRight(line) <= caption.size.width + 1f)
                            assertTrue("$case: caption clipped vertically", caption.getLineBottom(line) <= caption.size.height + 1f)
                        }
                    }
                    for (minutes in listOf(0, 18, 30)) {
                        composeRule.runOnIdle { state.value = fixture(CaptureState.Paused, minutes) }
                        composeRule.waitForIdle()
                        assertEquals("$case / $minutes: idle Save changed height", height, saveHeight(), 1f)
                        composeRule.onScreenTag(SAVE_PROGRESS_TEST_TAG).assertDoesNotExist()
                    }
                }
            }
        }
    }

    /**
     * Oracle (PR #284/#320 behaviour kept by #543): with the recorder off the tag is on the panel
     * directly below status and above MemoryWell, and (a) its accessibility action arms the
     * recorder exactly once, (b) a real pull past the threshold arms it exactly once, and (c) the
     * tag is a true overlay over the VU well: in Idle it sits within the VU well's bounds, and
     * transitioning to Recording removes the tag from composition without changing the VU well's
     * size and its slot immediately after status, with MemoryWell still below it.
     */
    @Test
    fun removeBeforeFlightTagStillArmsByActionAndPullAndStaysAnOverlay() {
        composeRule.mainClock.autoAdvance = false
        state.value = fixture(CaptureState.Idle, 0)
        setPhone(height = 900.dp)
        settle()

        val tag = composeRule.onNodeWithText(rbfText())
        tag.assertIsDisplayed()
        val tagBounds = tag.getUnclippedBoundsInRoot()
        val vuBoundsIdle = composeRule.onScreenTag(VU_WELL_TEST_TAG)
            .getUnclippedBoundsInRoot()
        val memoryBoundsIdle = composeRule.onScreenTag(MEMORY_WELL_TEST_TAG)
            .getUnclippedBoundsInRoot()
        val statusBoundsIdle = composeRule.onScreenTag(STATUS_WELL_TEST_TAG)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "RBF tag must overlay the VU well rather than occupy its own slot: tag=$tagBounds, vu=$vuBoundsIdle",
            tagBounds.top >= vuBoundsIdle.top && tagBounds.bottom <= vuBoundsIdle.bottom,
        )
        assertTrue(
            "RBF tag must sit above MemoryWell in Idle: tag=$tagBounds, memory=$memoryBoundsIdle",
            tagBounds.bottom <= memoryBoundsIdle.top,
        )

        // (a) accessibility action.
        val label = str(R.string.dashboard_rbf_remove_action)
        val action = tag.fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == label }
        composeRule.runOnUiThread { assertTrue(action.action()) }
        assertEquals("accessibility action must arm exactly once", 1, toggles)

        // (b) drag pull, well past the 72dp threshold.
        tag.performTouchInput {
            swipe(center, Offset(center.x, center.y + 260.dp.toPx()), durationMillis = 200)
        }
        settle()
        assertEquals("a pull must arm exactly once more", 2, toggles)

        // (c) transitioning to Recording removes the tag without altering the VU well's height.
        composeRule.runOnIdle { state.value = fixture(CaptureState.Recording, 0, level = 0.2f) }
        settle()
        composeRule.onNodeWithText(rbfText()).assertDoesNotExist()
        val vuBoundsRecording = composeRule.onScreenTag(VU_WELL_TEST_TAG)
            .getUnclippedBoundsInRoot()
        val memoryBoundsRecording = composeRule.onScreenTag(MEMORY_WELL_TEST_TAG)
            .getUnclippedBoundsInRoot()
        val vuHeightIdle = vuBoundsIdle.bottom - vuBoundsIdle.top
        val vuHeightRecording = vuBoundsRecording.bottom - vuBoundsRecording.top
        assertTrue(
            "VU well height changed when RBF tag left composition: idle=$vuHeightIdle, recording=$vuHeightRecording",
            (vuHeightIdle - vuHeightRecording).value.absoluteValue <= 1f,
        )
        assertTrue(
            "Recording must keep VU above MemoryWell: memory=$memoryBoundsRecording, vu=$vuBoundsRecording",
            vuBoundsRecording.bottom <= memoryBoundsRecording.top,
        )
        val statusBoundsRecording = composeRule.onScreenTag(STATUS_WELL_TEST_TAG)
            .getUnclippedBoundsInRoot()
        // Status explanations can have different line counts. Position within the chassis order
        // must be identical: same gap after status and before memory, same horizontal bounds.
        assertEquals((vuBoundsIdle.top - statusBoundsIdle.bottom).value,
            (vuBoundsRecording.top - statusBoundsRecording.bottom).value, 1f)
        assertEquals((memoryBoundsIdle.top - vuBoundsIdle.bottom).value,
            (memoryBoundsRecording.top - vuBoundsRecording.bottom).value, 1f)
        assertEquals(vuBoundsIdle.left.value, vuBoundsRecording.left.value, 1f)
        assertEquals(vuBoundsIdle.right.value, vuBoundsRecording.right.value, 1f)
    }

    /**
     * Oracle (#284): while held mid-drag over the memory readout, the tag paints over the chassis
     * rather than disappearing under its clipped Surface. The next test covers what is outside the
     * panel. The pointer is cancelled afterwards.
     */
    @Test
    fun draggedRemoveBeforeFlightTagPaintsOverTheMemoryWell() {
        state.value = fixture(CaptureState.Idle, 0)
        setPhone(height = 900.dp)
        val tag = composeRule.onNodeWithText(rbfText())
        val tagBounds = tag.fetchSemanticsNode().boundsInRoot
        val memoryBounds = composeRule.onNodeWithTag(MEMORY_TIME_TEST_TAG).fetchSemanticsNode().boundsInRoot
        val dy = memoryBounds.center.y - tagBounds.center.y
        // An empty strip of the tag (right end, past the text), as it will be after the move.
        val probe = Offset(tagBounds.right - 6f, memoryBounds.center.y)
        tag.performTouchInput {
            down(center)
            moveBy(Offset(0f, 24f))
            moveBy(Offset(0f, dy - 24f))
        }
        composeRule.waitForIdle()
        val pixels = composeRule.onRoot().captureToImage().toPixelMap()
        val c = pixels[probe.x.toInt(), probe.y.toInt()]
        tag.performTouchInput { cancel() }
        assertTrue(
            "the dragged tag must paint over the memory well; pixel there is $c (expected tag red #B91C1C)",
            c.red > 0.6f && c.green < 0.25f && c.blue < 0.25f,
        )
        assertEquals("a cancelled drag must not arm the recorder", 0, toggles)
    }

    /**
     * Oracle (owner report, 2026-12-26): the dragged tag is painted over every component it crosses.
     * The pinned Save and Live and the tab bar sit outside the panel's scroll viewport, which used to
     * cut the tag off. After the drag is cancelled the tag is painted at its resting place again.
     */
    @Test
    fun draggedRemoveBeforeFlightTagPaintsOverEveryComponentOfTheWindow() {
        state.value = fixture(CaptureState.Idle, 0)
        setPhone(height = 780.dp, fitToDevice = true)
        val tag = composeRule.onNodeWithText(rbfText())
        val rest = tag.fetchSemanticsNode().boundsInRoot
        fun bounds(testTag: String) = composeRule.onNodeWithTag(testTag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        fun isTagRed(y: Float): Boolean {
            // An empty strip of the tag: its right end, past the text.
            val c = composeRule.onRoot().captureToImage().toPixelMap()[(rest.right - 6f).toInt(), y.toInt()]
            return c.red > 0.6f && c.green < 0.25f && c.blue < 0.25f
        }
        val saveTop = composeRule.onNodeWithTag(SAVE_FRAME_TEST_TAG, useUnmergedTree = true).getUnclippedBoundsInRoot().top
        assertTrue("Save must be pinned outside the scrolling panel for this to test anything", saveTop >= scrollViewportBottom())
        val targets = listOf(
            "the header" to bounds(SCREEN_HEADER_TEST_TAG).center.y,
            "the status well" to bounds(STATUS_WELL_TEST_TAG).center.y,
            "the memory well" to bounds(MEMORY_WELL_TEST_TAG).center.y,
            "Save" to bounds(SAVE_FRAME_TEST_TAG).center.y,
            "Live" to bounds(FORWARD_START_BUTTON_TEST_TAG).center.y,
            "the tab bar" to bounds(FLOATING_BOTTOM_BAR_TEST_TAG).center.y,
        )
        for ((name, y) in targets) {
            assertTrue("$name must not be tag red before the drag", !isTagRed(y))
            tag.performTouchInput {
                down(center)
                moveBy(Offset(0f, if (y > rest.center.y) 24f else -24f))
                moveBy(Offset(0f, y - rest.center.y - if (y > rest.center.y) 24f else -24f))
            }
            composeRule.waitForIdle()
            val painted = isTagRed(y)
            val leftBehind = isTagRed(rest.center.y)
            tag.performTouchInput { cancel() }
            composeRule.waitForIdle()
            assertTrue("the dragged tag must paint over $name", painted)
            if (kotlin.math.abs(y - rest.center.y) > rest.height) {
                assertTrue("the tag must not also be painted where it came from ($name)", !leftBehind)
            }
            assertTrue("the tag must be back on the panel after $name", isTagRed(rest.center.y))
        }
        assertEquals("a cancelled drag must not arm the recorder", 0, toggles)
    }

    private fun assertTextsWholeIn(tag: String, case: String, count: Int) {
        val nodes = composeRule.onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult) and hasAnyAncestor(hasTestTag(tag)),
            useUnmergedTree = true,
        )
        nodes.assertCountEquals(count)
        val area = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val texts = nodes.fetchSemanticsNodes()
        for (i in 0 until count) {
            assertTextWhole("$case: text #$i", nodes[i].textLayout())
            // The layout alone cannot see a neighbour drawn over it, nor a text squeezed out of its slot.
            val box = texts[i].boundsInRoot
            assertTrue("$case: text #$i leaves the strip", box.right <= area.right + 1f && box.width >= nodes[i].textLayout().size.width - 1f)
            for (other in texts.drop(i + 1)) assertFalse("$case: text #$i overlaps another", box.deflate(0.5f).overlaps(other.boundsInRoot.deflate(0.5f)))
        }
    }

    private fun SemanticsNodeInteraction.textLayout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        assertTrue("no text layout for node", results.isNotEmpty())
        return results.first()
    }
}

/** A text is whole when every painted line fits and soft wraps occur only between words. */
internal fun assertTextWhole(what: String, layout: TextLayoutResult) {
    val text = layout.layoutInput.text.text
    for (line in 0 until layout.lineCount) {
        // `didOverflowWidth` can be true when Compose wraps a paragraph at a legal word boundary;
        // inspect the painted line instead of rejecting that valid multi-line layout.
        val left = layout.getLineLeft(line)
        val right = layout.getLineRight(line)
        assertTrue(
            "$what clips line $line horizontally: [$left,$right] outside [0,${layout.size.width}] for \"$text\"",
            left >= -1f && right <= layout.size.width + 1f && !layout.isLineEllipsized(line),
        )
    }
    for (line in 0 until layout.lineCount - 1) {
        val end = layout.getLineEnd(line)
        val ok = end in 1 until text.length &&
            (text[end - 1].isWhitespace() || text[end].isWhitespace() || text[end - 1] in "-\u2013\u00B7")
        assertTrue("$what breaks inside a word at $end: \"$text\"", ok)
    }
}
