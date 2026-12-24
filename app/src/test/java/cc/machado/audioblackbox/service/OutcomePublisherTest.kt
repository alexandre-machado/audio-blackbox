package cc.machado.audioblackbox.service

import cc.machado.audioblackbox.export.ExportState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OutcomePublisherTest {
    /**
     * Oracle: a save made inside the first one's 8 s window is published immediately, and only its
     * own full window ends it. Collecting without cancelling the wait fails both.
     */
    @Test
    fun newerOutcomeIsPublishedAtOnceAndKeepsItsOwnWindow() = runTest {
        val first = ExportState.Success("first.m4a", 1)
        val second = ExportState.Success("second.m4a", 2)
        val engine = MutableStateFlow<ExportState>(ExportState.Idle)
        val published = mutableListOf<ExportState>()
        val acknowledged = mutableListOf<ExportState>()
        backgroundScope.launch {
            publishOutcomes(
                engine,
                8_000L,
                expires = { it is ExportState.Success },
                publish = { published += it },
                acknowledge = {
                    acknowledged += it
                    engine.value = ExportState.Idle
                },
            )
        }
        runCurrent()
        engine.value = first
        runCurrent()
        advanceTimeBy(2_000L)
        engine.value = ExportState.Exporting
        runCurrent()
        engine.value = second
        runCurrent()
        assertEquals(listOf(ExportState.Idle, first, ExportState.Exporting, second), published)
        advanceTimeBy(7_900L)
        runCurrent()
        assertEquals(emptyList<ExportState>(), acknowledged)
        advanceTimeBy(200L)
        runCurrent()
        assertEquals(listOf<ExportState>(second), acknowledged)
        assertEquals(ExportState.Idle, published.last())
    }
}
