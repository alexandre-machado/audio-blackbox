package cc.machado.audioblackbox.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.os.LocaleList
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cc.machado.audioblackbox.R
import cc.machado.audioblackbox.BuildConfig
import cc.machado.audioblackbox.measurement.MemoryMeasurementController
import cc.machado.audioblackbox.ui.theme.CockpitSlate
import cc.machado.audioblackbox.ui.theme.CautionAmber
import cc.machado.audioblackbox.ui.settings.SettingsScreen
import org.junit.Assume.assumeTrue
import java.util.Locale
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Renders each destination on the CI emulator and writes a PNG of it, so a reviewer can *look* at
 * the screens from a pull request instead of needing the repo owner's phone (issue #78's owner
 * decision comment: assertions say pass/fail, they do not show a picture).
 *
 * These are captures, not golden-image comparisons. Nothing here fails on a pixel difference and
 * there are no goldens to maintain or to rot -- the only thing asserted is that a non-empty image
 * was actually produced and written, so a silently missing screenshot cannot pass as success.
 * `scripts/ci/run-instrumented-tier.sh` pulls the directory off the emulator and the workflow
 * uploads it as the `screen-captures` artifact.
 *
 * Two window sizes are captured: the emulator's own, which is what the app really looks like, and
 * the fixed compact window `ScreenLayoutTest` asserts in, which is what those assertions actually
 * saw -- useful precisely when one of them fails.
 */
