package cc.machado.audioblackbox.service

import cc.machado.audioblackbox.BuildConfig
import cc.machado.audioblackbox.audio.AudioCaptureEngine
import cc.machado.audioblackbox.audio.AudioConfig
import cc.machado.audioblackbox.audio.AutomaticMemoryPolicy
import cc.machado.audioblackbox.audio.CaptureErrorReason
import cc.machado.audioblackbox.audio.CaptureState
import cc.machado.audioblackbox.audio.MemoryFormatSwitchCoordinator.MemoryProfile
import cc.machado.audioblackbox.audio.OpusMemorySession
import cc.machado.audioblackbox.audio.OpusPacketBlockStore
import cc.machado.audioblackbox.audio.QualityPreset
import cc.machado.audioblackbox.export.OpusEncoding
import cc.machado.audioblackbox.export.StreamingExportSink
import cc.machado.audioblackbox.settings.SaveAudioFormat
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.mockito.kotlin.mock

class OpusAutomaticMemoryManagerTest {
    private fun automaticSession(
        preset: QualityPreset = QualityPreset.VOICE,
        initialCeilingBytes: Long = OpusMemorySession.AUTOMATIC_MAX_TOTAL_BYTES,
        clockNanos: () -> Long = { 0L },
    ): OpusMemorySession {
        val config = preset.config(AutomaticMemoryPolicy.MIN_MINUTES)
        return OpusMemorySession(
            profile = MemoryProfile(SaveAudioFormat.OPUS, config),
            sink = mock<StreamingExportSink>(),
            totalCeilingBytes = initialCeilingBytes,
            automaticMemory = true,
            workerNanoTime = clockNanos,
        )
    }

    private fun appendNominalMinutes(session: OpusMemorySession, minutes: Int) {
        val packet = ByteArray(OpusEncoding.bitrate(session.profile.config) / 8 / 50) { 0x33 }
        repeat(minutes * 60 * 50) {
            assertEquals(OpusPacketBlockStore.AppendResult.ADDED,
                session.store.append(packet, 960))
        }
    }

    /** Oracle: a running memory measurement's heap load must never shrink the automatic Opus
     * ceiling or delete retained audio while system RAM remains healthy. */
    @Test fun measurementHeapLoadDuringAutomaticOpusDoesNotCutAudio() {
        val session = automaticSession()
        appendNominalMinutes(session, 8)
        val retainedBefore = session.bufferedDurationMillis
        val port = FakePort(session).apply {
            measuring = true
            heapCeiling = 0
            playCeiling = 0
            systemCeiling = 64
        }
        val manager = OpusAutomaticMemoryManager(port)

        assertNull(manager.manageAutomaticMemory(forcePressure = false, nowMs = 5_000L))
        assertEquals(0, port.cancellations)
        assertEquals(0, port.reclaims)
        assertEquals(OpusMemorySession.AUTOMATIC_MAX_TOTAL_BYTES, session.currentTotalCeilingBytes)
        assertEquals(0L, session.store.totalCutDurationSamples48k)
        assertEquals(retainedBefore, session.bufferedDurationMillis)
        assertFalse(port.warning)
        assertEquals(0, port.memoryCutNotices)
    }

    /** Oracle: uncollected garbage left after a measurement must trigger reclaim() before any
     * automatic Opus cut, preserving all retained audio when heap space recovers. */
    @Test fun uncollectedGarbageAfterMeasurementReclaimsBeforeCuttingOpus() {
        val session = automaticSession()
        appendNominalMinutes(session, 8)
        val retainedBefore = session.bufferedDurationMillis
        val port = FakePort(session).apply {
            measuring = false
            heapCeiling = 0
            playCeiling = 0
            systemCeiling = 64
            cleanHeapAfterReclaim = 64
            cleanPlayAfterReclaim = 64
        }
        val manager = OpusAutomaticMemoryManager(port)

        assertNull(manager.manageAutomaticMemory(forcePressure = false, nowMs = 5_000L))
        assertEquals(1, port.reclaims)
        assertEquals(OpusMemorySession.AUTOMATIC_MAX_TOTAL_BYTES, session.currentTotalCeilingBytes)
        assertEquals(0L, session.store.totalCutDurationSamples48k)
        assertEquals(retainedBefore, session.bufferedDurationMillis)
        assertFalse(port.warning)
        assertEquals(0, port.memoryCutNotices)
    }

