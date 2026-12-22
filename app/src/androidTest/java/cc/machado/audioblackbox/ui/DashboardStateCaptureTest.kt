package cc.machado.audioblackbox.ui

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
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
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import cc.machado.audioblackbox.audio.CaptureState
import cc.machado.audioblackbox.ui.dashboard.DashboardUiState
import cc.machado.audioblackbox.ui.dashboard.DashboardViewModel
import cc.machado.audioblackbox.ui.dashboard.SaveUiState
import cc.machado.audioblackbox.ui.dashboard.SAVE_BUTTON_TEST_TAG
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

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
    fun captureFourApprovedDashboardStates() {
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
        )
        val dir = File(composeRule.activity.filesDir, "screenshots")
        assertTrue("could not create $dir", dir.isDirectory || dir.mkdirs())
        for ((index, pair) in cases.withIndex()) {
            val (name, fixture) = pair
            composeRule.runOnIdle { dashboard.value = fixture }
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.advanceTimeBy(2_000L)
            if (index > 0) {
                composeRule.onNodeWithTag(APP_CONTENT_TEST_TAG).performTouchInput { swipeDown() }
                composeRule.mainClock.advanceTimeBy(500L)
            }
            capture(dir, "$name-top")
            composeRule.onNodeWithTag(APP_CONTENT_TEST_TAG).performTouchInput { swipeUp() }
            composeRule.mainClock.advanceTimeBy(500L)
            composeRule.onNodeWithTag(SAVE_BUTTON_TEST_TAG).assertIsDisplayed()
            capture(dir, "$name-save")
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
