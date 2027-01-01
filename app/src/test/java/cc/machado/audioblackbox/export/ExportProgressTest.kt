package cc.machado.audioblackbox.export

import cc.machado.audioblackbox.audio.AudioConfig
import cc.machado.audioblackbox.audio.PauseGap
import cc.machado.audioblackbox.audio.RingBuffer
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExportProgressTest {
    private val config = AudioConfig(sampleRateHz = 1000, channelCount = 1)

    private class Target(val onCommit: () -> Unit = {}) : ExportTarget {
        override val outputStream = ByteArrayOutputStream()
        var committed = false
        var aborted = false
        override fun commit() { onCommit(); committed = true }
        override fun abort() { aborted = true }
    }

    private fun engine(
        target: Target,
        encoder: PayloadEncoder = WavPayloadEncoder,
        open: () -> Unit = {},
        minDuration: Long = 0,
        clock: () -> Long = { 0L },
        gaps: List<PauseGap> = emptyList(),
        chunkSize: Int = 2,
    ): ExportEngine {
        // One second of real PCM, below capacity so startup headroom never trims the oracle.
        val ring = RingBuffer(capacityBytes = 4000, bytesPerSecond = config.bytesPerSecond)
        ring.write(ByteArray(2000) { 7 })
        return ExportEngine(
            config = config,
            readSinceProvider = { cursor, max -> ring.readSince(cursor, max) },
            writeCursorProvider = { ring.writeCursor() },
            oldestCursorProvider = { ring.oldestCursor() },
            capacityBytesProvider = { ring.capacityBytes },
            exportFloorAdvancerProvider = { null },
            estimateTimestampProvider = { 0L },
            gapsProvider = { gaps },
            sink = object : ExportSink {
                override fun open(displayName: String, mimeType: String): ExportTarget {
                    open()
                    return target
                }
            },
            payloadEncoder = encoder,
            drainChunkSizeBytes = chunkSize, // Default: ten real chunks per point, no fractional emissions.
            minExportDurationMillis = minDuration,
            clock = clock,
        )
    }

    /** Oracle: real WAV consumption emits exactly whole points in order; commit still sees 99.
     * 100 is observed only on a committed target, and completion clears it. Removing counting,
     * counting headers, rounding up or reporting 100 before commit breaks these assertions. */
    @Test
    fun progressIsMonotonicCappedUntilCommitAndResetsForEverySave() = runTest {
        lateinit var engine: ExportEngine
        val target = Target { assertEquals(99, engine.progress.value) }
        engine = engine(target, open = { assertEquals(0, engine.progress.value) })
        val observed = mutableListOf<Int?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            engine.progress.collect {
                if (it == 100) assertTrue("100 requires a committed file", target.committed)
                observed += it
            }
        }
        repeat(2) {
            target.committed = false
            assertTrue(engine.export(1000, 0) is ExportState.Success)
            assertNull(engine.progress.value)
        }
        val oneSave: List<Int?> = (0..100).toList() + listOf(null)
        assertEquals(listOf<Int?>(null) + oneSave + oneSave, observed)
    }

    /** Oracle: the minimum visible period holds the real committed 100, without interpolation.
     * The injected clock advances to the deadline, so no wall-clock sleeping is needed. */
    @Test
    fun shortSaveReaches100DuringTheMinimumDisplayWindow() {
        lateinit var engine: ExportEngine
        var clockReads = 0
        engine = engine(Target(), minDuration = 500, clock = {
            if (clockReads++ == 0) 0L else {
                assertEquals(ExportState.Exporting, engine.state.value)
                assertEquals(100, engine.progress.value)
                500L
            }
        })
        assertTrue(engine.export(1000, 0) is ExportState.Success)
        assertNull(engine.progress.value)
    }

    /** Oracle: planned silence counts in both numerator and denominator. After 500 raw bytes
     * the 3000-byte timeline is 16%, and after another 1000 silent bytes it is 50%. Counting
     * ring bytes, or dividing by the 2000-byte input window, produces different values. */
    @Test
    fun progressCountsOutputTimelineIncludingInterruptionSilence() {
        lateinit var engine: ExportEngine
        var chunksSeen = 0
        val encoder = object : PayloadEncoder {
            override val mimeType = WavPayloadEncoder.mimeType
            override val fileExtension = WavPayloadEncoder.fileExtension
            override fun encode(config: AudioConfig, totalPayloadBytes: Long, chunks: PayloadChunkSource,
                                out: OutputStream, isCancelled: () -> Boolean) {
                assertEquals(3000L, totalPayloadBytes)
                val observedSource = PayloadChunkSource {
                    chunks.nextChunk()?.also { chunk ->
                        chunksSeen++
                        when (chunksSeen) {
                            5 -> assertEquals(16, engine.progress.value)
                            15 -> assertEquals(50, engine.progress.value)
                        }
                        if (chunksSeen in 6..15) assertTrue(chunk.all { it == 0.toByte() })
                    }
                }
                WavPayloadEncoder.encode(config, totalPayloadBytes, observedSource, out, isCancelled)
            }
        }
        engine = engine(Target(), encoder, gaps = listOf(PauseGap(250, 750)), chunkSize = 100)
        assertTrue(engine.export(1500, 0) is ExportState.Success)
        assertEquals(30, chunksSeen)
        assertNull(engine.progress.value)
    }

    private fun encoder(action: (PayloadChunkSource) -> Unit) = object : PayloadEncoder {
        override val mimeType = "audio/wav"
        override val fileExtension = "wav"
        override fun encode(config: AudioConfig, totalPayloadBytes: Long, chunks: PayloadChunkSource,
                            out: OutputStream, isCancelled: () -> Boolean) = action(chunks)
    }

    /** Oracle: write failure and explicit cancel after measurable work abort the destination,
     * publish no 100 and clear progress. A reset only on Success leaves a non-null value here. */
    @Test
    fun failureAndCancellationClearProgressWithoutClaimingCompletion() = runTest {
        for (cancel in listOf(false, true)) {
            lateinit var engine: ExportEngine
            val target = Target()
            engine = engine(target, encoder { chunks ->
                repeat(100) { chunks.nextChunk() }
                assertEquals(10, engine.progress.value)
                if (cancel) engine.cancel() else throw IOException("disk full")
            })
            val observed = mutableListOf<Int?>()
            val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                engine.progress.collect { observed += it }
            }
            val result = engine.export(1000, 0) as ExportState.Error
            assertEquals(if (cancel) ExportFailureReason.CANCELLED else ExportFailureReason.WRITE_FAILED, result.reason)
            assertTrue(target.aborted)
            assertFalse(target.committed)
            assertFalse(100 in observed)
            assertNull(engine.progress.value)
            job.cancel()
        }
    }

    /** Oracle: early open errors and commit errors also leave no progress; a failed commit
     * must never emit 100 even though all PCM has already reached the encoder. */
    @Test
    fun openAndCommitErrorsClearProgress() = runTest {
        for (failOpen in listOf(true, false)) {
            lateinit var engine: ExportEngine
            val target = Target {
                assertEquals(99, engine.progress.value)
                throw IOException("commit failed")
            }
            engine = engine(target, open = { if (failOpen) throw IOException("open failed") })
            val observed = mutableListOf<Int?>()
            val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                engine.progress.collect { observed += it }
            }
            assertTrue(engine.export(1000, 0) is ExportState.Error)
            assertNull(engine.progress.value)
            assertFalse(100 in observed)
            job.cancel()
        }
    }

    /** Oracle: coroutine cancellation keeps its exception semantics while clearing the flow
     * and deleting the pending destination, even after progress has started. */
    @Test
    fun coroutineCancellationClearsProgressAndAborts() {
        val target = Target()
        val engine = engine(target, encoder { chunks ->
            repeat(100) { chunks.nextChunk() }
            throw CancellationException("cancelled")
        })
        assertThrows(CancellationException::class.java) { engine.export(1000, 0) }
        assertTrue(target.aborted)
        assertFalse(target.committed)
        assertNull(engine.progress.value)
        assertTrue(engine.state.value is ExportState.Error)
    }
}