    /** Oracle: a memory callback during a measurement cancels the measurement, reclaims its load,
     * and skips any cut if the clean re-sample removes the pressure. */
    @Test fun callbackDuringMeasurementCancelsAndRemeasuresOpusBeforeCutting() {
        val session = automaticSession()
        appendNominalMinutes(session, 8)
        val port = FakePort(session).apply {
            measuring = true
            loadHeld = true
            loadedSystemCeiling = 8
            systemCeiling = 64
        }
        val manager = OpusAutomaticMemoryManager(port)

        assertNull(manager.manageAutomaticMemory(forcePressure = true, nowMs = 5_000L))
        assertEquals(1, port.cancellations)
        assertEquals(1, port.reclaims)
        assertTrue("must sample again after releasing the measurement load", port.ceilingSamples >= 2)
        assertEquals(0L, session.store.totalCutDurationSamples48k)
        assertFalse(port.warning)
        assertEquals(0, port.memoryCutNotices)
    }

    /** Oracle: an incomplete measurement cancellation must never fall through to cut Opus audio
     * against the measurement's loaded heap. */
    @Test fun incompleteMeasurementCancellationNeverCutsOpus() {
        val session = automaticSession()
        appendNominalMinutes(session, 8)
        val port = FakePort(session).apply {
            measuring = true
            loadHeld = true
            cancellationCompletes = false
            loadedSystemCeiling = 2
        }
        val manager = OpusAutomaticMemoryManager(port)

        assertNull(manager.manageAutomaticMemory(forcePressure = true, nowMs = 5_000L))
        assertEquals(0, port.reclaims)
        assertEquals(0L, session.store.totalCutDurationSamples48k)
    }

    /** Oracle: an automatic Opus session created while the heap is temporarily dirty must grow its
     * ceiling up to the 32 MiB automatic cap once heap memory is released. */
    @Test fun sessionCreatedWithDirtyHeapGrowsOnceHeapClears() {
        val config = QualityPreset.VOICE.config(AutomaticMemoryPolicy.MIN_MINUTES)
        val dirtyInitialCeiling = OpusMemorySession.minimumAutomaticTotalBudget(config)
        val session = automaticSession(QualityPreset.VOICE, initialCeilingBytes = dirtyInitialCeiling)
        assertEquals(AutomaticMemoryPolicy.MIN_MINUTES, session.capacityMinutes)
        assertTrue(session.currentTotalCeilingBytes < OpusMemorySession.AUTOMATIC_MAX_TOTAL_BYTES)

        val port = FakePort(session).apply {
            heapCeiling = 64
            systemCeiling = 64
            playCeiling = 64
        }
        val manager = OpusAutomaticMemoryManager(port)
        manager.manageAutomaticMemory(forcePressure = false, nowMs = 5_000L)

        assertEquals(OpusMemorySession.AUTOMATIC_MAX_TOTAL_BYTES, session.currentTotalCeilingBytes)
        assertTrue("published capacity must reflect the grown ceiling",
            (port.publishedCapacity ?: 0) > AutomaticMemoryPolicy.MIN_MINUTES)
        appendNominalMinutes(session, 15)
        assertEquals("grown session must hold 15 minutes without capacity cuts",
            0L, session.store.totalCutDurationSamples48k)
        assertTrue(session.bufferedDurationMillis >= 15L * 60_000L - 1_000L)
    }

    /** Oracle: Opus automatic admission reclaims once on a dirty heap and only falls below the
     * five-minute floor when memory remains insufficient after reclaim. */
    @Test fun opusAdmissionReclaimsDirtyHeapBeforeRefusingFiveMinuteFloor() {
        val floor = OpusMemorySession.minimumAutomaticTotalBudget(QualityPreset.VOICE.config(5))
        var reclaimed = false
        var samples = 0
        val recovered = AutomaticMemoryPolicy.admissionCeilingBytes(
            minimumBytes = floor,
            maxBytes = OpusMemorySession.AUTOMATIC_MAX_TOTAL_BYTES,
            sample = {
                samples++
                if (reclaimed) OpusMemorySession.AUTOMATIC_MAX_TOTAL_BYTES else floor - 1024L
            },
            reclaim = { reclaimed = true },
        )
        assertEquals(OpusMemorySession.AUTOMATIC_MAX_TOTAL_BYTES, recovered)
        assertEquals(2, samples)

        var refusedReclaims = 0
        val refused = AutomaticMemoryPolicy.admissionCeilingBytes(
            minimumBytes = floor,
            maxBytes = OpusMemorySession.AUTOMATIC_MAX_TOTAL_BYTES,
            sample = { floor / 2L },
            reclaim = { refusedReclaims++ },
        )
        assertTrue(refused < floor)
        assertEquals(1, refusedReclaims)
    }

