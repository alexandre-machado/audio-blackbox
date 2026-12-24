package cc.machado.audioblackbox.ui.dashboard

import cc.machado.audioblackbox.R
import cc.machado.audioblackbox.audio.CaptureErrorReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * JVM oracles for the v3 dashboard's state mapping (issue #543). Each states the production
 * behaviour that must break for it to fail.
 */
class DashboardPresentationTest {

    private val error = CaptureStatus.Error(CaptureErrorReason.AUDIO_RECORD_INIT_FAILED, "boom")

    /** Oracle: the four annunciator tones. Fails if Paused borrows the recording/brand colour. */
    @Test fun eachStatusHasItsOwnTone() {
        assertEquals(StatusTone.RECORDING, chassisStatus(CaptureStatus.Recording).tone)
        assertEquals(StatusTone.PAUSED, chassisStatus(CaptureStatus.Paused).tone)
        assertEquals(StatusTone.OFF, chassisStatus(CaptureStatus.Idle).tone)
        assertEquals(StatusTone.ERROR, chassisStatus(error).tone)
    }

    /** Oracle: the old "TELEPHONY INTERRUPTION" untruth is gone; paused says the mic is in use. */
    @Test fun pausedSubtitleNamesTheMicrophoneNotTelephony() {
        assertEquals(R.string.dashboard_state_paused_sub, chassisStatus(CaptureStatus.Paused).sub)
    }

    /**
     * Oracle: the "another app is using the microphone, resumes by itself" explanation is attached
     * to Paused and to nothing else, and the idle "no audio in memory" line needs an empty buffer.
     */
    @Test fun explanationFollowsTheRealCause() {
        assertEquals(R.string.dashboard_paused_explanation, statusExplanationRes(CaptureStatus.Paused, 60_000L))
        for (other in listOf(CaptureStatus.Recording, CaptureStatus.Idle, error)) {
            assertNotEquals(R.string.dashboard_paused_explanation, statusExplanationRes(other, 0L))
        }
        assertEquals(R.string.dashboard_switch_warning, statusExplanationRes(CaptureStatus.Recording, 0L))
        assertEquals(R.string.dashboard_idle_empty_explanation, statusExplanationRes(CaptureStatus.Idle, 0L))
        assertEquals(R.string.dashboard_idle_explanation, statusExplanationRes(CaptureStatus.Idle, 1_000L))
        assertEquals(
            R.string.capture_error_audio_record_init_failed,
            statusExplanationRes(error, 0L),
        )
    }

    private fun switchOf(status: CaptureStatus, pending: Boolean = false) =
        DashboardViewModel.mapEngineSwitchState(status, pending)

    /** Oracle: pending toggles announce starting/stopping instead of the settled state. */
    @Test fun switchStateAnnouncesPendingAndPausedAndError() {
        assertEquals(
            R.string.dashboard_engine_switch_state_starting,
            engineSwitchStateRes(CaptureStatus.Idle, switchOf(CaptureStatus.Idle, pending = true)),
        )
        assertEquals(
            R.string.dashboard_engine_switch_state_stopping,
            engineSwitchStateRes(CaptureStatus.Recording, switchOf(CaptureStatus.Recording, pending = true)),
        )
        assertEquals(
            R.string.dashboard_engine_switch_state_paused,
            engineSwitchStateRes(CaptureStatus.Paused, switchOf(CaptureStatus.Paused)),
        )
        assertEquals(R.string.dashboard_engine_switch_state_error, engineSwitchStateRes(error, switchOf(error)))
        assertEquals(
            R.string.dashboard_engine_switch_state_on,
            engineSwitchStateRes(CaptureStatus.Recording, switchOf(CaptureStatus.Recording)),
        )
        assertEquals(
            R.string.dashboard_engine_switch_state_off,
            engineSwitchStateRes(CaptureStatus.Idle, switchOf(CaptureStatus.Idle)),
        )
    }

