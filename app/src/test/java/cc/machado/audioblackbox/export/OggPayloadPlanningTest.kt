package cc.machado.audioblackbox.export

import cc.machado.audioblackbox.audio.AudioConfig
import cc.machado.audioblackbox.audio.FormatSegment
import cc.machado.audioblackbox.audio.PauseGap
import cc.machado.audioblackbox.audio.RingBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OggPayloadPlanningTest {
    private val voice = AudioConfig(sampleRateHz = 16_000, channelCount = 1)
    private val balanced = AudioConfig(sampleRateHz = 32_000, channelCount = 1)
    private val fidelity = AudioConfig(sampleRateHz = 44_100, channelCount = 2)

    @Test fun `same-format windows retain exact non-millisecond byte lengths at every preset and batch`() {
        for (config in listOf(voice, balanced, fidelity)) {
            for (batch in listOf(3_584, 4_096, 7_168)) {
                val ring = RingBuffer(64 * 1024, initialConfig = config)
                ring.write(ByteArray(batch))
                ring.write(ByteArray(batch))
                val plan = plan(ring, config)
                assertEquals("$config / $batch", 2L * batch, plan.totalOutputBytes)
                assertEquals(2L * batch, drain(ring, plan))
            }
        }
    }

    @Test fun `converted windows in both directions verify source bytes rather than estimated output`() {
        for ((first, second) in listOf(voice to fidelity, fidelity to voice)) {
            val ring = RingBuffer(64 * 1024, initialConfig = first)
            ring.write(ByteArray(3_584))
            ring.setFormat(second)
            ring.write(ByteArray(7_168))
            val plan = plan(ring, second)
            assertEquals(10_752L, plan.segments.filterIsInstance<PlanSegment.Raw>().sumOf { it.length })
            assertTrue(drain(ring, plan) > 0)
        }
    }

    @Test fun `paused window still drains every planned source byte`() {
        val ring = RingBuffer(64 * 1024, initialConfig = fidelity)
        ring.write(ByteArray(7_168))
        val plan = plan(ring, fidelity, listOf(PauseGap(1_000_010, 1_001_010)), 60_000)
        assertTrue(plan.segments.any { it is PlanSegment.Silence })
        assertEquals(plan.totalOutputBytes, drain(ring, plan))

    }

    @Test fun `one-minute cut keeps exact source bytes at a non-millisecond batch boundary`() {
        val ring = RingBuffer(2 * 1024 * 1024, initialConfig = voice)
        ring.write(ByteArray(32_000 * 61 + 3_584))
        val cut = plan(ring, voice, durationMillis = 60_000)
        assertEquals(1_920_000L, cut.segments.filterIsInstance<PlanSegment.Raw>().sumOf { it.length })
        assertEquals(1_920_000L, cut.totalOutputBytes)
        assertEquals(cut.totalOutputBytes, drain(ring, cut))
    }

    @Test fun `reader rejects a real missing source range instead of accepting a short file`() {
        val ring = RingBuffer(64 * 1024, initialConfig = voice)
        ring.write(ByteArray(3_584))
        val plan = BoundedExportPlanner.plan(0, 7_168, 1_000_000, emptyList(), voice, 60_000)
        val reader = BoundedExportReader(plan, ring::readSince, 4_096)
        while (reader.nextChunk() != null) { /* drain until the missing range */ }
        assertTrue(runCatching { reader.verifyComplete() }.isFailure)
        reader.close()
    }

    private fun plan(ring: RingBuffer, target: AudioConfig, gaps: List<PauseGap> = emptyList(),
        durationMillis: Long = 60_000): BoundedExportPlan = BoundedExportPlanner.plan(
        startCursor = 0, rawLength = ring.writeCursor(), windowStart = 1_000_000,
        gaps = gaps, segments = ring.activeSegments(), targetConfig = target,
        targetDurationMillis = durationMillis,
    )

    private fun drain(ring: RingBuffer, plan: BoundedExportPlan): Long {
        val reader = BoundedExportReader(plan, ring::readSince, 4_096)
        var bytes = 0L
        try {
            while (true) bytes += reader.nextChunk()?.size ?: break
            reader.verifyComplete()
        } finally {
            reader.close()
        }
        return bytes
    }
}