    /** Oracle: when automatic Opus admission fails after reclaim in the test build, the engine
     * reports the existing BUFFER_ALLOCATION_FAILED capture error. */
    @Test fun opusAdmissionRefusalReportsBufferAllocationFailedInTestVersion() {
        assumeTrue(BuildConfig.IS_TEST_VERSION)
        val engine = AudioCaptureEngine(config = AudioConfig())
        engine.reportBufferAllocationRefused("Automatic retention cannot safely hold five minutes")
        val error = engine.state.value as? CaptureState.Error
        assertNotNull(error)
        assertEquals(CaptureErrorReason.BUFFER_ALLOCATION_FAILED, error!!.reason)
    }

    /** Oracle: under extreme system pressure below the five-minute floor, automatic Opus retains
     * at least five full minutes of audio across all three quality presets. */
    @Test fun fiveMinuteFloorRetainsFullFiveMinutesAtAllThreeQualities() {
        for (preset in QualityPreset.entries) {
            val session = automaticSession(preset)
            appendNominalMinutes(session, 8)
            val floorBytes = OpusMemorySession.minimumAutomaticTotalBudget(session.profile.config)
            val port = FakePort(session).apply {
                heapCeiling = 64
                systemCeiling = 1
                playCeiling = 64
            }
            val manager = OpusAutomaticMemoryManager(port)

            val observation = manager.manageAutomaticMemory(forcePressure = true, nowMs = 5_000L)
            assertEquals("${preset.name}: ceiling must clamp to five-minute floor",
                floorBytes, session.currentTotalCeilingBytes)
            assertTrue("${preset.name}: kept only ${session.bufferedDurationMillis} ms",
                session.bufferedDurationMillis >= 5L * 60_000L)
            assertEquals("${preset.name}: published capacity must match five-minute floor",
                AutomaticMemoryPolicy.MIN_MINUTES, port.publishedCapacity)
            assertEquals(AutomaticMemoryPolicy.MIN_MINUTES, observation?.minutes)
            assertTrue("${preset.name}: cut above floor must raise warning", port.warning)
            assertEquals(1, port.memoryCutNotices)

            val cutBeforeRepeat = session.store.totalCutDurationSamples48k
            manager.manageAutomaticMemory(forcePressure = true, nowMs = 10_000L)
            assertEquals("${preset.name}: repeated pressure at floor must not cut below 5 min",
                cutBeforeRepeat, session.store.totalCutDurationSamples48k)
            assertTrue(session.bufferedDurationMillis >= 5L * 60_000L)
        }
    }

    /** Oracle: genuine system RAM pressure trims Opus audio down to the real system ceiling,
     * publishes the reduced capacity, posts the memory cut warning, and records history. */
    @Test fun realSystemPressureTrimsOpusPublishesReducedCapacityAndWarns() {
        val session = automaticSession(QualityPreset.VOICE)
        appendNominalMinutes(session, 16)
        val initialMinutes = session.capacityMinutes
        val port = FakePort(session).apply {
            heapCeiling = 64
            systemCeiling = 5
            playCeiling = 64
        }
        val manager = OpusAutomaticMemoryManager(port)

        val observation = manager.manageAutomaticMemory(forcePressure = false, nowMs = 5_000L)
        assertEquals(5L * AutomaticMemoryPolicy.BLOCK_BYTES, session.currentTotalCeilingBytes)
        assertEquals(OpusPacketBlockStore.CutReason.MEMORY_PRESSURE, session.store.lastCut?.reason)
        assertTrue(session.store.totalCutDurationSamples48k > 0L)
        assertTrue(session.bufferedDurationMillis >= 5L * 60_000L)
        assertTrue(port.warning)
        assertEquals(1, port.memoryCutNotices)
        val expectedMinutes = OpusMemorySession.estimatedCapacityMinutes(
            session.profile.config, 5L * AutomaticMemoryPolicy.BLOCK_BYTES)
        assertTrue("reduced capacity ($expectedMinutes) must be below full capacity ($initialMinutes)",
            expectedMinutes < initialMinutes)
        assertEquals(expectedMinutes, port.publishedCapacity)
        assertEquals(expectedMinutes, observation?.minutes)
    }

    /** Oracle: a pressure cut that only drops audio the user already saved is not a loss, so it
     * neither warns nor posts a notice, although the ceiling still shrinks. */
    @Test fun pressureCutOfAlreadySavedAudioDoesNotWarn() {
        val session = automaticSession(QualityPreset.VOICE)
        appendNominalMinutes(session, 16)
        session.markSavedThrough(session.store.endSample48k)
        val port = FakePort(session).apply {
            heapCeiling = 64
            systemCeiling = 5
            playCeiling = 64
        }

        OpusAutomaticMemoryManager(port).manageAutomaticMemory(forcePressure = false, nowMs = 5_000L)
        assertTrue("the cut must really happen", session.store.totalCutDurationSamples48k > 0L)
        assertEquals(5L * AutomaticMemoryPolicy.BLOCK_BYTES, session.currentTotalCeilingBytes)
        assertFalse(port.warning)
        assertEquals(0, port.memoryCutNotices)
    }

