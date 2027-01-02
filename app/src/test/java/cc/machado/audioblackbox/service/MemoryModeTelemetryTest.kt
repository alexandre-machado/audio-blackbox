package cc.machado.audioblackbox.service

import cc.machado.audioblackbox.audio.CaptureErrorReason
import cc.machado.audioblackbox.audio.CaptureState
import cc.machado.audioblackbox.audio.MemoryFormatSwitchCoordinator
import cc.machado.audioblackbox.export.ExportFailureReason
import cc.machado.audioblackbox.export.ExportState
import cc.machado.audioblackbox.export.OpusMemorySave
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryModeTelemetryTest {
    /** Oracle: diagnostic result and capture-state strings use explicit unobfuscated literals
     * and enum names, never class simpleNames or user file names. */
    @Test fun diagnosticFormattersEmitUnobfuscatedLabelsWithoutFileNames() {
        assertEquals("SAVED", diagnosticSaveResult(OpusMemorySave.Result.Saved(10L, 9_600L)))
        assertEquals("FAILED(STORAGE)", diagnosticSaveResult(
            OpusMemorySave.Result.Failed(OpusMemorySave.FailureReason.STORAGE)))

        val exportSuccess = diagnosticExportResult(
            ExportState.Success("blackbox_2027-01-02_secret.m4a", 1_024))
        assertEquals("SAVED", exportSuccess)
        assertFalse(exportSuccess.contains("blackbox_"))
        assertFalse(exportSuccess.contains(".m4a"))
        assertEquals("FAILED(WRITE_FAILED)", diagnosticExportResult(
            ExportState.Error(ExportFailureReason.WRITE_FAILED, "disk full")))
        assertEquals("IDLE", diagnosticExportResult(ExportState.Idle))
        assertEquals("EXPORTING", diagnosticExportResult(ExportState.Exporting))

        assertEquals("IDLE", diagnosticCaptureState(CaptureState.Idle))
        assertEquals("RECORDING", diagnosticCaptureState(CaptureState.Recording))
        assertEquals("PAUSED", diagnosticCaptureState(CaptureState.Paused))
        assertEquals("RECOVERING", diagnosticCaptureState(CaptureState.Recovering))
        assertEquals("ERROR(READ_DEAD_OBJECT)", diagnosticCaptureState(
            CaptureState.Error(CaptureErrorReason.READ_DEAD_OBJECT, "dead")))

        assertEquals("ALREADY_SELECTED", diagnosticSwitchResult(
            MemoryFormatSwitchCoordinator.SwitchResult.AlreadySelected))
        assertEquals("SWITCHED", diagnosticSwitchResult(
            MemoryFormatSwitchCoordinator.SwitchResult.Switched(100L, true)))
        assertEquals("FAILED(PREPARE_SESSION)", diagnosticSwitchResult(
            MemoryFormatSwitchCoordinator.SwitchResult.FailedBeforeTurn(
                MemoryFormatSwitchCoordinator.Reason.PREPARE_SESSION)))
        assertEquals("OLD_MEMORY_RETAINED(SAVE)", diagnosticSwitchResult(
            MemoryFormatSwitchCoordinator.SwitchResult.OldMemoryRetained(
                100L, MemoryFormatSwitchCoordinator.Reason.SAVE)))
    }

    /** Oracle: 60-second telemetry samples log last_cut_reason, ceiling_bytes, capacity_min,
     * measurement_running, and mark samples affected whenever the window includes a measurement. */
    @Test fun telemetrySampleIncludesCutReasonCeilingAndMeasurementAffectedFlag() {
        val telemetry = MemoryModeTelemetry()
        assertNull(telemetry.poll(
            nowMs = 0L, appCpuMs = 100L, batteryPercent = 90,
            measurementRunning = false, measurementGeneration = 0L,
            mode = "Opus", maxQueueLagMs = 12L, cutMs = 0L, lastCutReason = "NONE",
            ceilingBytes = 33_554_432L, capacityMinutes = 80, gaps = 0, gapMs = 0L,
            discardedMicFrames = 0L, retainedMs = 0L,
        ))

        val cleanLine = telemetry.poll(
            nowMs = 60_000L, appCpuMs = 700L, batteryPercent = 89,
            measurementRunning = false, measurementGeneration = 0L,
            mode = "Opus", maxQueueLagMs = 15L, cutMs = 0L, lastCutReason = "NONE",
            ceilingBytes = 33_554_432L, capacityMinutes = 80, gaps = 0, gapMs = 0L,
            discardedMicFrames = 0L, retainedMs = 60_000L,
        )
        assertNotNull(cleanLine)
        assertTrue(cleanLine!!.contains("last_cut_reason=NONE"))
        assertTrue(cleanLine.contains("ceiling_bytes=33554432"))
        assertTrue(cleanLine.contains("capacity_min=80"))
        assertTrue(cleanLine.contains("measurement_running=false"))
        assertTrue(cleanLine.contains("measurement_affected=false"))

        // A short measurement finishes between the 60 s and 120 s samples (generation advances).
        assertNull(telemetry.poll(
            nowMs = 80_000L, appCpuMs = 1_500L, batteryPercent = 89,
            measurementRunning = false, measurementGeneration = 2L,
            mode = "Opus", maxQueueLagMs = 18L, cutMs = 11_673L, lastCutReason = "MEMORY_PRESSURE",
            ceilingBytes = 5_242_880L, capacityMinutes = 8, gaps = 0, gapMs = 0L,
            discardedMicFrames = 0L, retainedMs = 300_000L,
        ))
        val afterMeasurement = telemetry.poll(
            nowMs = 120_000L, appCpuMs = 2_000L, batteryPercent = 88,
            measurementRunning = false, measurementGeneration = 2L,
            mode = "Opus", maxQueueLagMs = 18L, cutMs = 11_673L, lastCutReason = "MEMORY_PRESSURE",
            ceilingBytes = 5_242_880L, capacityMinutes = 8, gaps = 0, gapMs = 0L,
            discardedMicFrames = 0L, retainedMs = 300_000L,
        )
        assertNotNull(afterMeasurement)
        assertTrue(afterMeasurement!!.contains("last_cut_reason=MEMORY_PRESSURE"))
        assertTrue(afterMeasurement.contains("ceiling_bytes=5242880"))
        assertTrue(afterMeasurement.contains("capacity_min=8"))
        assertTrue(afterMeasurement.contains("measurement_running=false"))
        assertTrue(afterMeasurement.contains("measurement_affected=true"))

        // While a measurement is running on the sample tick itself, both flags are true.
        val duringMeasurement = telemetry.poll(
            nowMs = 180_000L, appCpuMs = 4_000L, batteryPercent = 87,
            measurementRunning = true, measurementGeneration = 3L,
            mode = "Opus", maxQueueLagMs = 18L, cutMs = 11_673L, lastCutReason = "MEMORY_PRESSURE",
            ceilingBytes = 5_242_880L, capacityMinutes = 8, gaps = 0, gapMs = 0L,
            discardedMicFrames = 0L, retainedMs = 300_000L,
        )
        assertNotNull(duringMeasurement)
        assertTrue(duringMeasurement!!.contains("measurement_running=true"))
        assertTrue(duringMeasurement.contains("measurement_affected=true"))
    }
}
