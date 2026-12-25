package cc.machado.audioblackbox.ui.dashboard

import cc.machado.audioblackbox.audio.CaptureState
import cc.machado.audioblackbox.audio.QualityPreset
import cc.machado.audioblackbox.export.ExportFailureReason
import cc.machado.audioblackbox.export.ExportState
import cc.machado.audioblackbox.export.ForwardRecordingFailureReason
import cc.machado.audioblackbox.export.ForwardRecordingState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.resetMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DashboardOutcomePresentationTest {
    // Reset only after runTest has cancelled its background collectors: they still dispatch to Main.
    @Before
    fun setMainDispatcher() = Dispatchers.setMain(StandardTestDispatcher())

    @After
    fun resetMainDispatcher() = Dispatchers.resetMain()

    /** Oracle: only errors and engine-reported free-cap success enter the scrollable card path. */
    @Test
    fun ordinarySuccessHasNoCardButFailuresAndFreeLimitKeepTheirCards() {
        assertFalse(SaveUiState.Idle.needsOutcomeCard())
        assertFalse(SaveUiState.Exporting.needsOutcomeCard())
        assertFalse(SaveUiState.Success("saved.m4a").needsOutcomeCard())
        assertTrue(SaveUiState.Error(
            ExportFailureReason.SINK_OPEN_FAILED, "rejected", 1L, 1_000L, 30 * 60_000L, QualityPreset.DEFAULT,
        ).needsOutcomeCard())
        assertFalse(ForwardRecordingUiState.Idle.needsOutcomeCard())
        assertFalse(ForwardRecordingUiState.Success("live.aac", 4096).needsOutcomeCard())
        assertTrue(ForwardRecordingUiState.Success("limited.aac", 4096, freeLimitReached = true).needsOutcomeCard())
        assertTrue(ForwardRecordingUiState.Error(
            ForwardRecordingFailureReason.CAPTURE_NOT_ACTIVE, "inactive", 1L, 30 * 60_000L, QualityPreset.DEFAULT,
        ).needsOutcomeCard())
    }

    /**
     * Oracle: the production ViewModel keeps acknowledged successes hidden when the UI collector
     * leaves and returns; a later real result is still delivered. A local-only dismissal fails.
     */
    @Test
    fun consumingSuccessSurvivesResubscriptionWithoutSuppressingTheNextResult() = runTest {
        val exports = MutableStateFlow<ExportState>(ExportState.Idle)
        val forwards = MutableStateFlow<ForwardRecordingState>(ForwardRecordingState.Idle)
        val model = DashboardViewModel(
            captureState = MutableStateFlow(CaptureState.Paused),
            bufferedDurationMillisProvider = { 60_000L },
            capacityMinutesFlow = MutableStateFlow(30),
            exportState = exports,
            forwardRecordingState = forwards,
        )
        var collector = backgroundScope.launch { model.uiState.collect {} }
        runCurrent()
        exports.value = ExportState.Success("first.m4a", 4096)
        forwards.value = ForwardRecordingState.Success("first.aac", 4096)
        runCurrent()
        assertEquals(SaveUiState.Success("first.m4a"), model.uiState.value.saveState)
        assertEquals(ForwardRecordingUiState.Success("first.aac", 4096), model.uiState.value.forwardRecordingState)
        model.dismissSaveNotice()
        model.dismissForwardRecordingNotice()
        runCurrent()
        collector.cancel()
        // Past WhileSubscribed's stop timeout, so the upstream really stops and restarts.
        advanceTimeBy(6_000L)
        runCurrent()
        collector = backgroundScope.launch { model.uiState.collect {} }
        runCurrent()
        assertEquals(SaveUiState.Idle, model.uiState.value.saveState)
        assertEquals(ForwardRecordingUiState.Idle, model.uiState.value.forwardRecordingState)
        exports.value = ExportState.Success("second.m4a", 8192)
        forwards.value = ForwardRecordingState.Success("second.aac", 8192)
        runCurrent()
        assertEquals(SaveUiState.Success("second.m4a"), model.uiState.value.saveState)
        assertEquals(ForwardRecordingUiState.Success("second.aac", 8192), model.uiState.value.forwardRecordingState)
        collector.cancel()
    }

    /**
     * Oracle: the service keeps the old Success until Recording arrives. Clearing the dismissal as
     * soon as Live is tapped shows the old file again while the new recording is starting.
     */
    @Test
    fun restartingLiveDoesNotShowThePreviousFileAgain() = runTest {
        val forwards = MutableStateFlow<ForwardRecordingState>(ForwardRecordingState.Idle)
        val model = DashboardViewModel(
            captureState = MutableStateFlow(CaptureState.Recording),
            bufferedDurationMillisProvider = { 60_000L },
            capacityMinutesFlow = MutableStateFlow(30),
            exportState = MutableStateFlow(ExportState.Idle),
            forwardRecordingState = forwards,
        )
        backgroundScope.launch { model.uiState.collect {} }
        runCurrent()
        forwards.value = ForwardRecordingState.Success("first.aac", 4096)
        runCurrent()
        model.dismissForwardRecordingNotice()
        runCurrent()
        model.startForwardRecording()
        runCurrent()
        assertEquals(ForwardRecordingUiState.Idle, model.uiState.value.forwardRecordingState)
        forwards.value = ForwardRecordingState.Success("second.aac", 8192)
        runCurrent()
        assertEquals(ForwardRecordingUiState.Success("second.aac", 8192), model.uiState.value.forwardRecordingState)
    }

    /**
     * Oracle: with the last file still reported by the service, a second Save is dispatched, does
     * not show the first file again, and delivers its own result. Requiring Idle drops the tap.
     */
    @Test
    fun savingAgainRightAwayIsDispatchedWithoutReplayingTheFirstFile() = runTest {
        val exports = MutableStateFlow<ExportState>(ExportState.Idle)
        var dispatched = 0
        val model = DashboardViewModel(
            captureState = MutableStateFlow(CaptureState.Recording),
            bufferedDurationMillisProvider = { 60_000L },
            capacityMinutesFlow = MutableStateFlow(30),
            exportState = exports,
            onSaveIntent = { dispatched++ },
        )
        backgroundScope.launch { model.uiState.collect {} }
        runCurrent()
        exports.value = ExportState.Success("first.m4a", 4096)
        runCurrent()
        model.dismissSaveNotice()
        runCurrent()
        model.requestSave()
        model.requestSave()
        runCurrent()
        assertEquals("One dispatch for a double tap", 1, dispatched)
        assertEquals(SaveUiState.Idle, model.uiState.value.saveState)
        exports.value = ExportState.Exporting
        runCurrent()
        model.requestSave()
        assertEquals("A running export still blocks", 1, dispatched)
        exports.value = ExportState.Success("second.m4a", 8192)
        runCurrent()
        assertEquals(SaveUiState.Success("second.m4a"), model.uiState.value.saveState)
    }

    /** Oracle: a retry within the service's 8-second terminal window cannot flash the dismissed
     * error during intent delivery, but the same error from a new export must be visible. */
    @Test
    fun retryKeepsOldErrorDismissedUntilExportingAndShowsAnIdenticalNewError() = runTest {
        val error = ExportState.Error(ExportFailureReason.WRITE_FAILED, "disk full")
        val exports = MutableStateFlow<ExportState>(error)
        val progress = MutableStateFlow<Int?>(null)
        var dispatched = 0
        val model = DashboardViewModel(
            captureState = MutableStateFlow(CaptureState.Recording),
            bufferedDurationMillisProvider = { 60_000L },
            capacityMinutesFlow = MutableStateFlow(30),
            exportState = exports,
            exportProgress = progress,
            onSaveIntent = { dispatched++ },
        )
        backgroundScope.launch { model.uiState.collect {} }
        runCurrent()
        model.dismissSaveNotice()
        runCurrent()
        model.requestSave()
        runCurrent()
        assertEquals(1, dispatched)
        assertEquals(SaveUiState.Idle, model.uiState.value.saveState)
        advanceTimeBy(250L) // Virtual time: still waiting for delivery, well inside the 8 s window.
        runCurrent()
        assertEquals(SaveUiState.Idle, model.uiState.value.saveState)
        progress.value = 0
        exports.value = ExportState.Exporting
        runCurrent()
        assertEquals(SaveUiState.Exporting, model.uiState.value.saveState)
        assertEquals(0, model.uiState.value.saveProgress)
        progress.value = 42
        runCurrent()
        assertEquals(42, model.uiState.value.saveProgress)
        progress.value = null
        exports.value = error.copy()
        runCurrent()
        assertEquals("disk full", (model.uiState.value.saveState as SaveUiState.Error).message)
        assertEquals(null, model.uiState.value.saveProgress)
    }
}