    /** Oracle: periodic poll during a measurement detects genuine system RAM pressure, cancels the
     * measurement, and trims only to the persistent post-measurement system ceiling. */
    @Test fun realSystemPressureDuringMeasurementCancelsAndCutsOnlyPersistentShortfall() {
        val session = automaticSession(QualityPreset.VOICE)
        appendNominalMinutes(session, 16)
        val port = FakePort(session).apply {
            measuring = true
            loadHeld = true
            loadedSystemCeiling = 2
            systemCeiling = 5
        }
        val manager = OpusAutomaticMemoryManager(port)

        val observation = manager.manageAutomaticMemory(forcePressure = false, nowMs = 5_000L)
        assertEquals(1, port.cancellations)
        assertEquals(1, port.reclaims)
        assertEquals(5L * AutomaticMemoryPolicy.BLOCK_BYTES, session.currentTotalCeilingBytes)
        assertNotNull(observation)
        assertEquals(session.capacityMinutes, port.publishedCapacity)
        assertTrue(port.warning)
        assertEquals(1, port.memoryCutNotices)
    }

    /** Oracle: automatic Opus publishes its real capacity immediately on ticks and records the
     * 7-day capacity history once the ceiling stabilizes or after a real cut. */
    @Test fun publishedCapacityAndSevenDayHistoryReflectRealOpusCeiling() {
        val session = automaticSession(QualityPreset.VOICE)
        appendNominalMinutes(session, 16)
        val port = FakePort(session).apply {
            heapCeiling = 64
            systemCeiling = 64
            playCeiling = 64
        }
        val manager = OpusAutomaticMemoryManager(port)
        val expectedFull = session.capacityMinutes
        var stored: String? = null
        val history = AutomaticCapacityHistory(object : AutomaticCapacityHistory.Storage {
            override fun read(): String? = stored
            override fun write(value: String) { stored = value }
        })
        val today = LocalDate.of(2027, 1, 2)

        assertNull(manager.manageAutomaticMemory(false, 0L))
        assertEquals(expectedFull, port.publishedCapacity)
        assertNull(manager.manageAutomaticMemory(false, AutomaticMemoryPolicy.GROWTH_STABLE_MS - 1L))
        val stable = manager.manageAutomaticMemory(false, AutomaticMemoryPolicy.GROWTH_STABLE_MS)
        assertEquals(expectedFull, stable?.minutes)
        assertTrue(history.record(today, stable!!.minutes))
        assertEquals(expectedFull to expectedFull, history.range(today))

        port.systemCeiling = 5
        val cutObservation = manager.manageAutomaticMemory(false, AutomaticMemoryPolicy.GROWTH_STABLE_MS + 5_000L)
        assertNotNull(cutObservation)
        val reduced = session.capacityMinutes
        assertEquals(reduced, port.publishedCapacity)
        assertEquals(reduced, cutObservation!!.minutes)
        assertTrue(history.record(today, cutObservation.minutes))
        assertEquals(reduced to expectedFull, history.range(today))
    }

    private class FakePort(private val activeSession: OpusMemorySession) : OpusAutomaticMemoryManager.Port {
        var measuring = false
        var loadHeld = false
        var cancellationCompletes = true
        var heapCeiling = 64
        var systemCeiling = 64
        var playCeiling = 64
        var loadedSystemCeiling = 64
        var cleanHeapAfterReclaim: Int? = null
        var cleanPlayAfterReclaim: Int? = null
        var cancellations = 0
        var reclaims = 0
        var ceilingSamples = 0
        var warning = false
        var publishedCapacity: Int? = null
        var memoryCutNotices = 0

        override fun session(): OpusMemorySession = activeSession
        override fun ceilings(existingBytes: Long): AutomaticMemoryPolicy.Ceilings {
            ceilingSamples++
            return AutomaticMemoryPolicy.Ceilings(
                heap = heapCeiling,
                system = if (loadHeld) loadedSystemCeiling else systemCeiling,
                play = playCeiling,
            )
        }
        override fun reclaim() {
            reclaims++
            cleanHeapAfterReclaim?.let { heapCeiling = it }
            cleanPlayAfterReclaim?.let { playCeiling = it }
        }
        override fun measurementRunning(): Boolean = measuring
        override fun cancelMeasurementAndAwaitRelease(): Boolean {
            cancellations++
            if (cancellationCompletes) {
                loadHeld = false
                measuring = false
            }
            return cancellationCompletes
        }
        override fun publishWarning(visible: Boolean) { warning = visible }
        override fun publishCapacity(minutes: Int) { publishedCapacity = minutes }
        override fun notifyMemoryCut() { memoryCutNotices++ }
    }
}
