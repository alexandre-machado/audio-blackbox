package cc.machado.audioblackbox.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import cc.machado.audioblackbox.audio.CaptureErrorReason
import cc.machado.audioblackbox.audio.CaptureState
import cc.machado.audioblackbox.ui.dashboard.DashboardScreen
import cc.machado.audioblackbox.ui.dashboard.DashboardUiState
import cc.machado.audioblackbox.ui.dashboard.DashboardViewModel
import cc.machado.audioblackbox.ui.dashboard.MEMORY_TAPE_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.MEMORY_TIME_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.MEMORY_WELL_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.SAVE_FRAME_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.STATUS_WELL_TEST_TAG
import cc.machado.audioblackbox.ui.dashboard.SaveUiState
import cc.machado.audioblackbox.ui.dashboard.VU_WELL_TEST_TAG
import cc.machado.audioblackbox.ui.theme.AudioBlackboxTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Leaving the Cockpit tab and coming back must put every instrument exactly where it was. */
@RunWith(AndroidJUnit4::class)
class CockpitStabilityTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val tags = listOf(
        STATUS_WELL_TEST_TAG, VU_WELL_TEST_TAG, MEMORY_WELL_TEST_TAG,
        MEMORY_TIME_TEST_TAG, MEMORY_TAPE_TEST_TAG, SAVE_FRAME_TEST_TAG,
    )

    private fun state(capture: CaptureState, minutes: Long, level: Float = 0f): DashboardUiState =
        DashboardViewModel.mapUiState(
            captureState = capture,
            bufferedMillis = minutes * 60_000L,
            capacityMinutes = 30,
            saveState = SaveUiState.Idle,
            inputLevel = level,
        )

    private fun settle() {
        repeat(3) { composeRule.mainClock.advanceTimeByFrame() }
        composeRule.mainClock.advanceTimeBy(1_000L)
    }

    private fun bounds() = tags.associateWith { composeRule.onScreenTag(it).getUnclippedBoundsInRoot() }

    @Test
    fun leavingAndReturningToTheTabMovesNothing() {
        composeRule.mainClock.autoAdvance = false
        val ui = mutableStateOf(state(CaptureState.Idle, 0))
        val phone = mutableStateOf(360.dp to 708)
        val pager = PagerState { 3 }
        lateinit var scope: CoroutineScope
        composeRule.setContent {
            scope = rememberCoroutineScope()
            val base = LocalDensity.current
            BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                val density = Density(
                    minOf(constraints.maxHeight / phone.value.second.toFloat(), constraints.maxWidth / phone.value.first.value),
                    base.fontScale,
                )
                CompositionLocalProvider(LocalDensity provides density) {
                    Box(Modifier.size(phone.value.first, phone.value.second.dp)) {
                        AudioBlackboxTheme {
                            AppScaffold(Destination.DASHBOARD, {}, showBottomBar = true) {
                                HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
                                    if (page == 0) {
                                        DashboardScreen(
                                            uiState = ui.value,
                                            onToggleEngine = {},
                                            onSaveRecent = {},
                                            onDismissSaveNotice = {},
                                            onStartForwardRecording = {},
                                            onStopForwardRecording = {},
                                            onDismissForwardNotice = {},
                                            gauges = SAMPLE_GAUGES,
                                            saveFormat = cc.machado.audioblackbox.settings.SaveAudioFormat.AAC,
                                        )
                                    } else {
                                        Box(Modifier.fillMaxSize())
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        fun goTo(page: Int) {
            composeRule.runOnIdle { scope.launch { pager.animateScrollToPage(page) } }
            settle()
            composeRule.runOnIdle { check(pager.currentPage == page && !pager.isScrollInProgress) }
        }
        val states = listOf(
            "idle" to state(CaptureState.Idle, 0),
            "recording" to state(CaptureState.Recording, 18, 0.62f),
            "paused" to state(CaptureState.Paused, 18),
            "error" to state(CaptureState.Error(CaptureErrorReason.UNSUPPORTED_CONFIG, "AudioRecord failed"), 0),
        )
        val failures = mutableListOf<String>()
        for (size in listOf(360.dp to 708, 411.dp to 842, 360.dp to 608)) for ((name, fixture) in states) {
            composeRule.runOnIdle { phone.value = size; ui.value = fixture }
            settle()
            var before = bounds()
            for (other in listOf(1, 2, 1)) {
                goTo(other)
                goTo(0)
                val after = bounds()
                for (tag in tags) if (before[tag] != after[tag]) {
                    failures += "$size $name via tab $other: $tag ${before[tag]} -> ${after[tag]}"
                }
                before = after
            }
        }
        assertTrue("${failures.size} moves:\n" + failures.joinToString("\n"), failures.isEmpty())
    }
}
