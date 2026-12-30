package cc.machado.audioblackbox.measurement

import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MemoryMeasurementLogTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun longLogRotatesWithoutErasingShortDetailsOrLongHeader() {
        // Oracle: separate bounded run files retain both sections of the exported report.
        val short = folder.newFile("memory_measurement.log")
        val long = folder.newFile("memory_measurement_long.log")
        MemoryMeasurementLog.appendLine(short, "ABMEM Run 1 attempt 1: allocated=8 MiB; return=6430 ms\n",
            24 * 1024, preserveHeader = false)
        MemoryMeasurementLog.appendLine(long, "ABMEM Audio Blackbox internal memory measurement; test version only\n",
            40 * 1024, preserveHeader = true)
        for (minute in 1..200) {
            MemoryMeasurementLog.appendLine(long, "ABMEM long minute=$minute ${"x".repeat(400)}\n",
                40 * 1024, preserveHeader = true)
        }
        assertTrue(short.readText().contains("Run 1 attempt 1: allocated=8 MiB; return=6430 ms"))
        assertTrue(long.readText().contains("Audio Blackbox internal memory measurement"))
        assertTrue(long.readText().contains("long minute=200"))
        assertTrue(short.length() + long.length() <= 64 * 1024)
    }
}
