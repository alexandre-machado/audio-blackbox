package cc.machado.audioblackbox.export

import cc.machado.audioblackbox.audio.AudioConfig
import cc.machado.audioblackbox.audio.PauseGap
import org.junit.Assert.assertEquals
import org.junit.Test

class BoundedExportPlannerIssue513Test {
    /**
     * DOCUMENTS CURRENT BEHAVIOUR, NOT the desired contract: https://github.com/alexandre-machado/audio-blackbox/issues/513
     * Uses the reported timestamp suffixes with their shared omitted prefix removed.
     * Oracle: the production planner returns these exact three segments, including only G1's
     * 67,968 silence bytes. Keeping G2 or changing either raw range fails this characterization;
     * that does not imply dropping G2 is correct. Revisit this test when the contract is decided.
     */
    @Test
    fun currentBehaviour_dropsGapPastComputedWindowEnd_issue513() {
        val config = AudioConfig(sampleRateHz = 16_000, channelCount = 1)
        val plan = BoundedExportPlanner.plan(
            startCursor = 0L,
            rawLength = 112_320L,
            windowStart = 74_939L,
            gaps = listOf(PauseGap(78_325L, 80_449L), PauseGap(81_135L, 83_230L)),
            config = config,
            targetDurationMillis = 30_000L, // No trimming; the issue's window fits entirely.
        )

        assertEquals(
            "Issue #513 current output only; G2's omission is not an endorsed contract",
            listOf(
                PlanSegment.Raw(0L, 108_352L, config),
                PlanSegment.Silence(67_968L),
                PlanSegment.Raw(108_352L, 3_968L, config),
            ),
            plan.segments,
        )
        assertEquals(180_288L, plan.totalOutputBytes)
    }
}