@RunWith(AndroidJUnit4::class)
class ScreenshotCaptureTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test fun bannerLiveRegionExistsBeforeTextAndChangesWhenNoticeArrives() {
        var entry by mutableStateOf<cc.machado.audioblackbox.notice.NoticeEntry?>(null)
        composeRule.setContent {
            cc.machado.audioblackbox.ui.theme.AudioBlackboxTheme {
                CockpitNoticeRegion(entry, onView = {})
            }
        }
        val region = composeRule.onNodeWithTag("cockpitNoticeRegion", useUnmergedTree = true)
        assertEquals(LiveRegionMode.Polite,
            region.fetchSemanticsNode().config[SemanticsProperties.LiveRegion])
        region.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
        composeRule.onNodeWithTag("cockpitNoticeBanner").assertDoesNotExist()
        composeRule.runOnIdle { entry = cc.machado.audioblackbox.notice.NoticeEntry(
            cc.machado.audioblackbox.notice.NoticeType.MEMORY_CUT, 1_000L, true) }
        composeRule.onNodeWithTag("cockpitNoticeBanner").assertExists()
        assertEquals(LiveRegionMode.Polite,
            composeRule.onNodeWithTag("cockpitNoticeRegion", useUnmergedTree = true)
                .fetchSemanticsNode()
                .config[SemanticsProperties.LiveRegion])
        assertEquals(listOf(composeRule.activity.getString(R.string.notice_banner_cd,
            composeRule.activity.getString(R.string.notice_new_in_avionics))),
            composeRule.onNodeWithTag("cockpitNoticeRegion", useUnmergedTree = true)
                .fetchSemanticsNode().config[SemanticsProperties.ContentDescription])
    }

    @Test fun existingLogKeepsViewLogActionWithoutAcknowledgement() {
        var views = 0
        var acknowledgements = 0
        composeRule.setContent {
            cc.machado.audioblackbox.ui.theme.AudioBlackboxTheme {
                AvionicsNoticesCard(listOf(cc.machado.audioblackbox.notice.NoticeEntry(
                    cc.machado.audioblackbox.notice.NoticeType.ERROR_LOG, 1_000L, false)),
                    onAcknowledge = { acknowledgements++ }, onViewLog = { views++ },
                    onRetrySave = {}, onRetryLive = {})
            }
        }
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.notice_view_log))
            .performClick()
        assertEquals(1, views)
        assertEquals(0, acknowledgements)
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.notice_understood))
            .assertDoesNotExist()
    }

    @Test fun failedSaveAndLiveCanBeRetriedOrAcknowledged() {
        var type by mutableStateOf(cc.machado.audioblackbox.notice.NoticeType.SAVE_FAILED)
        var retries = 0
        var acknowledged: cc.machado.audioblackbox.notice.NoticeType? = null
        composeRule.setContent {
            cc.machado.audioblackbox.ui.theme.AudioBlackboxTheme {
                AvionicsNoticesCard(listOf(cc.machado.audioblackbox.notice.NoticeEntry(
                    type, 1_000L, false)),
                    onAcknowledge = { acknowledged = it }, onViewLog = {},
                    onRetrySave = { retries++ }, onRetryLive = { retries++ },
                    canRetrySave = true)
            }
        }
        for (kind in listOf(cc.machado.audioblackbox.notice.NoticeType.SAVE_FAILED,
                cc.machado.audioblackbox.notice.NoticeType.LIVE_FAILED)) {
            composeRule.runOnIdle { type = kind; retries = 0; acknowledged = null }
            composeRule.onNodeWithText(composeRule.activity.getString(
                R.string.dashboard_error_action_retry)).performClick()
            assertEquals("$kind retry", 1, retries)
            assertEquals("$kind retry must preserve notice", null, acknowledged)
            composeRule.onNodeWithText(composeRule.activity.getString(R.string.notice_understood))
                .performClick()
            assertEquals(kind, acknowledged)
        }
    }

    @Test
    fun tappingCockpitBannerOpensAvionics() {
        val entry = cc.machado.audioblackbox.notice.NoticeEntry(
            cc.machado.audioblackbox.notice.NoticeType.MEMORY_CUT, 1_000L, true)
        composeRule.setContent { HarnessApp(Destination.DASHBOARD, noticeBanner = entry) }
        composeRule.onNodeWithTag("cockpitNoticeBanner").performClick()
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.settings_title)).assertExists()
    }

    @Test
    fun unseenLampClearsOnlyAfterNoticesCardIsVisible() {
        val store = object : cc.machado.audioblackbox.notice.NoticePersistence {
            var value = cc.machado.audioblackbox.notice.StoredNotices()
            override fun load() = value
            override fun save(value: cc.machado.audioblackbox.notice.StoredNotices) { this.value = value }
        }
        val center = cc.machado.audioblackbox.notice.NoticeCenter(store)
        center.post(cc.machado.audioblackbox.notice.NoticeType.MEMORY_CUT)
        var selected by mutableStateOf(false)
        composeRule.setContent {
            val snapshot by center.state.collectAsState()
            cc.machado.audioblackbox.ui.theme.AudioBlackboxTheme {
                Box(Modifier.fillMaxSize().background(CockpitSlate)) {
                    SettingsScreen(settingsFixture(), {}, {}, {}, {},
                        notices = snapshot.entries, noticesSelected = selected,
                        onNoticesVisible = center::markCardVisible)
                }
            }
        }
        composeRule.onNodeWithTag("avionicsNoticesCard").assertExists()
        assertTrue("offscreen tab marked notice read", center.state.value.hasUnseen)
        composeRule.runOnIdle { selected = true }
        composeRule.waitForIdle()
        assertFalse("visible card did not clear unseen state", center.state.value.hasUnseen)
    }

    @Test
    fun noticeBannerExpiresAtNormalAndUrgentTimeoutAndDoesNotReplay() {
        val store = object : cc.machado.audioblackbox.notice.NoticePersistence {
            var value = cc.machado.audioblackbox.notice.StoredNotices()
            override fun load() = value
            override fun save(value: cc.machado.audioblackbox.notice.StoredNotices) { this.value = value }
        }
        var now = 1_000_000L
        val center = cc.machado.audioblackbox.notice.NoticeCenter(store) { now }
        var selected by mutableStateOf(true)
        var taps by mutableStateOf(0)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            cc.machado.audioblackbox.ui.theme.AudioBlackboxTheme {
                val controller = rememberNoticeBannerController(center, selected)
                controller.entry?.let { entry ->
                    CockpitNoticeBanner(entry, { controller.dismiss(); taps++ })
                }
            }
        }
        val manager = composeRule.activity.getSystemService(AccessibilityManager::class.java)
        fun timeout(base: Int) = manager.getRecommendedTimeoutMillis(base,
            AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS).toLong()
        composeRule.runOnIdle { center.post(cc.machado.audioblackbox.notice.NoticeType.MEMORY_CUT) }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("cockpitNoticeBanner").assertExists()
        composeRule.mainClock.advanceTimeBy(timeout(6_000) + 100)
        composeRule.onNodeWithTag("cockpitNoticeBanner").assertDoesNotExist()

        for (urgent in listOf(cc.machado.audioblackbox.notice.NoticeType.SAVE_FAILED,
            cc.machado.audioblackbox.notice.NoticeType.ENCODER_FAILED)) {
            composeRule.runOnIdle { now += 61_000L; center.post(urgent) }
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("cockpitNoticeBanner").assertExists()
            composeRule.mainClock.advanceTimeBy(timeout(10_000) - 100)
            composeRule.onNodeWithTag("cockpitNoticeBanner").assertExists()
            composeRule.mainClock.advanceTimeBy(200)
            composeRule.onNodeWithTag("cockpitNoticeBanner").assertDoesNotExist()
        }

        composeRule.runOnIdle {
            now += 61_000L
            center.markCardVisible()
            center.post(cc.machado.audioblackbox.notice.NoticeType.ERROR_LOG)
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("cockpitNoticeBanner").performClick()
        assertEquals(1, taps)
        composeRule.runOnIdle { selected = false }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.runOnIdle { selected = true }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("cockpitNoticeBanner").assertDoesNotExist()
    }

    @Test
    fun everyNoticeLeavesCockpitPanelSaveAndLiveInPlace() {
        composeRule.mainClock.autoAdvance = false
        var compact by mutableStateOf(true)
        var scale by mutableStateOf(1f)
        var notice by mutableStateOf<cc.machado.audioblackbox.notice.NoticeEntry?>(null)
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
                cc.machado.audioblackbox.ui.theme.AudioBlackboxTheme {
                    Box((if (compact) Modifier.width(360.dp).height(640.dp) else Modifier.fillMaxSize())
                        .background(CockpitSlate)) {
                        cc.machado.audioblackbox.ui.dashboard.DashboardScreen(
                            uiState = showcaseDashboardFixture(),
                            onToggleEngine = {}, onSaveRecent = {}, onDismissSaveNotice = {},
                            onStartForwardRecording = {}, onStopForwardRecording = {},
                            onDismissForwardNotice = {}, noticeBanner = notice,
                        )
                    }
                }
            }
        }
        val tags = listOf(
            cc.machado.audioblackbox.ui.dashboard.CHASSIS_PLATE_TEST_TAG,
            cc.machado.audioblackbox.ui.dashboard.SAVE_FRAME_TEST_TAG,
            cc.machado.audioblackbox.ui.dashboard.FORWARD_START_BUTTON_TEST_TAG,
        )
        for (small in listOf(true, false)) for (font in listOf(1f, 1.3f, 2f)) {
            composeRule.runOnIdle { compact = small; scale = font; notice = null }
            composeRule.mainClock.advanceTimeByFrame()
            val baseline = tags.map { tag -> composeRule.onNodeWithTag(tag, useUnmergedTree = true)
                .getUnclippedBoundsInRoot() }
            for (type in cc.machado.audioblackbox.notice.NoticeType.entries) {
                composeRule.runOnIdle { notice = cc.machado.audioblackbox.notice.NoticeEntry(type, 1_000L, true) }
                composeRule.mainClock.advanceTimeByFrame()
                val actual = tags.map { tag -> composeRule.onNodeWithTag(tag, useUnmergedTree = true)
                    .getUnclippedBoundsInRoot() }
                assertEquals("$small/$font/$type moved panel or controls", baseline, actual)
                if (small) {
                    val banner = composeRule.onNodeWithTag("cockpitNoticeBanner", useUnmergedTree = true)
                        .assertIsDisplayed().getUnclippedBoundsInRoot()
                    assertTrue("$font/$type banner is outside compact viewport",
                        banner.top >= 0.dp && banner.bottom <= 640.dp)
                }
            }
        }
    }

    @Test
    fun capturesNoticeSurfacesInEnglishAndPortuguese() {
        enableCockpitEdgeToEdge()
        composeRule.mainClock.autoAdvance = false
        var localeTag by mutableStateOf(LOCALE_EN)
        var scenario by mutableStateOf("generic")
        composeRule.setContent {
            val localized = remember(localeTag) { localizedContext(localeTag) }
            CompositionLocalProvider(LocalContext provides localized,
                LocalConfiguration provides localized.resources.configuration) {
                val first = cc.machado.audioblackbox.notice.NoticeEntry(
                    cc.machado.audioblackbox.notice.NoticeType.MEMORY_CUT, 1_735_700_000_000L, true)
                val second = cc.machado.audioblackbox.notice.NoticeEntry(
                    cc.machado.audioblackbox.notice.NoticeType.ENCODER_FAILED, 1_735_700_100_000L,
                    true, localized.getString(R.string.memory_encoder_failed))
                key(localeTag, scenario) {
                    HarnessApp(
                        initialDestination = if (scenario.startsWith("avionics")) Destination.SETTINGS
                            else Destination.DASHBOARD,
                        dashboardUiState = showcaseDashboardFixture(),
                        noticeBanner = when (scenario) {
                            "generic" -> first
                            "own-text" -> second
                            else -> null
                        },
                        unseenNotices = scenario == "lamp-only" || scenario == "generic" ||
                            scenario == "own-text",
                        noticeEntries = if (scenario == "avionics-two") listOf(second, first)
                            else emptyList(),
                    )
                }
            }
        }
        for (tag in listOf(LOCALE_EN, "pt-BR")) {
            for (state in listOf("generic", "own-text", "lamp-only", "avionics-two", "avionics-empty")) {
                composeRule.runOnIdle { localeTag = tag; scenario = state }
                composeRule.mainClock.advanceTimeByFrame()
                composeRule.mainClock.advanceTimeBy(ANIMATION_SETTLE_MILLIS)
                if (state == "generic" || state == "own-text")
                    composeRule.onNodeWithTag("cockpitNoticeBanner").assertIsDisplayed()
                if (state == "lamp-only" || state == "generic" || state == "own-text")
                    composeRule.onNodeWithTag("avionicsUnseenLamp", useUnmergedTree = true).assertExists()
                if (state == "avionics-two")
                    composeRule.onNodeWithTag("avionicsNoticesCard").assertIsDisplayed()
                if (state == "avionics-empty")
                    composeRule.onNodeWithTag("avionicsNoticesCard").assertDoesNotExist()
                capture("13-notices-$tag-$state")
            }
        }
    }

    @Test
    fun capturesMemorySectionInEnglishAndPortuguese() {
        assumeTrue(BuildConfig.IS_TEST_VERSION)
        MemoryMeasurementController.snapshot(localizedContext(LOCALE_EN))
        val portugueseExit = MemoryMeasurementController.snapshot(localizedContext("pt-BR")).lastExit
        assertTrue(
            "last-exit text must follow the display locale even after the runner was created in English: $portugueseExit",
            portugueseExit.startsWith("Motivo:") || portugueseExit.startsWith("indisponível"),
        )
        var localeTag by mutableStateOf(LOCALE_EN)
        composeRule.setContent {
            val localized = remember(localeTag) { localizedContext(localeTag) }
            val snapshot = remember(localeTag) { MemoryMeasurementController.snapshot(localized) }
            CompositionLocalProvider(
                LocalContext provides localized,
                LocalConfiguration provides localized.resources.configuration,
            ) {
                cc.machado.audioblackbox.ui.theme.AudioBlackboxTheme {
                    SettingsScreen(settingsFixture(), {}, {}, {}, {}, showMeasurement = true,
                        measurementSnapshot = snapshot)
                }
            }
        }
        for (tag in listOf(LOCALE_EN, "pt-BR")) {
            localeTag = tag
            composeRule.onNodeWithTag("memory_measurement_limits").performScrollTo().assertIsDisplayed()
            capture("07-memory-${tag}-limits")
            composeRule.onNodeWithTag("memory_measurement_actions").performScrollTo().assertIsDisplayed()
            capture("08-memory-${tag}-actions")
        }
    }

    @Test
    fun capturesAutomaticSettingsStatesInEnglishAndPortuguese() {
        assumeTrue(BuildConfig.IS_TEST_VERSION)
        var localeTag by mutableStateOf(LOCALE_EN)
        var darkSystem by mutableStateOf(false)
        var enabled by mutableStateOf(false)
        var cut by mutableStateOf(false)
        var history by mutableStateOf<Pair<Int, Int>?>(null)
        composeRule.setContent {
            val localized = remember(localeTag, darkSystem) { localizedContext(localeTag, darkSystem) }
            CompositionLocalProvider(
                LocalContext provides localized,
                LocalConfiguration provides localized.resources.configuration,
            ) {
                cc.machado.audioblackbox.ui.theme.AudioBlackboxTheme {
                    Box(Modifier.fillMaxSize().background(CockpitSlate)) {
                        key(localeTag, darkSystem) {
                            SettingsScreen(settingsFixture(), {}, {}, {}, {},
                                showAutomaticMemory = true,
                                automaticMemoryEnabled = enabled,
                                automaticMemoryEditable = !enabled,
                                automaticMemoryActive = enabled,
                                automaticCapacityMinutes = if (cut) 5 else 20,
                                automaticHistory = history,
                                automaticCutWarning = cut)
                        }
                    }
                }
            }
        }
        for (tag in listOf(LOCALE_EN, "pt-BR")) {
            for (dark in listOf(false, true)) {
                var normalHeight = 0.dp
                val states = listOf(
                    AutomaticSettingsCapture("off", false, false, null),
                    AutomaticSettingsCapture("recording-empty", true, false, null),
                    AutomaticSettingsCapture("recording", true, false, 10 to 20),
                    AutomaticSettingsCapture("cut", true, true, 5 to 20),
                )
                for (state in states) {
                    composeRule.runOnIdle {
                        localeTag = tag; darkSystem = dark; enabled = state.enabled
                        cut = state.cut; history = state.history
                    }
                    composeRule.onNodeWithTag("automatic_memory_section").performScrollTo().assertIsDisplayed()
                    val bounds = composeRule.onNodeWithTag("retention_well").getUnclippedBoundsInRoot()
                    val height = bounds.bottom - bounds.top
                    if (state.name == "recording-empty") normalHeight = height
                    if (state.name == "recording" || state.name == "cut")
                        assertTrue("$tag/$dark: history or warning changed retention well height", height == normalHeight)
                    composeRule.onNodeWithTag("automatic_memory_warning").assertDoesNotExist()
                    capture("09-automatic-settings-$tag-${if (dark) "dark" else "light"}-${state.name}")
                }
            }
        }
    }

    private data class AutomaticSettingsCapture(
        val name: String, val enabled: Boolean, val cut: Boolean, val history: Pair<Int, Int>?,
    )

    @Test
    fun capturesUnifiedRetentionAtPhoneWidthsAndRestoresManualValue() {
        assumeTrue(BuildConfig.IS_TEST_VERSION)
        var localeTag by mutableStateOf("pt-BR")
        var widthDp by mutableStateOf(360)
        var fontScale by mutableStateOf(1f)
        var enabled by mutableStateOf(false)
        var active by mutableStateOf(false)
        var cut by mutableStateOf(false)
        var showAutomatic by mutableStateOf(true)
        composeRule.setContent {
            val localized = remember(localeTag, fontScale) {
                localizedContext(localeTag, fontScale = fontScale)
            }
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalContext provides localized,
                LocalConfiguration provides localized.resources.configuration,
                LocalDensity provides Density(density.density, fontScale),
            ) {
                cc.machado.audioblackbox.ui.theme.AudioBlackboxTheme {
                    Box(
                        Modifier.width(widthDp.dp).height(720.dp)
                            .background(CockpitSlate).testTag("settings_capture_viewport"),
                    ) {
                        SettingsScreen(
                            settingsFixture(), {}, {}, {}, {},
                            showAutomaticMemory = showAutomatic,
                            automaticMemoryEnabled = enabled,
                            automaticMemoryEditable = !active,
                            automaticMemoryActive = active,
                            automaticCapacityMinutes = if (cut) 5 else 20,
                            automaticHistory = 10 to 20,
                            automaticCutWarning = cut,
                            onAutomaticMemoryChange = { enabled = it },
                        )
                    }
                }
            }
        }
        val states = listOf("manual", "stopped", "recording", "cut")
        for (tag in listOf("pt-BR", "en-US", "de-DE")) {
            for (width in listOf(360, 412)) {
                var manualWellHeight = 0.dp
                var manualToggleOffset = 0.dp
                for (state in states) {
                    composeRule.runOnIdle {
                        localeTag = tag; widthDp = width; fontScale = 1f
                        enabled = state != "manual"; active = state == "recording" || state == "cut"
                        cut = state == "cut"; showAutomatic = true
                    }
                    composeRule.onNodeWithTag("automatic_memory_section").performScrollTo()
                    val well = composeRule.onNodeWithTag("retention_well")
                    well.assertIsDisplayed()
                    val bounds = well.getUnclippedBoundsInRoot()
                    val toggleBounds = composeRule.onNodeWithTag("automatic_memory_toggle_row")
                        .getUnclippedBoundsInRoot()
                    val cardTop = composeRule.onNodeWithTag("automatic_memory_section")
                        .getUnclippedBoundsInRoot().top
                    val toggleOffset = toggleBounds.top - cardTop
                    val toggle = composeRule.onNodeWithTag("automatic_memory_toggle_row")
                    toggle.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
                    if (state == "manual") toggle.assertIsOff() else toggle.assertIsOn()
                    if (active) toggle.assertIsNotEnabled()
                    val describedState = toggle.fetchSemanticsNode()
                        .config[SemanticsProperties.StateDescription]
                    val stateName = localizedContext(tag).getString(
                        if (state == "manual") R.string.automatic_memory_switch_off
                        else R.string.automatic_memory_switch_on)
                    assertTrue("$tag/$width: switch did not announce $stateName",
                        describedState.contains(stateName))
                    if (active) assertTrue("$tag/$width: locked switch did not explain why",
                        describedState.contains(localizedContext(tag).getString(
                            R.string.automatic_memory_locked)))
                    assertTrue("$tag/$width: switch must precede the well",
                        toggleBounds.bottom <= bounds.top)
                    val height = bounds.bottom - bounds.top
                    if (state == "manual") {
                        manualWellHeight = height
                        manualToggleOffset = toggleOffset
                    } else {
                        assertTrue("$tag/$width: $state well changed height from manual",
                            height == manualWellHeight)
                        assertTrue("$tag/$width: $state switch moved from manual",
                            toggleOffset == manualToggleOffset)
                    }
                    if (state == "manual") {
                        val limitBounds = composeRule.onNodeWithTag("retention_limit_notice")
                            .getUnclippedBoundsInRoot()
                        assertTrue("$tag/$width: manual limit must follow the well",
                            limitBounds.top >= bounds.bottom)
                    } else composeRule.onNodeWithTag("retention_limit_notice").assertDoesNotExist()
                    capture("10-retention-$tag-$width-$state", "settings_capture_viewport")
                    if (tag == "pt-BR" && width == 412 && state == "manual") {
                        capture("10-retention-full-pt-BR-after")
                    }
                }
            }
        }
        var manualLargeFontHeight = 0.dp
        var manualLargeFontToggleOffset = 0.dp
        for (state in states) {
            composeRule.runOnIdle {
                localeTag = "pt-BR"; widthDp = 360; fontScale = 1.3f
                enabled = state != "manual"; active = state == "recording" || state == "cut"
                cut = state == "cut"
            }
            composeRule.onNodeWithTag("automatic_memory_section").performScrollTo()
            val bounds = composeRule.onNodeWithTag("retention_well").getUnclippedBoundsInRoot()
            val height = bounds.bottom - bounds.top
            val toggleOffset = composeRule.onNodeWithTag("automatic_memory_toggle_row")
                .getUnclippedBoundsInRoot().top - composeRule.onNodeWithTag("automatic_memory_section")
                .getUnclippedBoundsInRoot().top
            if (state == "manual") {
                manualLargeFontHeight = height
                manualLargeFontToggleOffset = toggleOffset
            } else {
                assertTrue("pt-BR/360/130%: $state well changed height", height == manualLargeFontHeight)
                assertTrue("pt-BR/360/130%: $state switch moved from manual",
                    toggleOffset == manualLargeFontToggleOffset)
            }
            capture("10-retention-pt-BR-360-font130-$state", "settings_capture_viewport")
        }
        for (tag in listOf("pt-BR", "de-DE")) for (state in states) {
            composeRule.runOnIdle {
                localeTag = tag; widthDp = 360; fontScale = 2f
                enabled = state != "manual"; active = state == "recording" || state == "cut"
                cut = state == "cut"
            }
            composeRule.onNodeWithTag("automatic_memory_section").performScrollTo()
            val well = composeRule.onNodeWithTag("retention_well").getUnclippedBoundsInRoot()
            val contents = buildList {
                add("retention_well_value")
                if (state != "recording" && state != "cut") add("retention_well_caption")
                if (state == "manual") {
                    add("retention_well_decrement")
                    add("retention_well_increment")
                } else add("automatic_memory_history")
            }
            for (childTag in contents) {
                val child = composeRule.onNodeWithTag(childTag, useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()
                assertTrue("$tag/200%/$state: $childTag clipped by retention well",
                    child.left >= well.left && child.right <= well.right &&
                        child.top >= well.top && child.bottom <= well.bottom)
            }
        }
        composeRule.runOnIdle {
            localeTag = "pt-BR"; widthDp = 360; fontScale = 1f
            enabled = false; active = true; cut = false
        }
        composeRule.onNodeWithTag("automatic_memory_toggle_row").assertIsOff().assertIsNotEnabled()
        val lockedState = composeRule.onNodeWithTag("automatic_memory_toggle_row")
            .fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        assertTrue("locked off switch did not announce its state", lockedState.contains(
            localizedContext("pt-BR").getString(R.string.automatic_memory_switch_off)))
        assertTrue("locked off switch did not announce why", lockedState.contains(
            localizedContext("pt-BR").getString(R.string.automatic_memory_locked)))
        capture("10-retention-pt-BR-360-manual-locked", "settings_capture_viewport")
        composeRule.runOnIdle { active = false }
        composeRule.onNodeWithTag("automatic_memory_toggle_row")
            .performScrollTo().assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertTrue("toggle did not enable automatic retention", enabled) }
        composeRule.onNodeWithTag("automatic_memory_toggle_row")
            .performScrollTo().assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertFalse("toggle did not disable automatic retention", enabled) }
        composeRule.onNodeWithText("45\u00a0min", useUnmergedTree = true).assertExists()

        // The release build passes showAutomaticMemory=false; even stale enabled state cannot
        // change its card or expose the test-only switch.
        composeRule.runOnIdle { showAutomatic = false; enabled = true }
        composeRule.onNodeWithTag("automatic_memory_switch").assertDoesNotExist()
        composeRule.onNodeWithText("45\u00a0min", useUnmergedTree = true).assertExists()
    }

    @Test
    fun audioLevelIsCollectedOnlyWhileTheConfirmedMeterIsVisible() {
        assumeTrue(BuildConfig.IS_TEST_VERSION)
        val phone = cc.machado.audioblackbox.audio.AudioInputKey(
            1, android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC, 1)
        val headset = cc.machado.audioblackbox.audio.AudioInputKey(
            2, android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 2)
        val state = cc.machado.audioblackbox.audio.AudioInputState(
            devices = listOf(
                cc.machado.audioblackbox.audio.AudioInputDevice(phone, null),
                cc.machado.audioblackbox.audio.AudioInputDevice(headset, null)),
            actual = headset, hasExternalInput = true)
        val level = MutableStateFlow(0.3f)
        var shown by mutableStateOf(false)
        composeRule.setContent {
            cc.machado.audioblackbox.ui.theme.AudioBlackboxTheme {
                SettingsScreen(settingsFixture(), {}, {}, {}, {},
                    showAudioInput = shown, audioInputState = state,
                    audioInputLevelFlow = level, audioInputRecording = true,
                    onSelectAudioInput = {})
            }
        }
        composeRule.waitForIdle()
        assertEquals(0, level.subscriptionCount.value)
        composeRule.runOnIdle { shown = true }
        composeRule.onNodeWithTag("audio_input_card").assertExists()
        composeRule.waitForIdle()
        assertEquals(1, level.subscriptionCount.value)
        composeRule.runOnIdle { shown = false }
        composeRule.waitForIdle()
        assertEquals(0, level.subscriptionCount.value)
    }

    @Test
    fun capturesReadOnlyAudioInputCardInApprovedLocales() {
        assumeTrue(BuildConfig.IS_TEST_VERSION)
        val builtIn = cc.machado.audioblackbox.audio.AudioInputKey(
            1, android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC, 1)
        val headset = cc.machado.audioblackbox.audio.AudioInputKey(
            2, android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 2)
        val prior = cc.machado.audioblackbox.audio.AudioInputEnergy(
            32768.0 * 32768.0 * 100.0 * 0.01, 100, System.currentTimeMillis() - 60_000)
        val devices = listOf(
            cc.machado.audioblackbox.audio.AudioInputDevice(builtIn,
                prior),
            cc.machado.audioblackbox.audio.AudioInputDevice(headset, null),
        )
        var localeTag by mutableStateOf("pt-BR")
        var widthDp by mutableStateOf(360)
        var fontScale by mutableStateOf(1f)
        var scenario by mutableStateOf("in-use")
        composeRule.setContent {
            val localized = remember(localeTag, fontScale) {
                localizedContext(localeTag, fontScale = fontScale)
            }
            val density = LocalDensity.current
            val state = when (scenario) {
                "disconnected", "returned" -> cc.machado.audioblackbox.audio.AudioInputState(
                    devices = listOf(cc.machado.audioblackbox.audio.AudioInputDevice(builtIn, null)),
                    disconnected = listOf(cc.machado.audioblackbox.audio.AudioInputDevice(headset, prior)),
                    actual = builtIn)
                "connecting" -> cc.machado.audioblackbox.audio.AudioInputState(
                    devices = devices,
                    selectedType = android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                    requested = headset,
                    requestedAvailable = true,
                    pendingConfirmation = true,
                    actual = builtIn,
                    hasExternalInput = true)
                "chosen-disconnected" -> cc.machado.audioblackbox.audio.AudioInputState(
                    devices = listOf(cc.machado.audioblackbox.audio.AudioInputDevice(builtIn, null)),
                    disconnected = listOf(cc.machado.audioblackbox.audio.AudioInputDevice(headset, prior)),
                    selectedType = android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                    actual = builtIn)
                "no-microphone" -> cc.machado.audioblackbox.audio.AudioInputState(
                    devices = devices, actual = null, hasExternalInput = true)
                else -> cc.machado.audioblackbox.audio.AudioInputState(
                    devices = devices,
                    selectedType = android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                    requested = headset,
                    requestedAvailable = true,
                    actual = headset,
                    hasExternalInput = true)
            }
            CompositionLocalProvider(
                LocalContext provides localized,
                LocalConfiguration provides localized.resources.configuration,
                LocalDensity provides Density(density.density, fontScale),
            ) {
                cc.machado.audioblackbox.ui.theme.AudioBlackboxTheme {
                    Box(Modifier.width(widthDp.dp).height(900.dp)
                        .background(CockpitSlate).testTag("audio_input_capture_viewport")) {
                        SettingsScreen(settingsFixture(), {}, {}, {}, {},
                            showAudioInput = true, audioInputState = state,
                            audioInputLevel = 0.35f,
                            audioInputRecording = scenario != "paused" && scenario != "no-microphone",
                            audioInputPaused = scenario == "paused",
                            audioInputNoMicrophone = scenario == "no-microphone",
                            audioInputReturnedToDevice = scenario == "returned",
                            onSelectAudioInput = {})
                    }
                }
            }
        }
        for (tag in listOf("pt-BR", LOCALE_EN, "de-DE")) {
            for (width in listOf(360, 412)) for (scale in listOf(1f, 1.3f)) {
                for (stateName in listOf("in-use", "connecting", "disconnected",
                        "chosen-disconnected", "paused", "returned", "no-microphone")) {
                    composeRule.runOnIdle {
                        localeTag = tag; widthDp = width; fontScale = scale; scenario = stateName
                    }
                    composeRule.onNodeWithTag("audio_input_card").performScrollTo().assertIsDisplayed()
                    if (stateName == "connecting") {
                        composeRule.onNodeWithText(localizedContext(tag).getString(
                            R.string.audio_input_connecting)).assertExists()
                    }
                    if (stateName == "disconnected") {
                        composeRule.onNodeWithText(localizedContext(tag).getString(
                            R.string.audio_input_disconnected)).assertExists()
                    }
                    if (stateName == "chosen-disconnected") {
                        composeRule.onNodeWithText(localizedContext(tag).getString(
                            R.string.audio_input_disconnected_returns)).assertExists()
                    }
                    if (stateName == "paused") {
                        composeRule.onNodeWithText(localizedContext(tag).getString(
                            R.string.dashboard_status_paused)).assertExists()
                    }
                    if (stateName == "returned") {
                        composeRule.onNodeWithText(localizedContext(tag).getString(
                            R.string.audio_input_return_notice)).assertExists()
                    }
                    if (stateName == "no-microphone") {
                        composeRule.onNodeWithText(localizedContext(tag).getString(
                            R.string.audio_input_no_microphone_retrying)).assertExists()
                    }
                    capture("11-audio-input-$tag-$width-font${(scale * 100).toInt()}-$stateName",
                        "audio_input_capture_viewport")
                }
            }
        }
    }

    @Test
    fun tappingAudioInputRowWhileRecordingSelectsAndKeepsRowHeightStable() {
        assumeTrue(BuildConfig.IS_TEST_VERSION)
        val builtIn = cc.machado.audioblackbox.audio.AudioInputKey(
            1, android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC, 1)
        val headset = cc.machado.audioblackbox.audio.AudioInputKey(
            2, android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 2)
        val wired = cc.machado.audioblackbox.audio.AudioInputKey(
            3, android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET, 3)
        val prior = cc.machado.audioblackbox.audio.AudioInputEnergy(
            32768.0 * 32768.0 * 100.0 * 0.01, 100, System.currentTimeMillis() - 60_000)
        var state by mutableStateOf(
            cc.machado.audioblackbox.audio.AudioInputState(
                devices = listOf(
                    cc.machado.audioblackbox.audio.AudioInputDevice(builtIn, null),
                    cc.machado.audioblackbox.audio.AudioInputDevice(headset, prior),
                ),
                disconnected = listOf(cc.machado.audioblackbox.audio.AudioInputDevice(wired, prior)),
                selectedType = null,
                actual = builtIn,
                hasExternalInput = true,
            ),
        )
        val selectedCalls = mutableListOf<Int?>()
        composeRule.setContent {
            cc.machado.audioblackbox.ui.theme.AudioBlackboxTheme {
                Box(Modifier.width(360.dp).height(900.dp).background(CockpitSlate)) {
                    SettingsScreen(
                        settingsFixture(), {}, {}, {}, {},
                        showAudioInput = true,
                        audioInputState = state,
                        audioInputLevel = 0.4f,
                        audioInputRecording = true,
                        onSelectAudioInput = { choice ->
                            selectedCalls += choice
                            state = state.copy(
                                selectedType = choice,
                                requested = if (choice == headset.type) headset else null,
                                requestedAvailable = choice == headset.type,
                                pendingConfirmation = choice == headset.type,
                            )
                        },
                    )
                }
            }
        }
        val autoTag = "audio_input_automatic_row"
        val btTag = "audio_input_row_${headset.type}_${headset.id}"
        val wiredTag = "audio_input_row_${wired.type}_${wired.id}"

        composeRule.onNodeWithTag(autoTag).performScrollTo()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        val autoBounds = composeRule.onNodeWithTag(autoTag).getUnclippedBoundsInRoot()
        assertTrue((autoBounds.bottom - autoBounds.top) >= 48.dp)

        // Unselected disconnected row has no radio role and no click action.
        composeRule.onNodeWithTag(wiredTag).performScrollTo()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Role))
            .assert(SemanticsMatcher.keyNotDefined(androidx.compose.ui.semantics.SemanticsActions.OnClick))

        // Tap Bluetooth row during recording: enters Connecting… without showing In use.
        composeRule.onNodeWithTag(btTag).performScrollTo()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .performClick()
        composeRule.waitForIdle()
        assertEquals(listOf<Int?>(headset.type), selectedCalls)
        composeRule.onNodeWithTag(btTag)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        val connectingBounds = composeRule.onNodeWithTag(btTag).getUnclippedBoundsInRoot()
        assertTrue((connectingBounds.bottom - connectingBounds.top) >= 48.dp)

        // Confirm route: Bluetooth transitions from Connecting… to In use with identical height.
        composeRule.runOnIdle {
            state = state.copy(
                devices = listOf(
                    cc.machado.audioblackbox.audio.AudioInputDevice(builtIn, prior),
                    cc.machado.audioblackbox.audio.AudioInputDevice(headset, null),
                ),
                pendingConfirmation = false,
                actual = headset,
            )
        }
        composeRule.waitForIdle()
        val inUseBounds = composeRule.onNodeWithTag(btTag).getUnclippedBoundsInRoot()
        assertEquals(
            (connectingBounds.bottom - connectingBounds.top).value,
            (inUseBounds.bottom - inUseBounds.top).value,
            0.5f,
        )
    }

    @Test
    fun automaticHistoryKeepsCardHeightInEveryLocaleAtLargeFontScale() {
        assumeTrue(BuildConfig.IS_TEST_VERSION)
        var localeTag by mutableStateOf(LOCALE_EN)
        var fontScale by mutableStateOf(1f)
        var history by mutableStateOf<Pair<Int, Int>?>(null)
        composeRule.setContent {
            val localized = remember(localeTag, fontScale) { localizedContext(localeTag, fontScale = fontScale) }
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalContext provides localized,
                LocalConfiguration provides localized.resources.configuration,
                LocalDensity provides Density(density.density, fontScale),
            ) {
                cc.machado.audioblackbox.ui.theme.AudioBlackboxTheme {
                    Box(Modifier.width(360.dp).height(600.dp).background(CockpitSlate)) {
                        SettingsScreen(settingsFixture(), {}, {}, {}, {},
                            showAutomaticMemory = true,
                            automaticMemoryEnabled = true,
                            automaticMemoryEditable = false,
                            automaticMemoryActive = true,
                            automaticCapacityMinutes = 20,
                            automaticHistory = history)
                    }
                }
            }
        }
        for (tag in listOf(LOCALE_EN, "pt-BR", "es", "fr", "de", "it")) {
            for (scale in listOf(1f, 2f)) {
                var expectedHeight = 0.dp
                for ((index, value) in listOf(null, 10 to 20, 20 to 20).withIndex()) {
                    composeRule.runOnIdle { localeTag = tag; fontScale = scale; history = value }
                    val section = composeRule.onNodeWithTag("retention_well")
                    section.performScrollTo().assertIsDisplayed()
                    val bounds = section.getUnclippedBoundsInRoot()
                    val height = bounds.bottom - bounds.top
                    if (index == 0) expectedHeight = height
                    else assertTrue("$tag at ${scale}x: history changed well height", height == expectedHeight)
                }
            }
        }
    }

    @Test
    fun capturesAutomaticDashboardNormalAndCutInBothLocales() {
        assumeTrue(BuildConfig.IS_TEST_VERSION)
        enableCockpitEdgeToEdge()
        composeRule.mainClock.autoAdvance = false
        var localeTag by mutableStateOf(LOCALE_EN)
        var darkSystem by mutableStateOf(false)
        var cut by mutableStateOf(false)
        composeRule.setContent {
            val localized = remember(localeTag, darkSystem) { localizedContext(localeTag, darkSystem) }
            CompositionLocalProvider(LocalContext provides localized,
                LocalConfiguration provides localized.resources.configuration) {
                cc.machado.audioblackbox.ui.theme.AudioBlackboxTheme {
                    Box(Modifier.fillMaxSize().background(CockpitSlate)) {
                        key(localeTag, darkSystem) {
                            cc.machado.audioblackbox.ui.dashboard.DashboardScreen(
                                uiState = if (cut) showcaseDashboardFixture(5L * 60_000L, 5)
                                    else showcaseDashboardFixture(),
                                onToggleEngine = {}, onSaveRecent = {}, onDismissSaveNotice = {},
                                onStartForwardRecording = {}, onStopForwardRecording = {},
                                onDismissForwardNotice = {}, automaticCutWarning = cut,
                                automaticMemoryEnabled = true,
                                noticeBanner = if (cut) cc.machado.audioblackbox.notice.NoticeEntry(
                                    cc.machado.audioblackbox.notice.NoticeType.MEMORY_CUT,
                                    1_000L, true) else null,
                            )
                        }
                    }
                }
            }
        }
        for (tag in listOf(LOCALE_EN, "pt-BR")) {
            for (dark in listOf(false, true)) {
                var normalSaveTop = 0.dp
                for (underPressure in listOf(false, true)) {
                    composeRule.runOnIdle { localeTag = tag; darkSystem = dark; cut = underPressure }
                    composeRule.mainClock.advanceTimeByFrame()
                    val saveTop = composeRule.onNodeWithTag(
                        cc.machado.audioblackbox.ui.dashboard.SAVE_FRAME_TEST_TAG,
                        useUnmergedTree = true).getUnclippedBoundsInRoot().top
                    if (underPressure) {
                        assertTrue("$tag/$dark: warning moved Save", saveTop == normalSaveTop)
                        val warning = composeRule.onNodeWithTag("cockpitNoticeBanner")
                            .assertIsDisplayed()
                        val pixels = warning.captureToImage().toPixelMap()
                        assertTrue("$tag/$dark: warning must stay amber in either system mode",
                            (0 until pixels.height).any { y ->
                                (0 until pixels.width).any { x ->
                                    pixels[x, y].toArgb() == CautionAmber.toArgb()
                                }
                            })
                    } else normalSaveTop = saveTop
                    capture("10-automatic-dashboard-$tag-${if (dark) "dark" else "light"}-${if (underPressure) "cut" else "normal"}")
                }
            }
        }
    }

    @Test
    fun capturesNoMicrophoneCockpitWithoutChangingTheStatusWellHeight() {
        assumeTrue(BuildConfig.IS_TEST_VERSION)
        composeRule.mainClock.autoAdvance = false
        var localeTag by mutableStateOf("pt-BR")
        var widthDp by mutableStateOf(360)
        var fontScale by mutableStateOf(1f)
        var recovering by mutableStateOf(false)
        composeRule.setContent {
            val localized = remember(localeTag, fontScale) { localizedContext(localeTag, fontScale = fontScale) }
            val density = LocalDensity.current
            CompositionLocalProvider(LocalContext provides localized,
                LocalConfiguration provides localized.resources.configuration,
                LocalDensity provides Density(density.density, fontScale)) {
                cc.machado.audioblackbox.ui.theme.AudioBlackboxTheme {
                    Box(Modifier.width(widthDp.dp).height(800.dp)
                        .background(CockpitSlate).testTag("no_microphone_cockpit_viewport")) {
                        cc.machado.audioblackbox.ui.dashboard.DashboardScreen(
                            uiState = cc.machado.audioblackbox.ui.dashboard.DashboardViewModel.mapUiState(
                                captureState = if (recovering)
                                    cc.machado.audioblackbox.audio.CaptureState.Recovering
                                else cc.machado.audioblackbox.audio.CaptureState.Recording,
                                bufferedMillis = 5 * 60_000L, capacityMinutes = 30,
                                saveState = cc.machado.audioblackbox.ui.dashboard.SaveUiState.Idle),
                            onToggleEngine = {}, onSaveRecent = {}, onDismissSaveNotice = {},
                            onStartForwardRecording = {}, onStopForwardRecording = {},
                            onDismissForwardNotice = {})
                    }
                }
            }
        }
        val positionTags = listOf(
            cc.machado.audioblackbox.ui.dashboard.CHASSIS_PLATE_TEST_TAG,
            cc.machado.audioblackbox.ui.dashboard.SAVE_FRAME_TEST_TAG,
            cc.machado.audioblackbox.ui.dashboard.FORWARD_START_BUTTON_TEST_TAG,
        )
        fun positions() = positionTags.map { tag ->
            composeRule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
        }
        for (tag in listOf("pt-BR", LOCALE_EN, "de-DE")) for (width in listOf(360, 412))
            for (scale in listOf(1f, 1.3f)) {
            composeRule.runOnIdle {
                localeTag = tag; widthDp = width; fontScale = scale; recovering = false
            }
            composeRule.mainClock.advanceTimeByFrame()
            val normalBounds = composeRule.onNodeWithTag(
                cc.machado.audioblackbox.ui.dashboard.STATUS_WELL_TEST_TAG,
                useUnmergedTree = true).getUnclippedBoundsInRoot()
            val normalHeight = normalBounds.bottom - normalBounds.top
            val normalPositions = positions()
            composeRule.runOnIdle { recovering = true }
            composeRule.mainClock.advanceTimeByFrame()
            val recoveryBounds = composeRule.onNodeWithTag(
                cc.machado.audioblackbox.ui.dashboard.STATUS_WELL_TEST_TAG,
                useUnmergedTree = true).getUnclippedBoundsInRoot()
            val recoveryHeight = recoveryBounds.bottom - recoveryBounds.top
            assertTrue("$tag/$width/$scale: no-microphone state changed status well height",
                recoveryHeight == normalHeight)
            assertEquals("$tag/$width/$scale: no-microphone state moved panel or controls",
                normalPositions, positions())
            assertTrue("$tag/$width/$scale: no-microphone text missing",
                composeRule.onAllNodesWithText(localizedContext(tag).getString(
                    R.string.audio_input_no_microphone_title), substring = true)
                    .fetchSemanticsNodes().isNotEmpty())
            composeRule.onNodeWithText(localizedContext(tag).getString(
                R.string.dashboard_switch_warning), useUnmergedTree = true).assertExists()
            composeRule.onNodeWithText(localizedContext(tag).getString(
                R.string.audio_input_no_microphone_retrying), useUnmergedTree = true)
                .assertDoesNotExist()
            if (scale == 1.3f) capture("12-no-microphone-cockpit-$tag-$width-font130",
                "no_microphone_cockpit_viewport")
        }
    }

    /**
     * Mirrors `MainActivity`'s exact `enableEdgeToEdge` call (issue #225), not the no-arg default
     * this file used before: the no-arg default auto-detects each system bar's scrim style from
     * `resources.configuration`'s system light/dark-mode flag, drawing a light scrim over the
     * navigation bar whenever the *device* (or, on the CI emulator, its default profile) is not
     * itself in dark mode -- entirely independent of the app's own permanently-dark cockpit theme,
     * and independent of the hosting Activity's `android:windowBackground` too, since a system bar
     * scrim paints over window content rather than being painted by it. That scrim was the actual
     * source of the flat light-grey band at the bottom of every store screenshot that `@rev`/`@sec`
     * found on PR #227 (rows 1794-1919 of the 1080x1920 captures): pinning both bars to
     * `SystemBarStyle.dark(TRANSPARENT)`, exactly as `MainActivity` does, removes the scrim
     * unconditionally and lets the app's own dark background show through, regardless of the
     * device's system-wide light/dark setting.
     */
    private fun enableCockpitEdgeToEdge() {
        composeRule.runOnUiThread {
            composeRule.activity.enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            )
        }
    }

    @Test
    fun capturesAllDestinationsAtTheDeviceWindowSize() {
        // Mirrors MainActivity, which draws edge to edge -- without this the window would be
        // pre-inset by the system bars and the picture would not show what the user sees.
        enableCockpitEdgeToEdge()
        composeRule.setContent { HarnessApp(Destination.DASHBOARD, proState = screenshotProState(LOCALE_EN)) }

        capture("01-dashboard")
        galleryTab().performClick()
        capture("02-gallery")
        settingsTab().performClick()
        capture("03-settings")
    }

    @Test
    fun capturesAllDestinationsInTheCompactAssertionWindow() {
        composeRule.setContent { CompactHarnessApp(Destination.DASHBOARD, proState = screenshotProState(LOCALE_EN)) }

        capture("04-dashboard-compact")
        galleryTab().performClick()
        capture("05-gallery-compact")
        settingsTab().performClick()
        capture("06-settings-compact")
    }

    /**
     * Store-listing captures (issue #151): the showcase fixtures, rendered once per locale, with the
     * locale pinned in-process rather than inherited from the device.
     *
     * ## Why the locale is not set on the device
     * It cannot be, reliably. `settings get system system_locales` is what the resource resolver
     * actually follows, and on the CI AVD it persists across sessions: it survives
     * `settings put ... en-US` followed by a framework restart (the restart rewrites it back from
     * the running config), and it survives `settings delete` plus
     * `setprop persist.sys.locale en-US` plus `adb reboot`. Worse, `getprop persist.sys.locale`
     * happily reports the value you asked for while `am get-config` reports `pt-rBR` -- so the
     * device lies about it, and the failure is silent: a valid PNG in the wrong language. That is
     * how a previous capture run produced a pt-BR image sitting in the en-US store slot.
     *
     * `createConfigurationContext` sidesteps all of it. The locale comes from this file, the AVD's
     * state is irrelevant, and the result is reproducible on any device or emulator.
     *
     * ## Why all locales are captured in one test
     * So the last assertion can exist. The realistic failure here is not a crash, it is the two
     * locales coming out byte-identical -- which is exactly what happened once before and was caught
     * only by running `md5sum` by hand afterwards. Comparing them inside the test makes that a build
     * failure instead of something a human has to remember to check.
     */
    @Test
    fun capturesShowcaseInAllLocalesAndTheyDiffer() {
        enableCockpitEdgeToEdge()

        // showcaseDashboardFixture is CaptureState.Recording, which renders an infinite pulse
        // animation. Left on the automatic clock, waitForIdle would never see a settled frame.
        // Driving the clock by hand also makes the captured frame deterministic rather than
        // whichever point of the pulse the capture happened to land on.
        composeRule.mainClock.autoAdvance = false

        var localeTag by mutableStateOf(LOCALE_EN)
        var destination by mutableStateOf(Destination.DASHBOARD)

        composeRule.setContent {
            val localized = remember(localeTag) { localizedContext(localeTag) }
            CompositionLocalProvider(
                LocalContext provides localized,
                LocalConfiguration provides localized.resources.configuration,
            ) {
                ShowcaseApp(
                    destination,
                    screenshotProState(localeTag),
                )
            }
        }

        val written = mutableMapOf<String, ByteArray>()
        // Deliberately does NOT call Locale.setDefault. Providing LocalConfiguration covers resource
        // lookup, and that is all this app needs: the only numerics it formats -- the capture date
        // and the file size in GalleryFormat -- are built with a hardcoded pattern and an explicit
        // Locale.US, by choice ("a numeric date pattern, not translated"). So the JVM default locale
        // has no effect on any pixel captured here, and setting it would be a no-op dressed up as a
        // safeguard. If locale-sensitive formatting is ever introduced, this is the place to add it
        // back -- with a capture that demonstrably changes, not on the assumption that it must.
        for (tag in STORE_LOCALES) {
            localeTag = tag
            for ((dest, name) in DESTINATIONS) {
                destination = dest
                // Two frames: one for the recomposition triggered by the state change above, one to
                // land on a fixed point of the pulse animation.
                composeRule.mainClock.advanceTimeByFrame()
                composeRule.mainClock.advanceTimeBy(ANIMATION_SETTLE_MILLIS)
                if (dest == Destination.DASHBOARD) {
                    // #545: app name, recorder state, switch and Save share the unscrolled frame.
                    composeRule.onNodeWithTag(
                        cc.machado.audioblackbox.ui.dashboard.SAVE_BUTTON_TEST_TAG,
                    ).assertIsDisplayed()
                    val saveFrame = composeRule.onNodeWithTag(
                        cc.machado.audioblackbox.ui.dashboard.SAVE_FRAME_TEST_TAG,
                        useUnmergedTree = true,
                    ).getUnclippedBoundsInRoot()
                    val barTop = composeRule.onNodeWithTag(FLOATING_BOTTOM_BAR_TEST_TAG)
                        .getUnclippedBoundsInRoot().top
                    assertTrue("$tag: Save frame is cut off before capture: $saveFrame", saveFrame.top >= 0.dp && saveFrame.bottom <= barTop)
                }
                written["$tag-$name"] = capture("$tag-$name")
            }
        }

        // The failure this guards against is silent: same picture, two store slots, one of them in
        // the wrong language. Compared per screen rather than in aggregate so the message names
        // which screen failed to translate.
        for ((_, name) in DESTINATIONS) {
            for ((index, first) in STORE_LOCALES.withIndex()) {
                for (second in STORE_LOCALES.drop(index + 1)) {
                    assertFalse(
                        "$name rendered byte-identically in $first and $second -- the locale was not " +
                            "applied, and one of these would ship to the wrong store listing",
                        written.getValue("$first-$name").contentEquals(written.getValue("$second-$name")),
                    )
                }
            }
        }
    }

    /**
     * A [Context] whose resources resolve in [tag], regardless of the device's own locale.
     *
     * Built from the *instrumentation* target context rather than the activity, so it carries the
     * app's resources and not the test APK's.
     */
    private fun localizedContext(tag: String, darkSystem: Boolean? = null, fontScale: Float? = null): Context {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val config = Configuration(base.resources.configuration).apply {
            setLocales(LocaleList(Locale.forLanguageTag(tag)))
            if (fontScale != null) this.fontScale = fontScale
            if (darkSystem != null) {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                    (if (darkSystem) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
            }
        }
        return base.createConfigurationContext(config)
    }

    private fun galleryTab() =
        composeRule.onNode(hasText(composeRule.activity.getString(R.string.nav_gallery_label)) and hasClickAction())

    private fun settingsTab() =
        composeRule.onNode(hasText(composeRule.activity.getString(R.string.nav_settings_label)) and hasClickAction())

    /** Returns the PNG bytes written, so a caller can compare two captures without re-reading them. */
    private fun capture(name: String, nodeTag: String? = null): ByteArray {
        val bitmap = (if (nodeTag == null) composeRule.onRoot()
            else composeRule.onNodeWithTag(nodeTag)).captureToImage().asAndroidBitmap()
        assertTrue("captured a zero-sized bitmap for $name", bitmap.width > 0 && bitmap.height > 0)

        // The app's internal files dir, pulled with `adb exec-out run-as` by the tier script: it
        // needs no storage permission and no assumptions about what adb may read under
        // /sdcard/Android/data on a given API level.
        val dir = File(composeRule.activity.filesDir, SCREENSHOT_DIR_NAME)
        assertTrue("could not create $dir", dir.isDirectory || dir.mkdirs())
        val file = File(dir, "$name.png")
        file.outputStream().use { out ->
            assertTrue("PNG encoding failed for $file", bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
        }
        assertTrue("wrote an empty file at $file", file.length() > 0L)
        return file.readBytes()
    }

    private companion object {
        fun screenshotProState(localeTag: String) = proCardStateOf(
            entitlement = cc.machado.audioblackbox.billing.Entitlement.Free,
            pending = false,
            price = cc.machado.audioblackbox.billing.PriceState.Available(PRO_PRICES.getValue(localeTag)),
        )

        /** Must match the path `scripts/ci/run-instrumented-tier.sh` pulls from. */
        const val SCREENSHOT_DIR_NAME = "screenshots"

        /** Must match the directory names under `distribution/metadata/android/`. */
        const val LOCALE_EN = "en-US"
        val STORE_LOCALES = listOf(LOCALE_EN, "pt-BR", "es-ES", "fr-FR", "de-DE", "it-IT")

        // Screenshot-only prices: each locale is a one-line edit once currencies are confirmed.
        // Free + Available renders the real ProCard with an enabled CTA, without billing timing.
        val PRO_PRICES = mapOf(
            "en-US" to "R$ 14,99",
            "pt-BR" to "R$ 14,99",
            "es-ES" to "R$ 14,99",
            "fr-FR" to "R$ 14,99",
            "de-DE" to "R$ 14,99",
            "it-IT" to "R$ 14,99",
        )

        /** Long enough to be well past any entry transition, so the frame is a settled one. */
        const val ANIMATION_SETTLE_MILLIS = 2_000L

        /**
         * Capture order and file naming. The numeric prefixes match the store asset numbering
         * (`1_dashboard`, `2_gallery`, `3_settings`) so the mapping from capture to published asset
         * is positional and does not need a lookup table.
         */
        val DESTINATIONS = listOf(
            Destination.DASHBOARD to "01-dashboard",
            Destination.GALLERY to "02-gallery",
            Destination.SETTINGS to "03-settings",
        )
    }
}
