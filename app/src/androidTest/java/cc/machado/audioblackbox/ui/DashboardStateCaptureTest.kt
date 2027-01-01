package cc.machado.audioblackbox.ui

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import cc.machado.audioblackbox.audio.CaptureState
import cc.machado.audioblackbox.ui.dashboard.DashboardUiState
import cc.machado.audioblackbox.ui.dashboard.DashboardViewModel
import cc.machado.audioblackbox.ui.dashboard.SaveUiState
import cc.machado.audioblackbox.ui.dashboard.SAVE_BUTTON_TEST_TAG
import cc.machado.audioblackbox.service.MemorySwitchNotice
import cc.machado.audioblackbox.R
import java.io.File
import java.util.Locale
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment

/**
 * Four real-state render fixtures for visual comparison with the approved #543 sheet.
 * These PNGs are additional CI artifacts, never store listing sources or golden images.
 */
@RunWith(AndroidJUnit4::class)
class DashboardStateCaptureTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun state(capture: CaptureState, bufferedMinutes: Long, level: Float = 0f): DashboardUiState =
        DashboardViewModel.mapUiState(
            captureState = capture,
            bufferedMillis = bufferedMinutes * 60_000L,
            capacityMinutes = 30,
            saveState = SaveUiState.Idle,
            inputLevel = level,
        )

    @Test
    fun captureMemorySwitchNoticesInEnglishAndPortuguese() {
        val notice = mutableStateOf(MemorySwitchNotice.SAVING)
        val locale = mutableStateOf(Locale.US)
        val base = composeRule.activity
        composeRule.setContent {
            val localized = base.createConfigurationContext(
                Configuration(base.resources.configuration).apply { setLocale(locale.value) })
            CompositionLocalProvider(LocalContext provides localized,
                LocalConfiguration provides localized.resources.configuration) {
                val entryType = when (notice.value) {
                    MemorySwitchNotice.SWITCH_FAILED -> cc.machado.audioblackbox.notice.NoticeType.SWITCH_FAILED
                    MemorySwitchNotice.ENCODER_FAILED -> cc.machado.audioblackbox.notice.NoticeType.ENCODER_FAILED
                    MemorySwitchNotice.PARTIAL_FILE -> cc.machado.audioblackbox.notice.NoticeType.PARTIAL_FILE
                    else -> null
                }
                HarnessApp(Destination.SETTINGS, memoryNotice = notice.value,
                    noticeEntries = entryType?.let {
                        listOf(cc.machado.audioblackbox.notice.NoticeEntry(it,
                            1_735_689_600_000L, unseen = false))
                    } ?: emptyList())
            }
        }
        val dir = File(base.filesDir, "screenshots")
        assertTrue("could not create $dir", dir.isDirectory || dir.mkdirs())
        val cases = listOf(
            Triple("saving", MemorySwitchNotice.SAVING, R.string.memory_saving_to_switch),
            Triple("switch-failed", MemorySwitchNotice.SWITCH_FAILED, R.string.memory_switch_failed),
            Triple("encoder-failed", MemorySwitchNotice.ENCODER_FAILED, R.string.memory_encoder_failed),
            Triple("partial-file", MemorySwitchNotice.PARTIAL_FILE, R.string.memory_partial_file),
        )
        for ((language, targetLocale) in listOf("en-US" to Locale.US,
            "pt-BR" to Locale.forLanguageTag("pt-BR"))) {
            val localized = base.createConfigurationContext(
                Configuration(base.resources.configuration).apply { setLocale(targetLocale) })
            for ((name, targetNotice, stringId) in cases) {
                composeRule.runOnIdle { locale.value = targetLocale; notice.value = targetNotice }
                val expected = localized.getString(stringId)
                composeRule.onNodeWithText(expected).performScrollTo().assertIsDisplayed()
                capture(dir, "opus-memory-$language-$name")
            }
        }
    }

    @Test
    fun captureDashboardStates() {
        composeRule.runOnUiThread {
            composeRule.activity.enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            )
        }
        // Recording pulses continuously. A manual clock produces a settled, repeatable frame.
        composeRule.mainClock.autoAdvance = false
        val dashboard = mutableStateOf(state(CaptureState.Recording, 18, 0.62f))
        composeRule.setContent { HarnessApp(Destination.DASHBOARD, dashboardUiState = dashboard.value) }

        val cases = listOf(
            "07-dashboard-recording" to state(CaptureState.Recording, 18, 0.62f),
            "08-dashboard-paused" to state(CaptureState.Paused, 18),
            "09-dashboard-empty" to state(CaptureState.Recording, 0, 0.21f),
            "10-dashboard-idle" to state(CaptureState.Idle, 0),
            "11-dashboard-saving" to state(CaptureState.Recording, 18, 0.62f)
                .copy(saveState = SaveUiState.Exporting, saveProgress = 42),
        )
        val dir = File(composeRule.activity.filesDir, "screenshots")
        assertTrue("could not create $dir", dir.isDirectory || dir.mkdirs())
        for (pair in cases) {
            val (name, fixture) = pair
            composeRule.runOnIdle { dashboard.value = fixture }
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.advanceTimeBy(2_000L)
            composeRule.onNodeWithTag(SAVE_BUTTON_TEST_TAG).assertIsDisplayed()
            capture(dir, name)
        }
    }

    /**
     * The CI device is 411x731dp, so other phones are drawn at a density that gives them their
     * height. Heights exclude the 24dp status bar and 48dp 3-button bar, which are not drawn here:
     * a 780dp phone leaves 708dp to the app.
     */
    @Test
    fun captureOtherPhones() {
        composeRule.mainClock.autoAdvance = false
        val dashboard = mutableStateOf(state(CaptureState.Recording, 18, 0.62f))
        val phone = mutableStateOf(360.dp to 708)
        composeRule.setContent {
            val base = LocalDensity.current
            BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                val density = Density(constraints.maxHeight / phone.value.second.toFloat(), base.fontScale)
                CompositionLocalProvider(LocalDensity provides density) {
                    Box(Modifier.fillMaxHeight().width(phone.value.first)) {
                        HarnessApp(Destination.DASHBOARD, dashboardUiState = dashboard.value)
                    }
                }
            }
        }
        val dir = File(composeRule.activity.filesDir, "screenshots")
        assertTrue("could not create $dir", dir.isDirectory || dir.mkdirs())
        val recording = state(CaptureState.Recording, 18, 0.62f)
        for ((name, size, fixture) in listOf(
            Triple("12-dashboard-360x780-recording", 360.dp to 708, recording),
            Triple("13-dashboard-360x780-idle", 360.dp to 708, state(CaptureState.Idle, 0)),
            Triple("14-dashboard-360x780-paused", 360.dp to 708, state(CaptureState.Paused, 18)),
            Triple("15-dashboard-411x914-recording", 411.dp to 842, recording),
        )) {
            composeRule.runOnIdle { phone.value = size; dashboard.value = fixture }
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.advanceTimeBy(2_000L)
            composeRule.onNodeWithTag(SAVE_BUTTON_TEST_TAG).assertIsDisplayed()
            capture(dir, name)
        }
    }

    private fun capture(dir: File, name: String) {
        val bitmap = composeRule.onRoot().captureToImage().asAndroidBitmap()
        assertTrue("$name is empty", bitmap.width > 0 && bitmap.height > 0)
        val file = File(dir, "$name.png")
        file.outputStream().use { output ->
            assertTrue("failed to encode $name", bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
        }
        assertTrue("$name was not written", file.length() > 0L)
    }
}