    /**
     * Oracle: the Save caption never claims more audio than the buffer holds for >= 1 s, and never
     * reads "0 s" for a non-empty sub-second buffer (`1..999 ms` clamps to 1 s). Fails if minutes
     * are rounded instead of floored, if sub-second audio produces `Seconds(0)`, or if the 60 s
     * boundary is off by one.
     */
    @Test fun bufferedSpanFloorsAndNeverRoundsUp() {
        assertEquals(BufferedSpan.Minutes(18), bufferedSpan(18 * 60_000L))
        assertEquals(BufferedSpan.Minutes(18), bufferedSpan(18 * 60_000L + 59_999L))
        assertEquals(BufferedSpan.Seconds(59), bufferedSpan(59_999L))
        assertEquals(BufferedSpan.Seconds(30), bufferedSpan(30_000L))
        assertEquals(BufferedSpan.Minutes(1), bufferedSpan(60_000L))
        assertEquals(BufferedSpan.Minutes(1), bufferedSpan(119_999L))
        assertEquals(BufferedSpan.Seconds(1), bufferedSpan(1_000L))
        assertEquals(BufferedSpan.Seconds(1), bufferedSpan(1_999L))
        assertEquals(BufferedSpan.Seconds(1), bufferedSpan(999L))
        assertEquals(BufferedSpan.Seconds(1), bufferedSpan(500L))
        assertEquals(BufferedSpan.Seconds(1), bufferedSpan(1L))
        assertEquals(BufferedSpan.Seconds(0), bufferedSpan(0L))
        assertEquals(BufferedSpan.Seconds(0), bufferedSpan(-5L))
    }

    /**
     * Oracle: singular caption resources are selected for 1 min and 1 s (including sub-second
     * non-empty buffers), and plural resources for counts != 1.
     */
    @Test fun bufferedSpanCaptionUsesSingularForOneAndPluralOtherwise() {
        assertEquals(
            R.string.dashboard_save_caption_last_min_one,
            bufferedSpanCaptionRes(BufferedSpan.Minutes(1)),
        )
        assertEquals(
            R.string.dashboard_save_caption_last_min,
            bufferedSpanCaptionRes(BufferedSpan.Minutes(2)),
        )
        assertEquals(
            R.string.dashboard_save_caption_last_min,
            bufferedSpanCaptionRes(BufferedSpan.Minutes(18)),
        )
        assertEquals(
            R.string.dashboard_save_caption_last_sec_one,
            bufferedSpanCaptionRes(BufferedSpan.Seconds(1)),
        )
        assertEquals(
            R.string.dashboard_save_caption_last_sec_one,
            bufferedSpanCaptionRes(bufferedSpan(500L)),
        )
        assertEquals(
            R.string.dashboard_save_caption_last_sec,
            bufferedSpanCaptionRes(BufferedSpan.Seconds(2)),
        )
        assertEquals(
            R.string.dashboard_save_caption_last_sec,
            bufferedSpanCaptionRes(BufferedSpan.Seconds(30)),
        )
    }

    /**
     * Oracle: the 30-segment tape. A full buffer lights all segments, an empty one none, a partial
     * one only whole filled segments (floor), and over-capacity input never exceeds the count.
     * Mutation check: replacing `* segmentCount / capacityMillis` with rounding makes the
     * 59 s / 30 min case light a segment that is not filled and fails the assertion below.
     */
    @Test fun tapeLightsOnlyFilledSegments() {
        val capacity = 30 * 60_000L
        assertEquals(30, tapeSegmentsLit(capacity, capacity, 30))
        assertEquals(0, tapeSegmentsLit(0L, capacity, 30))
        assertEquals(18, tapeSegmentsLit(18 * 60_000L, capacity, 30))
        assertEquals(0, tapeSegmentsLit(59_000L, capacity, 30))
        assertEquals(1, tapeSegmentsLit(60_000L, capacity, 30))
        assertEquals(30, tapeSegmentsLit(capacity * 2, capacity, 30))
        assertEquals(0, tapeSegmentsLit(60_000L, 0L, 30))
    }
}
