package cc.machado.audioblackbox.measurement

import cc.machado.audioblackbox.audio.QualityPreset
import cc.machado.audioblackbox.export.LogGenerationRead
import cc.machado.audioblackbox.export.buildFullDiagnosticReport
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryMeasurementReportTest {
    private fun report(testVersion: Boolean) = buildFullDiagnosticReport(
        versionName = "test", versionCode = 1, deviceModel = "model", androidVersion = "Android",
        preset = QualityPreset.VOICE, retentionMinutes = 5,
        exportLogRead = LogGenerationRead.Absent,
        exportLogOldRead = LogGenerationRead.Absent,
        crashLogRead = LogGenerationRead.Absent,
        crashLogOldRead = LogGenerationRead.Absent,
        measurementLogRead = LogGenerationRead.Content("ABMEM sample=42\n"),
        measurementLongLogRead = LogGenerationRead.Content("ABMEM long minute=8\n"),
        includeTestFeatures = testVersion,
        timestampMillis = 0,
    )

    @Test fun testVersionIncludesBoundedMeasurementSection() {
        val text = report(true)
        assertTrue(text.contains("--- memory_measurement.log ---"))
        assertTrue(text.contains("ABMEM sample=42"))
        assertTrue(text.contains("--- memory_measurement_long.log ---"))
        assertTrue(text.contains("ABMEM long minute=8"))
    }

    @Test fun finalVersionExcludesMeasurementEvenIfOldFileExists() {
        val text = report(false)
        assertFalse(text.contains("memory_measurement.log"))
        assertFalse(text.contains("memory_measurement_long.log"))
        assertFalse(text.contains("ABMEM"))
    }
}
